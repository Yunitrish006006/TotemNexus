package dev.totem.nexus.space;

import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpaceStructureSnapshotTest {
    @Test
    void legacyMaterialMapsDecodeAsStaleUntilTheServerRescansThem() {
        SpaceStructureSnapshot snapshot = new SpaceStructureSnapshot(
                0, 0, 0, 0, 0, 0, 0, 0,
                new SpaceStructureSnapshot.MaterialState(Map.of("profile_revision", 1), Map.of(), Map.of()));

        assertTrue(snapshot.materialSnapshotStale());
    }

    @Test
    void currentMaterialSnapshotRetainsExpansionDiagnostics() {
        SpaceStructureSnapshot snapshot = new SpaceStructureSnapshot(
                0, 0, 0, 0, 0, 0, 0, 0,
                new SpaceStructureSnapshot.MaterialState(
                        SpaceStructureSnapshot.MaterialState.CURRENT_SCHEMA_VERSION,
                        Map.of("profile_revision", 3),
                        Map.of("iron", 2),
                        Map.of("iron", Map.of("structure_capacity", 4)),
                        Map.of(),
                        Map.of("minecraft:iron_block", 2),
                        false));

        assertEquals(false, snapshot.materialSnapshotStale());
        assertEquals(2, snapshot.localExpansionPathCounts().get("minecraft:iron_block"));
        assertEquals(4, snapshot.materialFamilyContributions().get("iron").get("structure_capacity"));
        assertFalse(snapshot.teleportArrayExpansionModeKnown());
    }

    @Test
    void expansionModeMustBeExplicitEvenThoughLegacyMissingValuesDecodeAsZero() {
        SpaceStructureSnapshot local = new SpaceStructureSnapshot(
                0, 0, 0, 0, 0, 0, 0, 0,
                new SpaceStructureSnapshot.MaterialState(
                        SpaceStructureSnapshot.MaterialState.CURRENT_SCHEMA_VERSION,
                        Map.of("profile_revision", 3, "expansion_mode", 0),
                        Map.of(), Map.of(), Map.of(), Map.of(), false));
        SpaceStructureSnapshot missing = new SpaceStructureSnapshot(
                0, 0, 0, 0, 0, 0, 0, 0,
                new SpaceStructureSnapshot.MaterialState(
                        SpaceStructureSnapshot.MaterialState.CURRENT_SCHEMA_VERSION,
                        Map.of("profile_revision", 3),
                        Map.of(), Map.of(), Map.of(), Map.of(), false));

        assertTrue(local.teleportArrayExpansionModeKnown());
        assertEquals(0, local.teleportArrayExpansionModeCode());
        assertFalse(missing.teleportArrayExpansionModeKnown());
        assertEquals(0, missing.teleportArrayExpansionModeCode());
    }

    @Test
    void geometryRoundTripRetainsSortedRelativeCellsAndBoundedWeights() {
        BlockPos origin = new BlockPos(100, 64, -30);
        BlockPos east = origin.east();
        BlockPos corner = origin.offset(-5, 5, 5);
        SpaceStructureSnapshot.GeometryState geometry = SpaceStructureSnapshot.GeometryState.capture(
                origin,
                List.of(east, corner),
                position -> position.equals(east) ? 3 : 99);

        var encoded = SpaceStructureSnapshot.GeometryState.CODEC.encodeStart(JsonOps.INSTANCE, geometry).getOrThrow();
        var restored = SpaceStructureSnapshot.GeometryState.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow();

        assertEquals(geometry, restored);
        assertFalse(restored.stale());
        assertEquals(List.of(
                new SpaceStructureSnapshot.GeometryState.Cell(1, 0, 0, 3),
                new SpaceStructureSnapshot.GeometryState.Cell(-5, 5, 5, 8)), restored.cells());
    }

    @Test
    void legacySnapshotWithoutGeometryDecodesAsStaleAndEmpty() {
        SpaceStructureSnapshot restored = SpaceStructureSnapshot.CODEC
                .parse(JsonOps.INSTANCE, new JsonObject())
                .getOrThrow();

        assertTrue(restored.geometrySnapshotStale());
        assertTrue(restored.geometry().packedCells().isEmpty());
    }

    @Test
    void geometryRejectsOutOfBoundsOriginAndDuplicateCells() {
        int cell = SpaceStructureSnapshot.GeometryState.pack(1, 0, 0, 1);

        assertThrows(IllegalArgumentException.class,
                () -> SpaceStructureSnapshot.GeometryState.pack(6, 0, 0, 1));
        assertThrows(IllegalArgumentException.class,
                () -> SpaceStructureSnapshot.GeometryState.pack(0, 0, 0, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new SpaceStructureSnapshot.GeometryState(
                        SpaceStructureSnapshot.GeometryState.CURRENT_SCHEMA_VERSION,
                        List.of(cell, cell)));
    }

    @Test
    void geometryExactlyFitsTheBoundedElevenCubedEnvelopeWithoutTheOrigin() {
        BlockPos origin = BlockPos.ZERO;
        List<BlockPos> positions = new ArrayList<>();
        for (int dx = -5; dx <= 5; dx++) {
            for (int dy = -5; dy <= 5; dy++) {
                for (int dz = -5; dz <= 5; dz++) {
                    if (dx != 0 || dy != 0 || dz != 0) {
                        positions.add(origin.offset(dx, dy, dz));
                    }
                }
            }
        }

        SpaceStructureSnapshot.GeometryState geometry = SpaceStructureSnapshot.GeometryState.capture(
                origin, positions, ignored -> 1);

        assertEquals(1330, SpaceStructureSnapshot.GeometryState.MAX_CELLS);
        assertEquals(SpaceStructureSnapshot.GeometryState.MAX_CELLS, geometry.cells().size());
    }
}
