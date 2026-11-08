package dev.totem.nexus.space;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class NexusTeleportRouteCommitTransactionTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void finalLandingFailureRollsBackPaymentReservationAndTickets() {
        Fixture fixture = fixture("landing-failure");

        var result = fixture.commit(() -> false);

        assertEquals(NexusTeleportRouteCommitTransaction.Result.LANDING_FAILED, result);
        assertEquals(new NexusTeleportRouteCommitTransaction.Cost(7, 3), fixture.payment.requested);
        assertEquals(1, fixture.payment.rollbackCount);
        assertFalse(fixture.reservations.contains(fixture.player));
        assertFalse(fixture.loads.hasActiveLoad(fixture.player));
        assertTrue(fixture.effects.isEmpty());
        assertTrue(fixture.audits.isEmpty());
    }

    @Test
    void paymentFailureMutatesNoRouteLifecycleState() {
        Fixture fixture = fixture("payment-failure");
        fixture.payment.accept = false;

        var result = fixture.commit(() -> {
            throw new AssertionError("Landing must not run after payment failure");
        });

        assertEquals(NexusTeleportRouteCommitTransaction.Result.PAYMENT_FAILED, result);
        assertEquals(1, fixture.payment.rollbackCount);
        assertFalse(fixture.reservations.contains(fixture.player));
        assertFalse(fixture.loads.hasActiveLoad(fixture.player));
        assertTrue(fixture.effects.isEmpty());
        assertTrue(fixture.audits.isEmpty());
    }

    @Test
    void successfulLandingCommitsExactPaymentEveryArrayAndOneAudit() {
        Fixture fixture = fixture("success");

        var result = fixture.commit(() -> true);

        assertEquals(NexusTeleportRouteCommitTransaction.Result.SUCCESS, result);
        assertEquals(new NexusTeleportRouteCommitTransaction.Cost(7, 3), fixture.payment.requested);
        assertEquals(0, fixture.payment.rollbackCount);
        assertEquals(List.of(fixture.source, fixture.relay, fixture.target), fixture.effects);
        assertEquals(1, fixture.audits.size());
        var audit = fixture.audits.getFirst();
        assertEquals(List.of(fixture.source.id(), fixture.relay.id(), fixture.target.id()),
                audit.usedArrayIds());
        assertEquals(fixture.payment.requested, audit.cost());
        assertEquals(1, audit.relayCount());
        assertTrue(fixture.reservations.contains(fixture.player));
        assertFalse(fixture.loads.hasActiveLoad(fixture.player));
    }

    @Test
    void landingExceptionRollsBackBeforeAnySuccessEffects() {
        Fixture fixture = fixture("landing-exception");

        assertThrows(IllegalStateException.class,
                () -> fixture.commit(() -> { throw new IllegalStateException("landing failed"); }));

        assertEquals(1, fixture.payment.rollbackCount);
        assertFalse(fixture.reservations.contains(fixture.player));
        assertFalse(fixture.loads.hasActiveLoad(fixture.player));
        assertTrue(fixture.effects.isEmpty());
        assertTrue(fixture.audits.isEmpty());
    }

    private static Fixture fixture(String suffix) {
        UUID player = id("commit-player-" + suffix);
        NexusTeleportRoute.Node source = node("commit-source-" + suffix, 0);
        NexusTeleportRoute.Node relay = node("commit-relay-" + suffix, 100);
        NexusTeleportRoute.Node target = node("commit-target-" + suffix, 200);
        NexusTeleportRoute route = NexusTeleportRoute.fromNodes(List.of(source, relay, target));
        var binding = new NexusTeleportRouteFingerprint.Binding(
                route, 90, 7, 3, 20, 12, 8, 0.8D,
                "allowed", "active", 100L);
        var sessions = new NexusTeleportRouteSessionStore();
        var pending = sessions.publish(player, target.id(), binding);
        var accepted = sessions.accept(player, target.id(), pending.fingerprint(), 10L, () -> binding)
                .session().orElseThrow();

        TeleportRouteReservationStore reservations = new TeleportRouteReservationStore();
        assertTrue(NexusTeleportRouteReservationOrchestrator.start(
                reservations, player, route,
                node -> Optional.of(new TeleportRouteReservationStore.Endpoint(node.id(), 1, 20)),
                10L, () -> true));
        NexusTeleportRouteEndpointLoadManager loads = new NexusTeleportRouteEndpointLoadManager();
        assertEquals(NexusTeleportRouteEndpointLoadManager.AcquireStatus.ACQUIRED,
                loads.acquireAccepted(accepted, 10L,
                        (node, time) -> Optional.of(new FakeTicket())));
        return new Fixture(player, source, relay, target, accepted, reservations, loads,
                new FakePayment(), new ArrayList<>(), new ArrayList<>());
    }

    private static NexusTeleportRoute.Node node(String value, int x) {
        return new NexusTeleportRoute.Node(
                id(value), SpaceUnitType.LODESTONE, Level.OVERWORLD, new BlockPos(x, 64, 0));
    }

    private static UUID id(String value) {
        return UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8));
    }

    private static final class FakeTicket implements NexusTeleportRouteEndpointLoadManager.Ticket {
        @Override public boolean ready() { return true; }
        @Override public boolean failed(long gameTime) { return false; }
        @Override public void close() { }
    }

    private static final class FakePayment implements NexusTeleportRouteCommitTransaction.Payment {
        private boolean accept = true;
        private NexusTeleportRouteCommitTransaction.Cost requested;
        private int rollbackCount;

        @Override public boolean deduct(NexusTeleportRouteCommitTransaction.Cost cost) {
            requested = cost;
            return accept;
        }

        @Override public void rollback() {
            rollbackCount++;
        }
    }

    private record Fixture(
            UUID player,
            NexusTeleportRoute.Node source,
            NexusTeleportRoute.Node relay,
            NexusTeleportRoute.Node target,
            NexusTeleportRouteSessionStore.AcceptedSession accepted,
            TeleportRouteReservationStore reservations,
            NexusTeleportRouteEndpointLoadManager loads,
            FakePayment payment,
            List<NexusTeleportRoute.Node> effects,
            List<NexusTeleportRouteCommitTransaction.Audit> audits) {
        NexusTeleportRouteCommitTransaction.Result commit(BooleanSupplierWithFailure landing) {
            return NexusTeleportRouteCommitTransaction.commit(
                    accepted, 20L, reservations, loads, payment,
                    landing::getAsBoolean, effects::addAll, audits::add);
        }
    }

    @FunctionalInterface
    private interface BooleanSupplierWithFailure {
        boolean getAsBoolean();
    }
}
