package dev.totem.nexus.space;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class NexusTeleportRouteReservationOrchestratorTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void contentionLeavesEveryOtherRouteEndpointUnreserved() {
        TeleportRouteReservationStore store = new TeleportRouteReservationStore();
        NexusTeleportRoute.Node first = node("contention-first");
        NexusTeleportRoute.Node busy = node("contention-busy");
        UUID blocker = id("blocker");
        assertTrue(store.reserve(blocker, List.of(endpoint(busy, 1, 10)), 0L));

        boolean started = NexusTeleportRouteReservationOrchestrator.start(
                store, id("contender"), NexusTeleportRoute.fromNodes(List.of(first, busy)),
                NexusTeleportRouteReservationOrchestratorTest::resolvedEndpoint,
                0L, () -> true);

        assertFalse(started);
        assertEquals(0, store.reservedSlotCount(first.id()));
        assertEquals(1, store.reservedSlotCount(busy.id()));
    }

    @Test
    void duplicateRouteNodesReserveEachUniqueArrayOnce() {
        TeleportRouteReservationStore store = new TeleportRouteReservationStore();
        NexusTeleportRoute.Node first = node("duplicate-first");
        NexusTeleportRoute.Node second = node("duplicate-second");
        UUID reservation = id("duplicate-reservation");

        assertTrue(NexusTeleportRouteReservationOrchestrator.start(
                store, reservation, NexusTeleportRoute.fromNodes(List.of(first, second, first)),
                NexusTeleportRouteReservationOrchestratorTest::resolvedEndpoint,
                0L, () -> true));
        assertEquals(1, store.reservedSlotCount(first.id()));
        assertEquals(1, store.reservedSlotCount(second.id()));
        assertTrue(NexusTeleportRouteReservationOrchestrator.cancel(store, reservation));
        assertTrue(store.isEmpty());
    }

    @Test
    void endpointResolutionFailurePublishesNothingAndReservesNothing() {
        TeleportRouteReservationStore store = new TeleportRouteReservationStore();
        NexusTeleportRoute.Node first = node("partial-first");
        NexusTeleportRoute.Node missing = node("partial-missing");
        AtomicBoolean published = new AtomicBoolean();

        boolean started = NexusTeleportRouteReservationOrchestrator.start(
                store, id("partial-reservation"), NexusTeleportRoute.fromNodes(List.of(first, missing)),
                node -> node.id().equals(missing.id()) ? Optional.empty() : resolvedEndpoint(node),
                0L, () -> {
                    published.set(true);
                    return true;
                });

        assertFalse(started);
        assertFalse(published.get());
        assertTrue(store.isEmpty());
    }

    @Test
    void failedOrThrowingStartPublicationRollsBackEveryEndpoint() {
        TeleportRouteReservationStore store = new TeleportRouteReservationStore();
        NexusTeleportRoute.Node first = node("rollback-first");
        NexusTeleportRoute.Node second = node("rollback-second");
        NexusTeleportRoute route = NexusTeleportRoute.fromNodes(List.of(first, second));

        assertFalse(NexusTeleportRouteReservationOrchestrator.start(
                store, id("rollback-false"), route,
                NexusTeleportRouteReservationOrchestratorTest::resolvedEndpoint,
                0L, () -> false));
        assertTrue(store.isEmpty());

        assertThrows(IllegalStateException.class, () -> NexusTeleportRouteReservationOrchestrator.start(
                store, id("rollback-throw"), route,
                NexusTeleportRouteReservationOrchestratorTest::resolvedEndpoint,
                0L, () -> {
                    throw new IllegalStateException("publication failed");
                }));
        assertTrue(store.isEmpty());
    }

    @Test
    void successfulRouteKeepsAllEndpointsUntilTheirRecoveryTimeouts() {
        TeleportRouteReservationStore store = new TeleportRouteReservationStore();
        NexusTeleportRoute.Node fast = node("timeout-fast");
        NexusTeleportRoute.Node slow = node("timeout-slow");
        UUID reservation = id("timeout-reservation");

        assertTrue(NexusTeleportRouteReservationOrchestrator.start(
                store, reservation, NexusTeleportRoute.fromNodes(List.of(fast, slow)),
                node -> Optional.of(endpoint(node, 1, node.id().equals(fast.id()) ? 20 : 40)),
                100L, () -> true));
        assertTrue(NexusTeleportRouteReservationOrchestrator.complete(store, reservation, 100L));

        store.expire(119L);
        assertEquals(1, store.reservedSlotCount(fast.id()));
        assertEquals(1, store.reservedSlotCount(slow.id()));
        store.expire(120L);
        assertEquals(0, store.reservedSlotCount(fast.id()));
        assertEquals(1, store.reservedSlotCount(slow.id()));
        store.expire(140L);
        assertTrue(store.isEmpty());
    }

    private static Optional<TeleportRouteReservationStore.Endpoint> resolvedEndpoint(
            NexusTeleportRoute.Node node) {
        return Optional.of(endpoint(node, 1, 10));
    }

    private static TeleportRouteReservationStore.Endpoint endpoint(
            NexusTeleportRoute.Node node,
            int slots,
            int recoveryTicks) {
        return new TeleportRouteReservationStore.Endpoint(node.id(), slots, recoveryTicks);
    }

    private static NexusTeleportRoute.Node node(String value) {
        return new NexusTeleportRoute.Node(
                id(value), SpaceUnitType.LODESTONE, Level.OVERWORLD, BlockPos.ZERO);
    }

    private static UUID id(String value) {
        return UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8));
    }
}
