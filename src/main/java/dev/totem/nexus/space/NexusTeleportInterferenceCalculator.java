package dev.totem.nexus.space;

import java.util.ArrayList;
import java.util.List;
import java.util.Iterator;
import java.util.Objects;
import java.util.OptionalLong;

/** Fixed-point, saved-state-only balance calculation for one teleport edge. */
final class NexusTeleportInterferenceCalculator {
    static final int SATURATION_BASELINE_UNITS = 24;
    static final int IDLE_MAXIMUM_TICKS = 40;
    static final int BUSY_MAXIMUM_TICKS = 80;
    static final int EDGE_MAXIMUM_TICKS = 120;
    private static final long SATURATION_BASELINE_FIXED =
            (long) SATURATION_BASELINE_UNITS * NexusTeleportInterferenceGeometry.FALLOFF_SCALE;

    private NexusTeleportInterferenceCalculator() {
    }

    static int edgeTicks(
            NexusTeleportRoute.Edge edge,
            List<InterferingArray> arrays,
            int endpointInterferenceResistance) {
        Calculation calculation = begin(edge, new SavedArrays(arrays), endpointInterferenceResistance);
        while (!calculation.complete()) calculation.advance(Integer.MAX_VALUE);
        return calculation.result();
    }

    /** Creates a cursor in constant work over an already captured, immutable input snapshot. */
    static Calculation begin(NexusTeleportRoute.Edge edge, SavedArraySource arrays, int resistance) {
        return new Calculation(Objects.requireNonNull(edge, "Teleport edge cannot be null"),
                Objects.requireNonNull(arrays, "Saved arrays cannot be null"), resistance, null, -1L);
    }

    /** Creates a calculation backed by raw per-interferer geometry from one global geometry epoch. */
    static Calculation begin(
            NexusTeleportRoute.Edge edge,
            SavedArraySource arrays,
            int resistance,
            NexusTeleportEdgeGeometryCache cache,
            long geometryEpoch) {
        if (geometryEpoch < 0L) throw new IllegalArgumentException("Geometry epoch cannot be negative");
        return new Calculation(Objects.requireNonNull(edge, "Teleport edge cannot be null"),
                Objects.requireNonNull(arrays, "Saved arrays cannot be null"), resistance,
                Objects.requireNonNull(cache, "Edge geometry cache cannot be null"), geometryEpoch);
    }

    /**
     * Snapshot construction copies array metadata, not cells. Capture/copy has its own O(n)
     * cost and must be budgeted separately by the future server scheduler, not per edge/tick.
     * GeometryState and SavedStructure already own immutable cell/position snapshots.
     */
    /** Immutable server-side inputs with constant-work iterator steps and validity checks. */
    interface SavedArraySource extends Iterable<InterferingArray> {
        default boolean isCurrent() { return true; }
        default ArrayCursor cursorFor(NexusTeleportRoute.Edge edge) {
            Objects.requireNonNull(edge, "Teleport edge cannot be null");
            Iterator<InterferingArray> iterator = iterator();
            return new ArrayCursor() {
                @Override public boolean complete() { return !iterator.hasNext(); }
                @Override public InterferingArray advance() {
                    if (complete()) throw new IllegalStateException("Interfering-array cursor is complete");
                    return iterator.next();
                }
            };
        }
    }

    /** One advance consumes exactly one source traversal or array-inspection work unit. */
    interface ArrayCursor {
        boolean complete();
        /** Returns an array to inspect, or null when this unit advanced source traversal only. */
        InterferingArray advance();
    }

    record SavedArrays(List<InterferingArray> arrays) implements SavedArraySource {
        SavedArrays {
            arrays = List.copyOf(Objects.requireNonNull(arrays, "Interfering arrays cannot be null"));
        }

        @Override
        public Iterator<InterferingArray> iterator() { return arrays.iterator(); }
    }

    /** Single-owner cursor. No world access, cell-list expansion or partial final results. */
    static final class Calculation {
        private final NexusTeleportRoute.Edge edge;
        private final SavedArraySource snapshot;
        private final ArrayCursor arrays;
        private final int resistance;
        private final NexusTeleportEdgeGeometryCache cache;
        private final long geometryEpoch;
        private final List<PendingContribution> pendingContributions;
        private boolean invalidated;
        private boolean cachePublished;
        private int cellIndex;
        private InterferingArray current;
        private long contribution;
        private long total;
        private boolean saturated;

