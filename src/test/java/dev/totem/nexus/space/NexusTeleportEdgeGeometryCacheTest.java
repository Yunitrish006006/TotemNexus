package dev.totem.nexus.space;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class NexusTeleportEdgeGeometryCacheTest {
    private static final ResourceKey<Level> DIMENSION = ResourceKey.create(Registries.DIMENSION,
            Identifier.fromNamespaceAndPath("minecraft", "overworld"));
    private static final NexusTeleportRoute.Node SOURCE = node(1, 0);
    private static final NexusTeleportRoute.Node TARGET = node(2, 100);
    private static final NexusTeleportRoute.Edge EDGE = new NexusTeleportRoute.Edge(SOURCE, TARGET);
    private static final UUID FIRST = new UUID(0, 3);
    private static final UUID SECOND = new UUID(0, 4);
    private static final UUID THIRD = new UUID(0, 5);

    @Test
    void boundedAccessOrderEvictsLeastRecentlyUsedEntry() {
        var cache = new NexusTeleportEdgeGeometryCache(2);
        cache.put(EDGE, FIRST, 1L, 11L);
        cache.put(EDGE, SECOND, 1L, 22L);
        assertEquals(11L, cache.get(EDGE, FIRST, 1L).orElseThrow());

        cache.put(EDGE, THIRD, 1L, 33L);

        assertTrue(cache.get(EDGE, SECOND, 1L).isEmpty());
        assertEquals(11L, cache.get(EDGE, FIRST, 1L).orElseThrow());
        assertEquals(33L, cache.get(EDGE, THIRD, 1L).orElseThrow());
        assertEquals(2, cache.size());
    }

    @Test
    void edgeDirectionAndGeometryEpochAreDistinctKeys() {
        var cache = new NexusTeleportEdgeGeometryCache(4);
        cache.put(EDGE, FIRST, 7L, 11L);

        assertEquals(11L, cache.get(EDGE, FIRST, 7L).orElseThrow());
        assertTrue(cache.get(EDGE, FIRST, 8L).isEmpty());
        assertTrue(cache.get(new NexusTeleportRoute.Edge(TARGET, SOURCE), FIRST, 7L).isEmpty());
    }

    @Test
    void rejectsInvalidCapacityEpochAndContribution() {
        assertThrows(IllegalArgumentException.class, () -> new NexusTeleportEdgeGeometryCache(0));
        var cache = new NexusTeleportEdgeGeometryCache(1);
        assertThrows(IllegalArgumentException.class, () -> cache.get(EDGE, FIRST, -1L));
        assertThrows(IllegalArgumentException.class, () -> cache.put(EDGE, FIRST, 0L, -1L));
    }

    private static NexusTeleportRoute.Node node(int id, int x) {
        return new NexusTeleportRoute.Node(new UUID(0, id), SpaceUnitType.LODESTONE,
                DIMENSION, new BlockPos(x, 0, 0));
    }
}
