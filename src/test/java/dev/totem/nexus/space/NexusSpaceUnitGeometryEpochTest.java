package dev.totem.nexus.space;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class NexusSpaceUnitGeometryEpochTest {
    static {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void creationUpdateDeletionAndReloadAdvanceEpochWithoutScanningCache() {
        var data = new NexusSpaceUnitSavedData();
        long emptyEpoch = data.geometryEpoch();
        var active = record(1, SpaceUnitType.LODESTONE, SpaceUnitStatus.ACTIVE, new BlockPos(0, 64, 0));
        data.put(active);
        long createdEpoch = data.geometryEpoch();
        assertTrue(createdEpoch > emptyEpoch);

        var edge = new NexusTeleportRoute.Edge(node(10, 0), node(11, 100));
        data.edgeGeometryCache().put(edge, active.id(), createdEpoch, 8L);
        var moved = active.withLocation(Level.OVERWORLD, new BlockPos(20, 64, 0), 1L);
        data.put(moved);
        long movedEpoch = data.geometryEpoch();
        assertTrue(movedEpoch > createdEpoch);
        assertEquals(1, data.edgeGeometryCache().size());
        assertTrue(data.edgeGeometryCache().get(edge, active.id(), movedEpoch).isEmpty());

        var geometry = new SpaceStructureSnapshot.GeometryState(1,
                java.util.List.of(SpaceStructureSnapshot.GeometryState.pack(1, 0, 0, 8)));
        var rescanned = moved.withStructure(new SpaceStructureSnapshot(1, 1, 1, 0, 1, 0, 2, 0,
                SpaceStructureSnapshot.MaterialState.EMPTY, geometry), 2L);
        data.put(rescanned);
        long rescannedEpoch = data.geometryEpoch();
        assertTrue(rescannedEpoch > movedEpoch);

        data.put(rescanned.withStatus(SpaceUnitStatus.DISABLED, 3L));
        assertTrue(data.geometryEpoch() > rescannedEpoch);

        var inactiveDeath = record(2, SpaceUnitType.DEATH, SpaceUnitStatus.DISABLED,
                new BlockPos(40, 64, 0));
        data.put(inactiveDeath);
        long deathEpoch = data.geometryEpoch();
        assertTrue(data.purgeInactiveDeathUnit(inactiveDeath.id()));
        assertTrue(data.geometryEpoch() > deathEpoch);

        var reloaded = new NexusSpaceUnitSavedData();
        assertTrue(reloaded.geometryEpoch() > data.geometryEpoch());
        assertNotSame(data.edgeGeometryCache(), reloaded.edgeGeometryCache());
        assertEquals(0, reloaded.edgeGeometryCache().size());
    }

    private static NexusSpaceUnitRecord record(
            int id, SpaceUnitType type, SpaceUnitStatus status, BlockPos pos) {
        return new NexusSpaceUnitRecord(new UUID(0, id), type, Level.OVERWORLD, pos,
                new UUID(0, 90), "node", SpaceUnitVisibility.PRIVATE, status,
                Set.of(), Set.of(), SpaceStructureSnapshot.EMPTY, 0L, 0L);
    }

    private static NexusTeleportRoute.Node node(int id, int x) {
        return new NexusTeleportRoute.Node(new UUID(0, id), SpaceUnitType.LODESTONE,
                Level.OVERWORLD, new BlockPos(x, 64, 0));
    }
}
