package dev.totem.nexus.space;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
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

final class NexusTeleportRoutePlanningJobTest {
    static {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static final UUID PLAYER = id(90);
    private static final NexusTeleportRoute.Node SOURCE = node(1, 0);
    private static final NexusTeleportRoute.Node FIRST_RELAY = node(2, 100);
    private static final NexusTeleportRoute.Node SECOND_RELAY = node(4, 200);
    private static final NexusTeleportRoute.Node TARGET = node(3, 300);

    @Test
    void preparesEachDirectedEdgeOnceThenSelectsFastestRouteIncrementally() {
        AtomicInteger resolutions = new AtomicInteger();
        var job = NexusTeleportRoutePlanningJob.begin(
                projection(new AtomicBoolean(true)), SOURCE, TARGET, context(), edge -> {
                    resolutions.incrementAndGet();
                    double stability = edge.equals(new NexusTeleportRoute.Edge(SOURCE, TARGET)) ? 0.2D : 0.99D;
                    return Optional.of(input(edge, stability));
                });

        int work = 0;
        while (!job.complete()) {
            int used = job.advance(3);
            assertTrue(used > 0 && used <= 3);
            work += used;
        }

        var planned = job.result().orElseThrow();
        assertEquals(7, job.preparedEdgeCount());
        assertEquals(7, planned.preparedEdgeCount());
        assertEquals(7, resolutions.get());
        assertEquals(5, planned.plan().evaluatedRouteCount());
        assertEquals(List.of(SOURCE, FIRST_RELAY, TARGET), planned.plan().route().nodes());
        assertEquals(planned.plan().score(), planned.preparedRoute().score());
        assertEquals(List.of(SOURCE, TARGET),
                planned.directRoute().orElseThrow().route().nodes());
        assertTrue(planned.directRoute().orElseThrow().outcome().durationTicks()
                >= planned.preparedRoute().outcome().durationTicks());
        assertTrue(work > resolutions.get() + planned.plan().evaluatedRouteCount());
    }

    @Test
    void illegalEdgesAreCachedAndDoNotPreventOtherLegalRoutes() {
        AtomicInteger resolutions = new AtomicInteger();
        var job = NexusTeleportRoutePlanningJob.begin(
                projection(new AtomicBoolean(true)), SOURCE, TARGET, context(), edge -> {
                    resolutions.incrementAndGet();
                    if (edge.source().equals(SECOND_RELAY) || edge.target().equals(SECOND_RELAY)) {
                        return Optional.empty();
                    }
                    return Optional.of(input(edge, 0.9D));
                });

        while (!job.complete()) job.advance(64);
        assertTrue(job.result().isPresent());
        assertEquals(7, resolutions.get());
        assertFalse(job.result().orElseThrow().plan().route().nodes().contains(SECOND_RELAY));
    }

    @Test
    void completedPlanCannotOutliveProjectionEpoch() {
        AtomicBoolean current = new AtomicBoolean(true);
        var job = NexusTeleportRoutePlanningJob.begin(
                projection(current), SOURCE, TARGET, context(), edge -> Optional.of(input(edge, 0.9D)));
        while (!job.complete()) job.advance(64);
        assertTrue(job.result().isPresent());

        current.set(false);
        assertFalse(job.complete());
        assertThrows(IllegalStateException.class, job::result);
        current.set(true);
        assertThrows(IllegalStateException.class, job::result);
    }

    @Test
    void resolverFailureLatchesWholePlanningJob() {
        var job = NexusTeleportRoutePlanningJob.begin(
                projection(new AtomicBoolean(true)), SOURCE, TARGET, context(),
                edge -> { throw new IllegalArgumentException("broken edge input"); });

        assertThrows(IllegalArgumentException.class, () -> job.advance(1));
        assertThrows(IllegalStateException.class, () -> job.advance(1));
        assertThrows(IllegalStateException.class, job::result);
    }

    @Test
    void denseAuthorizedProjectionCompletesWithinFairInterfaceBudget() {
        NexusSpaceUnitSavedData registry = new NexusSpaceUnitSavedData();
        registry.put(record(SOURCE, SpaceUnitVisibility.PRIVATE));
        registry.put(record(TARGET, SpaceUnitVisibility.PRIVATE));
        for (int index = 0; index < NexusTeleportRoutePlanner.MAX_RELAY_CANDIDATES; index++) {
            registry.put(record(node(1_000 + index, index + 1), SpaceUnitVisibility.PUBLIC));
        }
        var capture = registry.beginRecordSnapshot();
        while (!capture.complete()) capture.advance(32);
        var builder = NexusTeleportRouteProjectionService.beginProjection(
                capture.result(), PLAYER, SOURCE.id(), TARGET.id(),
                (player, owner) -> false, unit -> false, () -> true);
        while (!builder.complete()) builder.advance(32);
        var job = NexusTeleportRoutePlanningJob.begin(
                builder.result(), SOURCE, TARGET, context(), edge -> Optional.of(input(edge, 0.9D)));

        int work = 0;
        while (!job.complete()) work += job.advance(64);

        int fairWorkBeforeInterfaceExpiry =
                (NexusTeleportRouteJobManager.GLOBAL_WORK_BUDGET
                        / NexusTeleportRouteJobManager.MAX_ACTIVE_JOBS)
                        * 20 * 60 * 10;
        int completedWork = work;
        var result = job.result().orElseThrow();
        assertEquals(NexusTeleportRoutePlanningJob.MAX_PLANNING_RELAY_CANDIDATES,
                result.plan().relayCandidateCount());
        assertTrue(completedWork < fairWorkBeforeInterfaceExpiry,
                () -> "dense quote work " + completedWork + " exceeded fair deadline budget "
                        + fairWorkBeforeInterfaceExpiry);
    }

    @Test
    void maximumGeometryAdmitsLargestDeterministicRelayPrefixWithinDeadline() {
        SpaceStructureSnapshot.GeometryState geometry = denseGeometry();
        NexusSpaceUnitSavedData registry = new NexusSpaceUnitSavedData();
        registry.put(record(SOURCE, SpaceUnitVisibility.PRIVATE, geometry));
        registry.put(record(TARGET, SpaceUnitVisibility.PRIVATE, geometry));
        for (int index = 0; index < NexusTeleportRoutePlanner.MAX_RELAY_CANDIDATES; index++) {
            registry.put(record(node(1_000 + index, index + 1), SpaceUnitVisibility.PUBLIC, geometry));
        }
        var capture = registry.beginRecordSnapshot();
        while (!capture.complete()) capture.advance(32);
        var builder = NexusTeleportRouteProjectionService.beginProjection(
                capture.result(), PLAYER, SOURCE.id(), TARGET.id(),
                (player, owner) -> false, unit -> false, () -> true);
        while (!builder.complete()) builder.advance(32);
        var job = NexusTeleportRoutePlanningJob.begin(
                builder.result(), SOURCE, TARGET, context(), edge -> Optional.of(input(edge, 0.9D)));

        int work = 0;
        while (!job.complete()) work += job.advance(64);

        var result = job.result().orElseThrow();
        assertEquals(2, result.plan().relayCandidateCount());
        assertEquals(7, result.preparedEdgeCount());
        assertTrue(work + 2L * 130L < NexusTeleportRoutePlanningJob.FAIR_INTERFACE_WORK_BUDGET);
    }

    @Test
    void coldDirectQuoteFailsClosedWhenItsUpperBoundExceedsDeadline() {
        SpaceStructureSnapshot.GeometryState geometry = denseGeometry();
        NexusSpaceUnitSavedData registry = new NexusSpaceUnitSavedData();
        registry.put(record(SOURCE, SpaceUnitVisibility.PRIVATE, geometry));
        registry.put(record(TARGET, SpaceUnitVisibility.PRIVATE, geometry));
        for (int index = 0; index < 1_198; index++) {
            registry.put(record(node(10_000 + index, index + 1), SpaceUnitVisibility.PRIVATE, geometry));
        }
        var capture = registry.beginRecordSnapshot();
        while (!capture.complete()) capture.advance(128);
        var builder = NexusTeleportRouteProjectionService.beginProjection(
                capture.result(), PLAYER, SOURCE.id(), TARGET.id(),
                (player, owner) -> false, unit -> false, () -> true);
        while (!builder.complete()) builder.advance(128);
        AtomicInteger resolutions = new AtomicInteger();

        var job = NexusTeleportRoutePlanningJob.begin(
                builder.result(), SOURCE, TARGET, context(), edge -> {
                    resolutions.incrementAndGet();
                    return Optional.of(input(edge, 0.9D));
                });

        assertTrue(job.complete());
        assertTrue(job.result().isEmpty());
        assertEquals(0, resolutions.get());
    }

    private static NexusTeleportRouteProjectionService.Projection projection(AtomicBoolean current) {
        NexusSpaceUnitSavedData registry = new NexusSpaceUnitSavedData();
        registry.put(record(SOURCE, SpaceUnitVisibility.PRIVATE));
        registry.put(record(FIRST_RELAY, SpaceUnitVisibility.PUBLIC));
        registry.put(record(SECOND_RELAY, SpaceUnitVisibility.PUBLIC));
        registry.put(record(TARGET, SpaceUnitVisibility.PRIVATE));
        var capture = registry.beginRecordSnapshot();
        while (!capture.complete()) capture.advance(8);
        var builder = NexusTeleportRouteProjectionService.beginProjection(
                capture.result(), PLAYER, SOURCE.id(), TARGET.id(),
                (player, owner) -> false, unit -> false, current::get);
        while (!builder.complete()) builder.advance(8);
        return builder.result();
    }

    private static NexusSpaceUnitRecord record(
            NexusTeleportRoute.Node node, SpaceUnitVisibility visibility) {
        return record(node, visibility, SpaceStructureSnapshot.GeometryState.EMPTY);
    }

    private static NexusSpaceUnitRecord record(
            NexusTeleportRoute.Node node, SpaceUnitVisibility visibility,
            SpaceStructureSnapshot.GeometryState geometry) {
        return new NexusSpaceUnitRecord(node.id(), node.type(), node.dimension(), node.pos(), id(91), "node",
                visibility, SpaceUnitStatus.ACTIVE, Set.of(), Set.of(),
                new SpaceStructureSnapshot(1, 1, 1, 0, 1, 0, 2, 0,
                        SpaceStructureSnapshot.MaterialState.EMPTY, geometry),
                0, 0);
    }

    private static SpaceStructureSnapshot.GeometryState denseGeometry() {
        List<Integer> cells = new ArrayList<>();
        int radius = SpaceStructureSnapshot.GeometryState.RADIUS;
        for (int x = -radius; x <= radius; x++) {
            for (int y = -radius; y <= radius; y++) {
                for (int z = -radius; z <= radius; z++) {
                    if (x != 0 || y != 0 || z != 0) {
                        cells.add(SpaceStructureSnapshot.GeometryState.pack(x, y, z, 8));
                    }
                }
            }
        }
        return new SpaceStructureSnapshot.GeometryState(1, cells);
    }

    private static NexusTeleportRouteEdgePreparation.EdgeInput input(
            NexusTeleportRoute.Edge edge, double stability) {
        int distance = Math.abs(edge.source().pos().getX() - edge.target().pos().getX());
        NexusMapQuote quote = new NexusMapQuote(
                stability, 1, distance,
                1, 1, 0, 0, 1, 20,
                0, 20, 0, 0, 0, 0,
                60, 60, 3, 3,
                0, 0, 0,
                false, "message.test", true, "");
        return new NexusTeleportRouteEdgePreparation.EdgeInput(quote, 0, 0, 0);
    }

    private static NexusTeleportRouteEdgePreparation.RouteContext context() {
        return new NexusTeleportRouteEdgePreparation.RouteContext(
                TeleportInterfaceType.COMPASS, false, false,
                new NexusTeleportQuoteCalculator.Resources(PLAYER, false, 20, 20, 20, 20));
    }

    private static NexusTeleportRoute.Node node(int id, int x) {
        return new NexusTeleportRoute.Node(id(id), SpaceUnitType.LODESTONE,
                Level.OVERWORLD, new BlockPos(x, 64, 0));
    }

    private static UUID id(int value) { return new UUID(0L, value); }
}
