package dev.totem.nexus.space;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusTeleportInterferenceCalculatorTest {
    private static final ResourceKey<Level> DIMENSION = ResourceKey.create(
            Registries.DIMENSION,
            Identifier.fromNamespaceAndPath("totem_nexus_test", "interference_balance"));
    private static final NexusTeleportRoute.Edge EDGE = new NexusTeleportRoute.Edge(
            node(1, 0, 0, 0), node(2, 100, 0, 0));

    @Test
    void cellWeightsAndFalloffAccumulateInFixedPointUnits() {
        var array = array(3, false, cell(1, 0, 0, 1), cell(2, 0, 0, 8));

        assertEquals(9L * NexusTeleportInterferenceGeometry.FALLOFF_SCALE,
                NexusTeleportInterferenceCalculator.weightedContribution(EDGE, array));
    }

    @Test
    void twentyFourWeightedUnitsReachHalfOfIdleOrBusyMaximum() {
        var idle = array(3, false, cell(1, 0, 0, 8), cell(2, 0, 0, 8), cell(3, 0, 0, 8));
        var busy = new NexusTeleportInterferenceCalculator.InterferingArray(
                idle.structure(), true, true);

        assertEquals(20, NexusTeleportInterferenceCalculator.arrayPenaltyTicks(EDGE, idle));
        assertEquals(40, NexusTeleportInterferenceCalculator.arrayPenaltyTicks(EDGE, busy));
    }

    @Test
    void saturationHasDiminishingReturnsAndNeverReachesArrayMaximum() {
        int first = NexusTeleportInterferenceCalculator.arrayPenaltyTicks(EDGE, weightedArray(3, 3, false));
        int second = NexusTeleportInterferenceCalculator.arrayPenaltyTicks(EDGE, weightedArray(3, 6, false));
        int third = NexusTeleportInterferenceCalculator.arrayPenaltyTicks(EDGE, weightedArray(3, 9, false));
        int denseIdle = NexusTeleportInterferenceCalculator.arrayPenaltyTicks(EDGE, denseArray(3, false));
        int denseBusy = NexusTeleportInterferenceCalculator.arrayPenaltyTicks(EDGE, denseArray(3, true));

        assertTrue(second - first > third - second);
        assertTrue(denseIdle < NexusTeleportInterferenceCalculator.IDLE_MAXIMUM_TICKS);
        assertTrue(denseBusy < NexusTeleportInterferenceCalculator.BUSY_MAXIMUM_TICKS);
        assertTrue(denseBusy > denseIdle);
    }

    @Test
    void signedEndpointResistanceReducesOrIncreasesTheAggregate() {
        var array = weightedArray(3, 3, false);

        assertEquals(15, NexusTeleportInterferenceCalculator.edgeTicks(EDGE, List.of(array), 5));
        assertEquals(25, NexusTeleportInterferenceCalculator.edgeTicks(EDGE, List.of(array), -5));
        assertEquals(0, NexusTeleportInterferenceCalculator.edgeTicks(EDGE, List.of(array), 30));
    }

    @Test
    void activeArraysAggregateWhileInactiveArraysDoNot() {
        var first = weightedArray(3, 3, false);
        var second = weightedArray(4, 3, false);
        var inactive = new NexusTeleportInterferenceCalculator.InterferingArray(
                weightedArray(5, 3, false).structure(), false, false);

        assertEquals(40, NexusTeleportInterferenceCalculator.edgeTicks(
                EDGE, List.of(first, second, inactive), 0));
    }

    @Test
    void aggregateIsClampedToThePerEdgeMaximumAfterResistance() {
        List<NexusTeleportInterferenceCalculator.InterferingArray> arrays = List.of(
                denseArray(3, true), denseArray(4, true), denseArray(5, true), denseArray(6, true));

        assertEquals(120, NexusTeleportInterferenceCalculator.edgeTicks(EDGE, arrays, 0));
        assertEquals(116, NexusTeleportInterferenceCalculator.edgeTicks(EDGE, arrays, 200));
    }

    private static NexusTeleportInterferenceCalculator.InterferingArray weightedArray(
            int id, int cellCount, boolean busy) {
        SpaceStructureSnapshot.GeometryState.Cell[] cells = new SpaceStructureSnapshot.GeometryState.Cell[cellCount];
        for (int index = 0; index < cellCount; index++) {
            int dx = index < 5 ? index - 5 : index - 4;
            cells[index] = cell(dx, 0, 0, 8);
        }
        return array(id, busy, cells);
    }

    private static NexusTeleportInterferenceCalculator.InterferingArray denseArray(int id, boolean busy) {
        List<SpaceStructureSnapshot.GeometryState.Cell> cells = new ArrayList<>();
        for (int dx = -5; dx <= 5; dx++) {
            for (int dy = -5; dy <= 5; dy++) {
                for (int dz = -5; dz <= 5; dz++) {
                    if (dx != 0 || dy != 0 || dz != 0) {
                        cells.add(cell(dx, dy, dz, 8));
                    }
                }
            }
        }
        return array(id, busy, cells.toArray(SpaceStructureSnapshot.GeometryState.Cell[]::new));
    }

    private static NexusTeleportInterferenceCalculator.InterferingArray array(
            int id,
            boolean busy,
            SpaceStructureSnapshot.GeometryState.Cell... cells) {
        var geometry = new SpaceStructureSnapshot.GeometryState(
                SpaceStructureSnapshot.GeometryState.CURRENT_SCHEMA_VERSION,
                List.of(cells).stream()
                        .map(value -> SpaceStructureSnapshot.GeometryState.pack(
                                value.dx(), value.dy(), value.dz(), value.weight()))
                        .toList());
        var structure = new NexusTeleportInterferenceGeometry.SavedStructure(
                uuid(id), DIMENSION, new BlockPos(50, 0, 0), geometry);
        return new NexusTeleportInterferenceCalculator.InterferingArray(structure, true, busy);
    }

    private static SpaceStructureSnapshot.GeometryState.Cell cell(int dx, int dy, int dz, int weight) {
        return new SpaceStructureSnapshot.GeometryState.Cell(dx, dy, dz, weight);
    }

    private static NexusTeleportRoute.Node node(int id, int x, int y, int z) {
        return new NexusTeleportRoute.Node(
                uuid(id), SpaceUnitType.LODESTONE, DIMENSION, new BlockPos(x, y, z));
    }

    private static UUID uuid(int value) {
        return new UUID(0L, value);
    }
}
