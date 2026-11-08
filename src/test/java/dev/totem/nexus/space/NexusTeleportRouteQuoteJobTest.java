package dev.totem.nexus.space;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class NexusTeleportRouteQuoteJobTest {
    static {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static final UUID PLAYER = id(90);
    private static final NexusTeleportRoute.Node SOURCE = node(1, 0);
    private static final NexusTeleportRoute.Node RELAY = node(2, 100);
    private static final NexusTeleportRoute.Node TARGET = node(3, 200);

    @Test
    void oneUnitBudgetCrossesCaptureProjectionAndPlanningWithoutStalling() {
        AtomicBoolean current = new AtomicBoolean(true);
        NexusTeleportRouteQuoteJob job = job(registry(), current);
        int work = 0;
        while (!job.complete()) {
            int used = job.advance(1);
            assertTrue(used > 0 && used <= 1);
            work += used;
        }

        var planned = job.result().orElseThrow();
        assertEquals(2, planned.plan().route().nodes().size());
        assertTrue(work > 3);
    }

    @Test
    void lateInterfaceUsesOnlyItsActualRemainingFairShare() {
        long fairWorkPerTick = NexusTeleportRouteJobManager.GLOBAL_WORK_BUDGET
                / NexusTeleportRouteJobManager.MAX_ACTIVE_JOBS;

        assertEquals(10L * fairWorkPerTick,
                NexusTeleportRouteQuoteAuthority.remainingInterfaceWorkBudget(90L, 100L));
        assertEquals(0L,
                NexusTeleportRouteQuoteAuthority.remainingInterfaceWorkBudget(100L, 100L));
        assertEquals(0L,
                NexusTeleportRouteQuoteAuthority.remainingInterfaceWorkBudget(101L, 100L));
    }

    @Test
    void oversizedPreplanningFailsWithinTheCumulativeBudget() {
        NexusTeleportRouteQuoteJob job = job(registry(), new AtomicBoolean(true), 4L);

        assertEquals(4, job.advance(64));
        assertTrue(job.complete());
        assertTrue(job.result().isEmpty());
    }

    @Test
    void planningAdmissionDoesNotReceiveAFreshTenMinuteBudget() {
        AtomicInteger resolutions = new AtomicInteger();
        NexusTeleportRouteQuoteJob job = NexusTeleportRouteQuoteJob.begin(
                registry(), PLAYER, SOURCE, TARGET,
                (player, owner) -> false, unit -> false, () -> true,
                new NexusTeleportRouteEdgePreparation.RouteContext(
                        TeleportInterfaceType.COMPASS, false, false,
                        new NexusTeleportQuoteCalculator.Resources(PLAYER, false, 20, 20, 20, 20)),
                edge -> {
                    resolutions.incrementAndGet();
                    return Optional.of(input(edge));
                }, 7L);

        assertEquals(6, job.advance(64));
        assertTrue(job.complete());
        assertTrue(job.result().isEmpty());
        assertEquals(0, resolutions.get());
    }

    @Test
    void registryMutationDuringCaptureFailsClosed() {
        AtomicBoolean current = new AtomicBoolean(true);
        NexusSpaceUnitSavedData registry = registry();
        NexusTeleportRouteQuoteJob job = job(registry, current);
        assertEquals(1, job.advance(1));
        registry.put(record(node(4, 300), SpaceUnitVisibility.PUBLIC));

        assertThrows(IllegalStateException.class, () -> job.advance(1));
        assertThrows(IllegalStateException.class, job::result);
    }

    @Test
    void externalEpochInvalidatesCompletedResultAndCancelStopsResume() {
        AtomicBoolean current = new AtomicBoolean(true);
        NexusTeleportRouteQuoteJob job = job(registry(), current);
        while (!job.complete()) job.advance(64);
        assertTrue(job.result().isPresent());

        current.set(false);
        assertFalse(job.complete());
        current.set(true);
        assertFalse(job.complete());
        assertThrows(IllegalStateException.class, job::result);

        NexusTeleportRouteQuoteJob cancelled = job(registry(), new AtomicBoolean(true));
        cancelled.cancel();
        assertThrows(IllegalStateException.class, () -> cancelled.advance(1));
    }

    @Test
    void throwingValidityGuardFailsClosed() {
        NexusTeleportRouteQuoteJob job = NexusTeleportRouteQuoteJob.begin(
                registry(), PLAYER, SOURCE, TARGET,
                (player, owner) -> false, unit -> false,
                () -> { throw new IllegalStateException("stale epoch"); },
                new NexusTeleportRouteEdgePreparation.RouteContext(
                        TeleportInterfaceType.COMPASS, false, false,
                        new NexusTeleportQuoteCalculator.Resources(PLAYER, false, 20, 20, 20, 20)),
                edge -> Optional.of(input(edge)));

        assertFalse(job.refreshValidity());
        assertFalse(job.complete());
        assertThrows(IllegalStateException.class, () -> job.advance(1));
    }

    @Test
    void productionQuotePipelineReusesGeometryAtTheCurrentRegistryEpoch() {
        AtomicBoolean current = new AtomicBoolean(true);
        NexusSpaceUnitSavedData registry = registry();
        var interfererNode = node(4, 50);
        var geometry = new SpaceStructureSnapshot.GeometryState(1,
                List.of(SpaceStructureSnapshot.GeometryState.pack(1, 0, 0, 8)));
        registry.put(new NexusSpaceUnitRecord(
                interfererNode.id(), interfererNode.type(), interfererNode.dimension(), interfererNode.pos(),
                id(92), "private interferer", SpaceUnitVisibility.PRIVATE, SpaceUnitStatus.ACTIVE,
                Set.of(), Set.of(), new SpaceStructureSnapshot(1, 1, 1, 0, 1, 0, 2, 0,
                        SpaceStructureSnapshot.MaterialState.EMPTY, geometry), 0, 0));

        int coldWork = complete(job(registry, current));
        assertTrue(registry.edgeGeometryCache().size() > 0);
        int warmWork = complete(job(registry, current));

        assertTrue(warmWork < coldWork);
    }

    private static NexusTeleportRouteQuoteJob job(
            NexusSpaceUnitSavedData registry, AtomicBoolean current) {
        return job(registry, current, NexusTeleportRoutePlanningJob.FAIR_INTERFACE_WORK_BUDGET);
    }

    private static NexusTeleportRouteQuoteJob job(
            NexusSpaceUnitSavedData registry, AtomicBoolean current, long totalWorkBudget) {
        return NexusTeleportRouteQuoteJob.begin(
                registry, PLAYER, SOURCE, TARGET,
                (player, owner) -> false, unit -> false, current::get,
                new NexusTeleportRouteEdgePreparation.RouteContext(
                        TeleportInterfaceType.COMPASS, false, false,
                        new NexusTeleportQuoteCalculator.Resources(PLAYER, false, 20, 20, 20, 20)),
                edge -> Optional.of(input(edge)), totalWorkBudget);
    }

    private static int complete(NexusTeleportRouteQuoteJob job) {
        int work = 0;
        while (!job.complete()) work += job.advance(64);
        assertTrue(job.result().isPresent());
        return work;
    }

    private static NexusSpaceUnitSavedData registry() {
        NexusSpaceUnitSavedData registry = new NexusSpaceUnitSavedData();
        registry.put(record(SOURCE, SpaceUnitVisibility.PRIVATE));
        registry.put(record(RELAY, SpaceUnitVisibility.PUBLIC));
        registry.put(record(TARGET, SpaceUnitVisibility.PRIVATE));
        return registry;
    }

    private static NexusSpaceUnitRecord record(
            NexusTeleportRoute.Node node, SpaceUnitVisibility visibility) {
        return new NexusSpaceUnitRecord(node.id(), node.type(), node.dimension(), node.pos(), id(91), "node",
                visibility, SpaceUnitStatus.ACTIVE, Set.of(), Set.of(),
                new SpaceStructureSnapshot(1, 1, 1, 0, 1, 0, 2, 0,
                        SpaceStructureSnapshot.MaterialState.EMPTY, SpaceStructureSnapshot.GeometryState.EMPTY),
                0, 0);
    }

    private static NexusTeleportRouteEdgePreparation.EdgeInput input(NexusTeleportRoute.Edge edge) {
        int distance = Math.abs(edge.source().pos().getX() - edge.target().pos().getX());
        return new NexusTeleportRouteEdgePreparation.EdgeInput(new NexusMapQuote(
                edge.source().equals(SOURCE) && edge.target().equals(TARGET) ? 0.99D : 0.8D,
                1, distance, 1, 1, 0, 0, 1, 20,
                0, 20, 0, 0, 0, 0, 60, 60, 3, 3,
                0, 0, 0, false, "message.test", true, ""), 0, 0, 0);
    }

    private static NexusTeleportRoute.Node node(int id, int x) {
        return new NexusTeleportRoute.Node(id(id), SpaceUnitType.LODESTONE,
                Level.OVERWORLD, new BlockPos(x, 64, 0));
    }

    private static UUID id(int value) { return new UUID(0L, value); }
}
