package dev.totem.nexus.space;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class NexusTeleportInterferenceIncrementalTest {
    private static final ResourceKey<Level> DIMENSION = ResourceKey.create(Registries.DIMENSION,
            Identifier.fromNamespaceAndPath("minecraft", "overworld"));
    private static final ResourceKey<Level> OTHER_DIMENSION = ResourceKey.create(Registries.DIMENSION,
            Identifier.fromNamespaceAndPath("minecraft", "the_nether"));
    private static final NexusTeleportRoute.Edge EDGE = edge(BlockPos.ZERO, new BlockPos(100, 0, 0));

    @Test
    void denseStructureConsumesOneArrayInspectionAndOneUnitPerCell() {
        var array = array(3, new BlockPos(50, 0, 0), denseGeometry(), true, true);
        var calculation = begin(List.of(array), 0);
        assertThrows(IllegalStateException.class, calculation::result);
        assertEquals(1, calculation.advance(1)); // Inspect array, but do not expand any cells.
        for (int cell = 0; cell < SpaceStructureSnapshot.GeometryState.MAX_CELLS; cell++) {
            assertFalse(calculation.complete());
            assertThrows(IllegalStateException.class, calculation::result);
            assertEquals(1, calculation.advance(1));
        }
        assertTrue(calculation.complete());
        assertEquals(NexusTeleportInterferenceCalculator.arrayPenaltyTicks(EDGE, array), calculation.result());
        assertEquals(0, calculation.advance(5));
    }

    @Test
    void exactEdgeCapStopsBeforeScanningRemainingDenseArrays() {
        var geometry = denseGeometry();
        List<NexusTeleportInterferenceCalculator.InterferingArray> arrays = new ArrayList<>();
        for (int index = 0; index < 20; index++) {
            arrays.add(array(index + 3, new BlockPos(50, 0, 0), geometry, true, true));
        }
        var calculation = begin(arrays, 0);

        int used = 0;
        while (!calculation.complete()) used += calculation.advance(64);

        assertEquals(NexusTeleportInterferenceCalculator.EDGE_MAXIMUM_TICKS, calculation.result());
        assertTrue(used <= 2 * (SpaceStructureSnapshot.GeometryState.MAX_CELLS + 1));
        assertTrue(used < arrays.size() * (SpaceStructureSnapshot.GeometryState.MAX_CELLS + 1));
    }

    @Test
    void skippedArraysStillConsumeBudgetWithoutDecodingTheirCells() {
        var geometry = denseGeometry();
        List<NexusTeleportInterferenceCalculator.InterferingArray> arrays = new ArrayList<>();
        for (int index = 0; index < 100; index++) {
            arrays.add(array(index + 3, new BlockPos(50, 0, 0), geometry, false, false));
            arrays.add(array(index + 103, new BlockPos(50, 1000, 0), geometry, true, false));
        }
        arrays.add(array(1, new BlockPos(50, 0, 0), geometry, true, true)); // source
        arrays.add(array(2, new BlockPos(50, 0, 0), geometry, true, true)); // target
        arrays.add(array(300, new BlockPos(50, 0, 0), SpaceStructureSnapshot.GeometryState.EMPTY, true, false));
        arrays.add(array(302, new BlockPos(50, 0, 0),
                new SpaceStructureSnapshot.GeometryState(2, geometry.packedCells()), true, false));
        arrays.add(array(303, new BlockPos(50, 0, 0),
                new SpaceStructureSnapshot.GeometryState(1, List.of()), true, false));
        arrays.add(new NexusTeleportInterferenceCalculator.InterferingArray(
                new NexusTeleportInterferenceGeometry.SavedStructure(new UUID(0, 301), OTHER_DIMENSION,
                        new BlockPos(50, 0, 0), geometry), true, true));
        var calculation = begin(arrays, 0);
        int used = 0;
        while (!calculation.complete()) {
            int slice = calculation.advance(7);
            assertTrue(slice > 0 && slice <= 7);
            used += slice;
        }
        assertEquals(arrays.size(), used);
        assertEquals(0, calculation.result());
    }

    @Test
    void sliceSizesMatchOriginalGeometryAndSaturationAcrossEdgesAndResistance() {
        Random random = new Random(14831);
        List<NexusTeleportInterferenceCalculator.InterferingArray> arrays = new ArrayList<>();
        for (int index = 0; index < 36; index++) {
            arrays.add(array(index + 3, new BlockPos(random.nextInt(320) - 110,
                            random.nextInt(280) - 140, random.nextInt(280) - 140),
                    new SpaceStructureSnapshot.GeometryState(1, List.of(
                            pack(-5, -5, -5, 1), pack(5, 5, 5, 8), pack(1, 0, 0, 4))),
                    index % 5 != 0, index % 2 == 0));
        }
        var snapshot = new NexusTeleportInterferenceCalculator.SavedArrays(arrays);
        List<NexusTeleportRoute.Edge> edges = List.of(EDGE,
                edge(new BlockPos(-10, -100, 0), new BlockPos(40, 200, 80)),
                edge(BlockPos.ZERO, BlockPos.ZERO),
                new NexusTeleportRoute.Edge(EDGE.source(), new NexusTeleportRoute.Node(
                        EDGE.target().id(), SpaceUnitType.LODESTONE, OTHER_DIMENSION, EDGE.target().pos())));
        for (var edge : edges) {
            long original = arrays.stream().mapToLong(array ->
                    NexusTeleportInterferenceCalculator.arrayPenaltyTicks(edge, array)).sum();
            for (int resistance : new int[]{Integer.MIN_VALUE, -17, 0, 19, 200, Integer.MAX_VALUE}) {
                int expected = (int) Math.max(0L, Math.min(120L, original - resistance));
                for (int budget : new int[]{1, 3, 31, 4096}) {
                    var calculation = NexusTeleportInterferenceCalculator.begin(edge, snapshot, resistance);
                    while (!calculation.complete()) {
                        int used = calculation.advance(budget);
                        assertTrue(used > 0 && used <= budget);
                    }
                    assertEquals(expected, calculation.result());
                }
                assertEquals(expected, NexusTeleportInterferenceCalculator.edgeTicks(edge, arrays, resistance));
            }
        }
    }

    @Test
    void snapshotIsStableAndInvalidBudgetsDoNotConsumeWork() {
        List<NexusTeleportInterferenceCalculator.InterferingArray> arrays = new ArrayList<>();
        arrays.add(array(3, new BlockPos(50, 0, 0),
                new SpaceStructureSnapshot.GeometryState(1, List.of(pack(1, 0, 0, 8))), true, false));
        var calculation = begin(arrays, 0);
        arrays.clear();
        assertThrows(IllegalArgumentException.class, () -> calculation.advance(0));
        assertThrows(IllegalArgumentException.class, () -> calculation.advance(-1));
        assertEquals(2, calculation.advance(10)); // one inspection plus one cell
        assertEquals(10, calculation.result()); // 40 * 8 / (24 + 8)
        var empty = begin(List.of(), -5);
        assertTrue(empty.complete());
        assertEquals(0, empty.advance(1));
        assertEquals(5, empty.result()); // preserve the existing signed-resistance policy
    }

    @Test
    void conservativeEnvelopeRetainsCellsNearCorridorBoundary() {
        var array = array(3, new BlockPos(50, 132, 0),
                new SpaceStructureSnapshot.GeometryState(1, List.of(pack(1, -5, 0, 8))), true, false);
        assertTrue(NexusTeleportInterferenceGeometry.mayContribute(EDGE, array.structure()));
        assertTrue(NexusTeleportInterferenceCalculator.weightedContribution(EDGE, array) > 0);
        var calculation = begin(List.of(array), 0);
        assertEquals(2, calculation.advance(10));
        assertEquals(NexusTeleportInterferenceCalculator.arrayPenaltyTicks(EDGE, array), calculation.result());
    }

    @Test
    void cacheReusesRawGeometryButAppliesCurrentBusyStateAndEpoch() {
        var geometry = new SpaceStructureSnapshot.GeometryState(1, List.of(pack(1, 0, 0, 8)));
        var cache = new NexusTeleportEdgeGeometryCache(4);
        var idle = array(3, new BlockPos(50, 0, 0), geometry, true, false);
        var first = begin(List.of(idle), 0, cache, 7L);
        assertEquals(2, first.advance(10));
        assertEquals(10, first.result());
        assertEquals(1, cache.size());

        var busy = array(3, new BlockPos(50, 0, 0), geometry, true, true);
        var hit = begin(List.of(busy), 0, cache, 7L);
        assertEquals(1, hit.advance(10));
        assertEquals(20, hit.result());

        var newEpoch = begin(List.of(idle), 0, cache, 8L);
        assertEquals(2, newEpoch.advance(10));
        assertEquals(10, newEpoch.result());
    }

    @Test
    void completedCalculationDoesNotPublishCacheUntilResultIsAccepted() {
        var geometry = new SpaceStructureSnapshot.GeometryState(1, List.of(pack(1, 0, 0, 8)));
        var cache = new NexusTeleportEdgeGeometryCache(4);
        var array = array(3, new BlockPos(50, 0, 0), geometry, true, false);
        var abandoned = begin(List.of(array), 0, cache, 9L);
        assertEquals(2, abandoned.advance(10));
        assertTrue(abandoned.complete());
        assertEquals(0, cache.size());

        var retry = begin(List.of(array), 0, cache, 9L);
        assertEquals(2, retry.advance(10));
        assertEquals(10, retry.result());
        assertEquals(1, cache.size());
    }

    private static NexusTeleportInterferenceCalculator.Calculation begin(
            List<NexusTeleportInterferenceCalculator.InterferingArray> arrays, int resistance) {
        return NexusTeleportInterferenceCalculator.begin(EDGE,
                new NexusTeleportInterferenceCalculator.SavedArrays(arrays), resistance);
    }

    private static NexusTeleportInterferenceCalculator.Calculation begin(
            List<NexusTeleportInterferenceCalculator.InterferingArray> arrays,
            int resistance,
            NexusTeleportEdgeGeometryCache cache,
            long geometryEpoch) {
        return NexusTeleportInterferenceCalculator.begin(EDGE,
                new NexusTeleportInterferenceCalculator.SavedArrays(arrays), resistance, cache, geometryEpoch);
    }

    private static SpaceStructureSnapshot.GeometryState denseGeometry() {
        List<Integer> cells = new ArrayList<>();
        int radius = SpaceStructureSnapshot.GeometryState.RADIUS;
        for (int x = -radius; x <= radius; x++) {
            for (int y = -radius; y <= radius; y++) {
                for (int z = -radius; z <= radius; z++) {
                    if (x != 0 || y != 0 || z != 0) cells.add(pack(x, y, z, 8));
                }
            }
        }
        return new SpaceStructureSnapshot.GeometryState(1, cells);
    }

    private static int pack(int x, int y, int z, int weight) {
        return SpaceStructureSnapshot.GeometryState.pack(x, y, z, weight);
    }

    private static NexusTeleportInterferenceCalculator.InterferingArray array(int id, BlockPos pos,
            SpaceStructureSnapshot.GeometryState geometry, boolean active, boolean busy) {
        return new NexusTeleportInterferenceCalculator.InterferingArray(
                new NexusTeleportInterferenceGeometry.SavedStructure(new UUID(0, id), DIMENSION, pos, geometry),
                active, busy);
    }

    private static NexusTeleportRoute.Edge edge(BlockPos source, BlockPos target) {
        return new NexusTeleportRoute.Edge(
                new NexusTeleportRoute.Node(new UUID(0, 1), SpaceUnitType.LODESTONE, DIMENSION, source),
                new NexusTeleportRoute.Node(new UUID(0, 2), SpaceUnitType.LODESTONE, DIMENSION, target));
    }
}
