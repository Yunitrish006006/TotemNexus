package dev.totem.nexus.space;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class NexusTeleportRouteProjectionIncrementalTest {
    private static final UUID PLAYER = id(900);
    private static final UUID OTHER = id(901);
    private static final UUID SOURCE = id(10_000);
    private static final UUID TARGET = id(20_000);

    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void budgetsAllRecordsAndKeepsPrivateInterferenceOutOfRelayMetadata() {
        var registry = new NexusSpaceUnitSavedData();
        registry.put(record(1, SpaceUnitVisibility.PUBLIC, SpaceUnitStatus.ACTIVE, SpaceUnitType.LODESTONE));
        registry.put(record(2, SpaceUnitVisibility.PRIVATE, SpaceUnitStatus.ACTIVE, SpaceUnitType.LODESTONE));
        registry.put(record(3, SpaceUnitVisibility.PUBLIC, SpaceUnitStatus.DISABLED, SpaceUnitType.LODESTONE));
        registry.put(record(4, SpaceUnitVisibility.PUBLIC, SpaceUnitStatus.ACTIVE, SpaceUnitType.DEATH));
        registry.put(record(5, SpaceUnitVisibility.HIDDEN, SpaceUnitStatus.ACTIVE, SpaceUnitType.LODESTONE));
        registry.put(record(6, SpaceUnitVisibility.FRIENDS, SpaceUnitStatus.ACTIVE, SpaceUnitType.LODESTONE));
        AtomicInteger busyReads = new AtomicInteger();
        AtomicInteger friendReads = new AtomicInteger();
        var builder = NexusTeleportRouteProjectionService.beginProjection(snapshot(registry), PLAYER, SOURCE, TARGET,
                (player, owner) -> { friendReads.incrementAndGet(); return true; },
                unit -> { busyReads.incrementAndGet(); return unit.equals(id(2)); }, () -> true);
        assertEquals(0, busyReads.get());
        assertEquals(0, friendReads.get());
        assertThrows(IllegalStateException.class, builder::result);
        int work = 0;
        while (!builder.complete()) {
            int used = builder.advance(2);
            assertTrue(used > 0 && used <= 2);
            work += used;
        }
        assertEquals(6, work);
        assertEquals(4, busyReads.get());
        assertEquals(4, friendReads.get());
        var projected = builder.result();
        assertEquals(List.of(id(1), id(6)), projected.relays().candidates().stream()
                .map(NexusTeleportRoute.Node::id).toList());
        assertEquals(50, finish(projected.beginInterference(edge(), 0), 1)); // private busy array adds 20
        assertEquals(0, builder.advance(1));
        assertSame(projected, builder.result());
        assertThrows(UnsupportedOperationException.class, () -> projected.relays().candidates().clear());
    }

    @Test
    void explicitAccessGrantsStillApplyButHiddenNodesNeverBecomeRelays() {
        var registry = new NexusSpaceUnitSavedData();
        registry.put(record(1, SpaceUnitVisibility.PRIVATE, SpaceUnitStatus.ACTIVE, SpaceUnitType.LODESTONE)
                .withAdministrator(PLAYER, true, 1));
        registry.put(record(2, SpaceUnitVisibility.PRIVATE, SpaceUnitStatus.ACTIVE, SpaceUnitType.LODESTONE)
                .withAllowedPlayer(PLAYER, true, 1));
        registry.put(record(3, SpaceUnitVisibility.HIDDEN, SpaceUnitStatus.ACTIVE, SpaceUnitType.LODESTONE)
                .withAdministrator(PLAYER, true, 1));
        var builder = builder(registry, new AtomicBoolean(true));
        while (!builder.complete()) builder.advance(1);
        assertEquals(List.of(id(1), id(2)), builder.result().relays().candidates().stream()
                .map(NexusTeleportRoute.Node::id).toList());
    }

    @Test
    void productionAuthorizationPredicateCanRejectVisibleButUnusableRelays() {
        var registry = new NexusSpaceUnitSavedData();
        registry.put(publicArray(1));
        registry.put(publicArray(2));
        var builder = NexusTeleportRouteProjectionService.beginProjection(
                snapshot(registry), PLAYER, SOURCE, TARGET,
                (NexusSpaceUnitRecord unit) -> unit.id().equals(id(2)),
                unit -> false, () -> true);

        while (!builder.complete()) builder.advance(1);

        assertEquals(List.of(id(2)), builder.result().relays().candidates().stream()
                .map(NexusTeleportRoute.Node::id).toList());
    }

    @Test
    void candidateCapIsDeterministicAndAppliedAfterExcludingSourceAndTarget() {
        var registry = new NexusSpaceUnitSavedData();
        for (int index = 150; index >= 1; index--) registry.put(publicArray(index));
        var builder = NexusTeleportRouteProjectionService.beginProjection(snapshot(registry), PLAYER, id(1), id(2),
                (player, owner) -> false, unit -> false, () -> true);
        while (!builder.complete()) builder.advance(7);
        var expected = NexusTeleportRouteProjectionService.authorizedRelays(registry, PLAYER, (a, b) -> false)
                .candidates().stream().filter(node -> !node.id().equals(id(1)) && !node.id().equals(id(2)))
                .limit(NexusTeleportRoutePlanner.MAX_RELAY_CANDIDATES).toList();
        assertEquals(expected, builder.result().relays().candidates());
        assertEquals(128, expected.size());
        assertEquals(id(3), expected.getFirst().id());
        assertEquals(id(130), expected.getLast().id());
    }

    @Test
    void pagedInterferersFeedIndependentBudgetedCursorsWithoutFlattening() {
        var registry = new NexusSpaceUnitSavedData();
        for (int index = 1; index <= 130; index++) registry.put(
                record(index, SpaceUnitVisibility.PRIVATE, SpaceUnitStatus.ACTIVE, SpaceUnitType.LODESTONE));
        var builder = builder(registry, new AtomicBoolean(true));
        while (!builder.complete()) builder.advance(3);
        var projected = builder.result();
        assertTrue(projected.relays().candidates().isEmpty());
        var first = projected.beginInterference(edge(), 1200);
        var second = projected.beginInterference(edge(), 1200);
        int used = 0;
        while (!first.complete()) {
            assertEquals(1, first.advance(1));
            used++;
        }
        assertEquals(262, used); // one X/Z bucket step, then one inspection and cell per array
        assertEquals(100, first.result());
        assertEquals(first.result(), finish(second, 17));
        assertEquals(NexusTeleportRouteProjectionService.aggregateInterference(
                registry, edge(), 1200, unit -> false).aggregateTicks(), first.result());
    }

    @Test
    void dimensionSpatialIndexRejectsDistantArraysBeforePerEdgeWork() {
        var registry = new NexusSpaceUnitSavedData();
        registry.put(recordAt(1, new BlockPos(50, 64, 0), SpaceUnitVisibility.PRIVATE));
        for (int index = 2; index <= 150; index++) {
            registry.put(recordAt(index, new BlockPos(index * 256, 64, 20_000),
                    SpaceUnitVisibility.PRIVATE));
        }
        var builder = builder(registry, new AtomicBoolean(true));
        while (!builder.complete()) builder.advance(16);

        var calculation = builder.result().beginInterference(edge(), 0);
        int used = 0;
        while (!calculation.complete()) used += calculation.advance(1);

        assertEquals(5, used); // two X buckets, one Z bucket, one nearby inspection and one cell
        assertEquals(10, calculation.result());
    }

    @Test
    void spatialQueryConstructionDefersEveryCandidateBucketToBudgetedAdvance() {
        var registry = new NexusSpaceUnitSavedData();
        for (int index = 1; index <= 64; index++) {
            registry.put(recordAt(index, new BlockPos(index * 256, 64, 20_000),
                    SpaceUnitVisibility.PRIVATE));
        }
        var builder = builder(registry, new AtomicBoolean(true));
        while (!builder.complete()) builder.advance(16);
        var longEdge = new NexusTeleportRoute.Edge(
                new NexusTeleportRoute.Node(SOURCE, SpaceUnitType.LODESTONE, Level.OVERWORLD,
                        new BlockPos(0, 64, 0)),
                new NexusTeleportRoute.Node(TARGET, SpaceUnitType.LODESTONE, Level.OVERWORLD,
                        new BlockPos(64 * 256, 64, 0)));

        var calculation = builder.result().beginInterference(longEdge, 0);
        assertFalse(calculation.complete());
        int used = 0;
        while (!calculation.complete()) {
            assertEquals(1, calculation.advance(1));
            used++;
        }

        assertEquals(64, used); // every non-matching X bucket is visited under the work budget
        assertEquals(0, calculation.result());
    }

    @Test
    void registryOrExternalEpochChangesInvalidateUnfinishedAndFinishedProjections() {
        var registry = new NexusSpaceUnitSavedData();
        registry.put(publicArray(1));
        registry.put(publicArray(2));
        var current = new AtomicBoolean(true);
        var builder = builder(registry, current);
        builder.advance(1);
        current.set(false);
        assertThrows(IllegalStateException.class, () -> builder.advance(1));
        current.set(true);
        assertThrows(IllegalStateException.class, builder::result); // invalidation is latched
        assertFalse(builder.complete());

        var changedRegistry = builder(registry, new AtomicBoolean(true));
        changedRegistry.advance(1);
        registry.put(publicArray(3));
        assertThrows(IllegalStateException.class, () -> changedRegistry.advance(1));

        var finished = builder(registry, new AtomicBoolean(true));
        finished.advance(10);
        var result = finished.result();
        var calculation = result.beginInterference(edge(), 0);
        calculation.advance(1);
        registry.put(publicArray(1).withName("changed", 1));
        assertFalse(result.isCurrent());
        assertThrows(IllegalStateException.class, result::relays);
        assertThrows(IllegalStateException.class, () -> calculation.advance(1));
        assertThrows(IllegalStateException.class, calculation::result);
    }

    @Test
    void completedInterferenceCannotBePublishedAfterBusyOrFriendshipEpochChanges() {
        var registry = new NexusSpaceUnitSavedData();
        registry.put(publicArray(1));
        var current = new AtomicBoolean(true);
        var builder = builder(registry, current);
        builder.advance(1);
        var result = builder.result();
        var calculation = result.beginInterference(edge(), 0);
        assertEquals(10, finish(calculation, 4));
        current.set(false);
        assertThrows(IllegalStateException.class, calculation::result);
        assertThrows(IllegalStateException.class, () -> result.beginInterference(edge(), 0));
        current.set(true);
        assertFalse(result.isCurrent());
        assertFalse(calculation.complete());
    }

    @Test
    void callbackFailureOrMidBatchInvalidationCannotPublishPartialData() {
        var registry = new NexusSpaceUnitSavedData();
        registry.put(publicArray(1));
        var failure = NexusTeleportRouteProjectionService.beginProjection(snapshot(registry), PLAYER, SOURCE, TARGET,
                (player, owner) -> { throw new IllegalStateException("unavailable friendship snapshot"); },
                unit -> false, () -> true);
        assertThrows(IllegalStateException.class, () -> failure.advance(1));
        assertThrows(IllegalStateException.class, failure::result);
        assertThrows(IllegalStateException.class, () -> failure.advance(1));
        var current = new AtomicBoolean(true);
        var changed = NexusTeleportRouteProjectionService.beginProjection(snapshot(registry), PLAYER, SOURCE, TARGET,
                (player, owner) -> false, unit -> { current.set(false); return false; }, current::get);
        assertThrows(IllegalStateException.class, () -> changed.advance(1));
        assertThrows(IllegalStateException.class, changed::result);
    }

    @Test
    void emptyAndInvalidBudgetsAreHandledWithoutPartialResults() {
        var empty = builder(new NexusSpaceUnitSavedData(), new AtomicBoolean(true));
        assertThrows(IllegalArgumentException.class, () -> empty.advance(0));
        assertThrows(IllegalArgumentException.class, () -> empty.advance(-1));
        assertThrows(IllegalStateException.class, empty::result);
        assertEquals(0, empty.advance(1));
        assertTrue(empty.complete());
        assertTrue(empty.result().relays().candidates().isEmpty());
        assertEquals(0, finish(empty.result().beginInterference(edge(), 0), 1));
    }

    private static NexusTeleportRouteProjectionService.ProjectionBuilder builder(
            NexusSpaceUnitSavedData registry, AtomicBoolean current) {
        return NexusTeleportRouteProjectionService.beginProjection(snapshot(registry), PLAYER, SOURCE, TARGET,
                (player, owner) -> false, unit -> false, current::get);
    }

    private static NexusSpaceUnitRecordSnapshot snapshot(NexusSpaceUnitSavedData registry) {
        var capture = registry.beginRecordSnapshot();
        while (!capture.complete()) capture.advance(7);
        return capture.result();
    }

    private static int finish(NexusTeleportInterferenceCalculator.Calculation calculation, int budget) {
        while (!calculation.complete()) {
            int used = calculation.advance(budget);
            assertTrue(used > 0 && used <= budget);
        }
        return calculation.result();
    }

    private static NexusSpaceUnitRecord publicArray(int index) {
        return record(index, SpaceUnitVisibility.PUBLIC, SpaceUnitStatus.ACTIVE, SpaceUnitType.LODESTONE);
    }

    private static NexusSpaceUnitRecord record(int index, SpaceUnitVisibility visibility,
            SpaceUnitStatus status, SpaceUnitType type) {
        return recordAt(index, new BlockPos(index, 64, 0), visibility, status, type);
    }

    private static NexusSpaceUnitRecord recordAt(
            int index, BlockPos position, SpaceUnitVisibility visibility) {
        return recordAt(index, position, visibility, SpaceUnitStatus.ACTIVE, SpaceUnitType.LODESTONE);
    }

    private static NexusSpaceUnitRecord recordAt(int index, BlockPos position,
            SpaceUnitVisibility visibility, SpaceUnitStatus status, SpaceUnitType type) {
        var geometry = new SpaceStructureSnapshot.GeometryState(1,
                List.of(SpaceStructureSnapshot.GeometryState.pack(1, 0, 0, 8)));
        var structure = new SpaceStructureSnapshot(1, 1, 1, 0, 1, 0, 2, 0,
                SpaceStructureSnapshot.MaterialState.EMPTY, geometry);
        return new NexusSpaceUnitRecord(id(index), type, Level.OVERWORLD, position, OTHER,
                "node " + index, visibility, status, Set.of(), Set.of(), structure, 0, 0);
    }

    private static NexusTeleportRoute.Edge edge() {
        return new NexusTeleportRoute.Edge(
                new NexusTeleportRoute.Node(SOURCE, SpaceUnitType.LODESTONE, Level.OVERWORLD, new BlockPos(0, 64, 0)),
                new NexusTeleportRoute.Node(TARGET, SpaceUnitType.LODESTONE, Level.OVERWORLD, new BlockPos(500, 64, 0)));
    }

    private static UUID id(int value) { return new UUID(0, value); }
}