        private Calculation(
                NexusTeleportRoute.Edge edge,
                SavedArraySource snapshot,
                int resistance,
                NexusTeleportEdgeGeometryCache cache,
                long geometryEpoch) {
            this.edge = edge;
            this.snapshot = snapshot;
            this.arrays = snapshot.cursorFor(edge);
            this.resistance = resistance;
            this.cache = cache;
            this.geometryEpoch = geometryEpoch;
            this.pendingContributions = cache == null ? List.of() : new ArrayList<>();
            this.saturated = -(long) resistance >= EDGE_MAXIMUM_TICKS;
        }

        /** One work unit advances source traversal, inspects one array, or evaluates one packed cell. */
        int advance(int workBudget) {
            if (workBudget <= 0) throw new IllegalArgumentException("Interference budget must be positive");
            requireCurrent();
            int used = 0;
            while (used < workBudget && !saturated && (current != null || !arrays.complete())) {
                requireCurrent();
                if (current == null) {
                    InterferingArray candidate = arrays.advance();
                    if (candidate != null && candidate.active()
                            && NexusTeleportInterferenceGeometry.mayContribute(edge, candidate.structure())) {
                        OptionalLong cached = cache == null
                                ? OptionalLong.empty()
                                : cache.get(edge, candidate.structure().id(), geometryEpoch);
                        if (cached.isPresent()) {
                            total += penalty(cached.getAsLong(), candidate.busy());
                            saturated = total - (long) resistance >= EDGE_MAXIMUM_TICKS;
                        } else {
                            current = candidate;
                            cellIndex = 0;
                            contribution = 0;
                        }
                    }
                } else {
                    var cells = current.structure().geometry().packedCells();
                    contribution += NexusTeleportInterferenceGeometry.weightedCellContribution(
                            edge, current.structure(), cells.get(cellIndex++));
                    if (cellIndex == cells.size()) {
                        if (cache != null) {
                            pendingContributions.add(new PendingContribution(
                                    current.structure().id(), contribution));
                        }
                        total += penalty(contribution, current.busy());
                        current = null;
                        saturated = total - (long) resistance >= EDGE_MAXIMUM_TICKS;
                    }
                }
                used++;
            }
            requireCurrent();
            return used;
        }

        boolean complete() {
            return isCurrent() && (saturated || (current == null && arrays.complete()));
        }

        int result() {
            requireCurrent();
            if (!complete()) throw new IllegalStateException("Interference calculation is incomplete");
            publishCacheEntries();
            if (saturated) return EDGE_MAXIMUM_TICKS;
            return (int) Math.max(0L, Math.min(EDGE_MAXIMUM_TICKS, total - resistance));
        }

        private void publishCacheEntries() {
            if (cache == null || cachePublished) return;
            for (PendingContribution pending : pendingContributions) {
                cache.put(edge, pending.interfererId(), geometryEpoch, pending.contribution());
            }
            cachePublished = true;
        }

        private boolean isCurrent() {
            if (!invalidated && !snapshot.isCurrent()) invalidated = true;
            return !invalidated;
        }

        private void requireCurrent() {
            if (!isCurrent()) throw new IllegalStateException("Interference inputs changed; refresh the quote");
        }

        private record PendingContribution(java.util.UUID interfererId, long contribution) { }
    }

    static int arrayPenaltyTicks(NexusTeleportRoute.Edge edge, InterferingArray array) {
        Objects.requireNonNull(edge, "Teleport edge cannot be null");
        Objects.requireNonNull(array, "Interfering array cannot be null");
        if (!array.active()) {
            return 0;
        }
        return penalty(weightedContribution(edge, array), array.busy());
    }

    private static int penalty(long contribution, boolean busy) {
        if (contribution == 0L) {
            return 0;
        }
        int maximum = busy ? BUSY_MAXIMUM_TICKS : IDLE_MAXIMUM_TICKS;
        return (int) (maximum * contribution / (SATURATION_BASELINE_FIXED + contribution));
    }

    static long weightedContribution(NexusTeleportRoute.Edge edge, InterferingArray array) {
        Objects.requireNonNull(edge, "Teleport edge cannot be null");
        Objects.requireNonNull(array, "Interfering array cannot be null");
        long contribution = 0L;
        for (NexusTeleportInterferenceGeometry.CellFalloff cell
                : NexusTeleportInterferenceGeometry.cellFalloffs(edge, array.structure())) {
            contribution += (long) cell.weight() * cell.falloff();
        }
        return contribution;
    }

    record InterferingArray(
            NexusTeleportInterferenceGeometry.SavedStructure structure,
            boolean active,
            boolean busy) {
        InterferingArray {
            Objects.requireNonNull(structure, "Interfering structure cannot be null");
        }
    }
}
