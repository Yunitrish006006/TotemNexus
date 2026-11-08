package dev.totem.nexus.space;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.UUID;

/** Server-thread-only bounded cache of raw per-interferer edge geometry. */
final class NexusTeleportEdgeGeometryCache {
    private static final int FORMULA_VERSION = 1;

    private final int maximumEntries;
    private final LinkedHashMap<Key, Long> entries = new LinkedHashMap<>(16, 0.75F, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, Long> eldest) {
            return size() > maximumEntries;
        }
    };

    NexusTeleportEdgeGeometryCache(int maximumEntries) {
        if (maximumEntries <= 0) throw new IllegalArgumentException("Edge cache capacity must be positive");
        this.maximumEntries = maximumEntries;
    }

    OptionalLong get(NexusTeleportRoute.Edge edge, UUID interfererId, long geometryEpoch) {
        Long contribution = entries.get(key(edge, interfererId, geometryEpoch));
        return contribution == null ? OptionalLong.empty() : OptionalLong.of(contribution);
    }

    void put(NexusTeleportRoute.Edge edge, UUID interfererId, long geometryEpoch, long contribution) {
        if (contribution < 0L) throw new IllegalArgumentException("Raw geometry contribution cannot be negative");
        entries.put(key(edge, interfererId, geometryEpoch), contribution);
    }

    int size() { return entries.size(); }

    void clear() { entries.clear(); }

    private static Key key(NexusTeleportRoute.Edge edge, UUID interfererId, long geometryEpoch) {
        if (geometryEpoch < 0L) throw new IllegalArgumentException("Geometry epoch cannot be negative");
        return new Key(Objects.requireNonNull(edge, "Teleport edge cannot be null"),
                Objects.requireNonNull(interfererId, "Interferer ID cannot be null"),
                geometryEpoch, FORMULA_VERSION);
    }

    private record Key(
            NexusTeleportRoute.Edge edge,
            UUID interfererId,
            long geometryEpoch,
            int formulaVersion) { }
}
