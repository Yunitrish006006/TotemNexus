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
import static org.junit.jupiter.api.Assertions.assertTrue;

final class NexusTeleportRouteEndpointLoadManagerTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void planningAndPublishingAQuoteAcquireNoTickets() {
        Fixture fixture = fixture();
        List<NexusTeleportRoute.Node> acquired = new ArrayList<>();

        fixture.store.publish(fixture.player, fixture.target.id(), fixture.binding);

        assertTrue(acquired.isEmpty());
        assertFalse(fixture.loads.hasActiveLoad(fixture.player));
    }

    @Test
    void acceptedRouteLoadsOnlyRelaysAndFinalTargetWithinBound() {
        Fixture fixture = fixture();
        var accepted = fixture.accept();
        List<NexusTeleportRoute.Node> acquired = new ArrayList<>();

        assertEquals(NexusTeleportRouteEndpointLoadManager.AcquireStatus.ACQUIRED,
                fixture.loads.acquireAccepted(accepted, 10L, (node, time) -> {
                    acquired.add(node);
                    return Optional.of(new FakeTicket());
                }));

        assertEquals(List.of(fixture.firstRelay, fixture.secondRelay, fixture.target), acquired);
        assertEquals(3, fixture.loads.activeEndpointCount(fixture.player));
        assertTrue(acquired.size() <= NexusTeleportRouteEndpointLoadManager.MAX_ENDPOINT_TICKETS);
    }

    @Test
    void successReleasesEveryEndpointTicket() {
        Fixture fixture = fixture();
        List<FakeTicket> tickets = fixture.acquire();

        assertTrue(fixture.loads.release(fixture.player,
                NexusTeleportRouteEndpointLoadManager.ReleaseReason.SUCCESS));

        assertClosed(tickets);
        assertFalse(fixture.loads.hasActiveLoad(fixture.player));
    }

    @Test
    void cancellationAndDisconnectReleaseEveryEndpointTicket() {
        Fixture cancelled = fixture();
        List<FakeTicket> cancelledTickets = cancelled.acquire();
        assertTrue(cancelled.loads.release(cancelled.player,
                NexusTeleportRouteEndpointLoadManager.ReleaseReason.CANCELLED));
        assertClosed(cancelledTickets);

        Fixture disconnected = fixture("disconnected");
        List<FakeTicket> disconnectedTickets = disconnected.acquire();
        assertTrue(disconnected.loads.release(disconnected.player,
                NexusTeleportRouteEndpointLoadManager.ReleaseReason.DISCONNECTED));
        assertClosed(disconnectedTickets);
    }

    @Test
    void timeoutReleasesEveryEndpointTicket() {
        Fixture fixture = fixture();
        List<FakeTicket> tickets = fixture.acquire();

        assertEquals(NexusTeleportRouteEndpointLoadManager.PollStatus.TIMED_OUT,
                fixture.loads.poll(fixture.player, 101L));

        assertClosed(tickets);
        assertFalse(fixture.loads.hasActiveLoad(fixture.player));
    }

    @Test
    void acquisitionAndAsyncFailureRollBackEveryEndpointTicket() {
        Fixture partial = fixture();
        List<FakeTicket> partialTickets = new ArrayList<>();
        var partialStatus = partial.loads.acquireAccepted(partial.accept(), 10L, (node, time) -> {
            if (node.equals(partial.secondRelay)) return Optional.empty();
            FakeTicket ticket = new FakeTicket();
            partialTickets.add(ticket);
            return Optional.of(ticket);
        });
        assertEquals(NexusTeleportRouteEndpointLoadManager.AcquireStatus.FAILED, partialStatus);
        assertClosed(partialTickets);
        assertFalse(partial.loads.hasActiveLoad(partial.player));

        Fixture asynchronous = fixture("asynchronous");
        List<FakeTicket> asynchronousTickets = asynchronous.acquire();
        asynchronousTickets.get(1).failed = true;
        assertEquals(NexusTeleportRouteEndpointLoadManager.PollStatus.FAILED,
                asynchronous.loads.poll(asynchronous.player, 20L));
        assertClosed(asynchronousTickets);
    }

    @Test
    void throwingTicketFactoryRollsBackAndCancelsAcceptedSession() {
        Fixture fixture = fixture("throwing-factory");
        NexusTeleportRouteSessionStore.AcceptedSession accepted = fixture.accept();
        List<FakeTicket> partialTickets = new ArrayList<>();

        NexusTeleportRouteEndpointLoadManager.AcquireStatus status =
                fixture.loads.acquireAccepted(accepted, 10L, (node, time) -> {
                    if (node.equals(fixture.secondRelay)) {
                        throw new IllegalStateException("ticket factory failed");
                    }
                    FakeTicket ticket = new FakeTicket();
                    partialTickets.add(ticket);
                    return Optional.of(ticket);
                });
        if (status != NexusTeleportRouteEndpointLoadManager.AcquireStatus.ACQUIRED) {
            fixture.store.cancel(fixture.player);
        }

        assertEquals(NexusTeleportRouteEndpointLoadManager.AcquireStatus.FAILED, status);
        assertClosed(partialTickets);
        assertFalse(fixture.loads.hasActiveLoad(fixture.player));
        assertTrue(fixture.store.accepted(fixture.player).isEmpty());
    }

    @Test
    void serverStopReleasesEveryPlayersEndpointTickets() {
        Fixture first = fixture("server-stop-first");
        Fixture second = first.withPlayer("server-stop-second");
        List<FakeTicket> firstTickets = first.acquire();
        List<FakeTicket> secondTickets = second.acquire();

        first.loads.clearForServerStop();

        assertClosed(firstTickets);
        assertClosed(secondTickets);
        assertFalse(first.loads.hasActiveLoad(first.player));
        assertFalse(first.loads.hasActiveLoad(second.player));
    }

    private static void assertClosed(List<FakeTicket> tickets) {
        assertFalse(tickets.isEmpty());
        assertTrue(tickets.stream().allMatch(ticket -> ticket.closed));
        assertTrue(tickets.stream().allMatch(ticket -> ticket.closeCount == 1));
    }

    private static Fixture fixture() {
        return fixture("default");
    }

    private static Fixture fixture(String suffix) {
        NexusTeleportRouteEndpointLoadManager loads = new NexusTeleportRouteEndpointLoadManager();
        return fixture(loads, suffix);
    }

    private static Fixture fixture(NexusTeleportRouteEndpointLoadManager loads, String suffix) {
        UUID player = id("load-player-" + suffix);
        NexusTeleportRoute.Node source = node("load-source-" + suffix, 0);
        NexusTeleportRoute.Node firstRelay = node("load-first-relay-" + suffix, 100);
        NexusTeleportRoute.Node secondRelay = node("load-second-relay-" + suffix, 200);
        NexusTeleportRoute.Node target = node("load-target-" + suffix, 300);
        NexusTeleportRoute route = NexusTeleportRoute.fromNodes(
                List.of(source, firstRelay, secondRelay, target));
        return new Fixture(loads, new NexusTeleportRouteSessionStore(), player, source,
                firstRelay, secondRelay, target, binding(route));
    }

    private static NexusTeleportRouteFingerprint.Binding binding(NexusTeleportRoute route) {
        return new NexusTeleportRouteFingerprint.Binding(
                route, 120, 5, 2, 12, 20, 8, 0.8D,
                "allowed", "active", 100L);
    }

    private static NexusTeleportRoute.Node node(String value, int x) {
        return new NexusTeleportRoute.Node(
                id(value), SpaceUnitType.LODESTONE, Level.OVERWORLD, new BlockPos(x, 64, 0));
    }

    private static UUID id(String value) {
        return UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8));
    }

    private static final class FakeTicket implements NexusTeleportRouteEndpointLoadManager.Ticket {
        private boolean ready = true;
        private boolean failed;
        private boolean closed;
        private int closeCount;

        @Override public boolean ready() { return ready && !closed; }
        @Override public boolean failed(long gameTime) { return failed; }
        @Override public void close() { closed = true; closeCount++; }
    }

    private record Fixture(
            NexusTeleportRouteEndpointLoadManager loads,
            NexusTeleportRouteSessionStore store,
            UUID player,
            NexusTeleportRoute.Node source,
            NexusTeleportRoute.Node firstRelay,
            NexusTeleportRoute.Node secondRelay,
            NexusTeleportRoute.Node target,
            NexusTeleportRouteFingerprint.Binding binding) {
        NexusTeleportRouteSessionStore.AcceptedSession accept() {
            var pending = store.publish(player, target.id(), binding);
            return store.accept(player, target.id(), pending.fingerprint(), 10L, () -> binding)
                    .session().orElseThrow();
        }

        List<FakeTicket> acquire() {
            List<FakeTicket> tickets = new ArrayList<>();
            assertEquals(NexusTeleportRouteEndpointLoadManager.AcquireStatus.ACQUIRED,
                    loads.acquireAccepted(accept(), 10L, (node, time) -> {
                        FakeTicket ticket = new FakeTicket();
                        tickets.add(ticket);
                        return Optional.of(ticket);
                    }));
            return tickets;
        }

        Fixture withPlayer(String suffix) {
            return fixture(loads, suffix);
        }
    }
}
