package dev.totem.nexus.space;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Iterator;
import java.util.Map;
import java.util.NavigableMap;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/** Builds saved-state-only route inputs without exposing unauthorized array metadata. */
final class NexusTeleportRouteProjectionService {
    private static final Comparator<NexusTeleportRoute.Node> NODE_ORDER =
            Comparator.comparing(NexusTeleportRoute.Node::id);

    private NexusTeleportRouteProjectionService() {
    }

    /**
     * Inputs must be saved-state-only, bounded callbacks. inputsCurrent must cover captured
     * friendship/authorization and busy/cooldown epochs; registry validity is checked separately.
     * The scheduler must provide these epochs before using this path for live quotes.
     */
    static ProjectionBuilder beginProjection(NexusSpaceUnitRecordSnapshot snapshot, UUID playerId,
            UUID sourceId, UUID targetId, BiPredicate<UUID, UUID> areFriends,
            Predicate<UUID> isBusy, BooleanSupplier inputsCurrent) {
        Objects.requireNonNull(areFriends, "Friendship resolver cannot be null");
        return new ProjectionBuilder(snapshot, playerId, sourceId, targetId,
                unit -> unit.canView(playerId, areFriends.test(playerId, unit.owner())),
                isBusy, inputsCurrent, null, -1L);
    }

    static ProjectionBuilder beginProjection(NexusSpaceUnitRecordSnapshot snapshot, UUID playerId,
            UUID sourceId, UUID targetId, BiPredicate<UUID, UUID> areFriends,
            Predicate<UUID> isBusy, BooleanSupplier inputsCurrent,
            NexusTeleportEdgeGeometryCache cache, long geometryEpoch) {
        Objects.requireNonNull(areFriends, "Friendship resolver cannot be null");
        return beginProjection(snapshot, playerId, sourceId, targetId,
                unit -> unit.canView(playerId, areFriends.test(playerId, unit.owner())),
                isBusy, inputsCurrent, cache, geometryEpoch);
    }

    static ProjectionBuilder beginProjection(NexusSpaceUnitRecordSnapshot snapshot, UUID playerId,
            UUID sourceId, UUID targetId, Predicate<NexusSpaceUnitRecord> relayAllowed,
            Predicate<UUID> isBusy, BooleanSupplier inputsCurrent) {
        return new ProjectionBuilder(snapshot, playerId, sourceId, targetId,
                relayAllowed, isBusy, inputsCurrent, null, -1L);
    }

    static ProjectionBuilder beginProjection(NexusSpaceUnitRecordSnapshot snapshot, UUID playerId,
            UUID sourceId, UUID targetId, Predicate<NexusSpaceUnitRecord> relayAllowed,
            Predicate<UUID> isBusy, BooleanSupplier inputsCurrent,
            NexusTeleportEdgeGeometryCache cache, long geometryEpoch) {
        Objects.requireNonNull(cache, "Edge geometry cache cannot be null");
        if (geometryEpoch < 0L) throw new IllegalArgumentException("Geometry epoch cannot be negative");
        return new ProjectionBuilder(snapshot, playerId, sourceId, targetId,
                relayAllowed, isBusy, inputsCurrent, cache, geometryEpoch);
    }

    static final class ProjectionBuilder {
        private final Iterator<NexusSpaceUnitRecord> records;
        private final UUID playerId;
        private final UUID sourceId;
        private final UUID targetId;
        private final Predicate<NexusSpaceUnitRecord> relayAllowed;
        private final Predicate<UUID> isBusy;
        private final Validity validity;
        private final NexusTeleportEdgeGeometryCache cache;
        private final long geometryEpoch;
        private final TreeSet<NexusTeleportRoute.Node> relays = new TreeSet<>(NODE_ORDER);
        private final InterfererSpatialIndex spatialIndex = new InterfererSpatialIndex();
        private InterfererPage head;
        private InterfererPage tail;
        private long recordCount;
        private int interfererCount;
        private long interfererCellCount;
        private Projection result;

        private ProjectionBuilder(NexusSpaceUnitRecordSnapshot snapshot, UUID playerId,
                UUID sourceId, UUID targetId, Predicate<NexusSpaceUnitRecord> relayAllowed,
                Predicate<UUID> isBusy, BooleanSupplier inputsCurrent,
                NexusTeleportEdgeGeometryCache cache, long geometryEpoch) {
            this.records = Objects.requireNonNull(snapshot).iterator();
            this.playerId = Objects.requireNonNull(playerId);
            this.sourceId = Objects.requireNonNull(sourceId);
            this.targetId = Objects.requireNonNull(targetId);
            this.relayAllowed = Objects.requireNonNull(relayAllowed);
            this.isBusy = Objects.requireNonNull(isBusy);
            this.validity = new Validity(snapshot, Objects.requireNonNull(inputsCurrent));
            this.cache = cache;
            this.geometryEpoch = geometryEpoch;
        }

        /** Every saved record, including rejected records, consumes one unit. */
        int advance(int recordBudget) {
            if (recordBudget <= 0) throw new IllegalArgumentException("Projection budget must be positive");
            validity.requireCurrent();
            if (result != null) return 0;
            int used = 0;
            try {
                while (used < recordBudget && records.hasNext()) {
                    validity.requireCurrent();
                    NexusSpaceUnitRecord unit = records.next();
                    recordCount++;
                    used++;
                    if (!isActiveArray(unit)) continue;
                    append(new NexusTeleportInterferenceCalculator.InterferingArray(
                            new NexusTeleportInterferenceGeometry.SavedStructure(
                                    unit.id(), unit.dimension(), unit.pos(), unit.structure().geometry()),
                            true, isBusy.test(unit.id())));
                    // Exclude endpoints before applying the candidate cap, as the planner does.
                    if (!unit.id().equals(sourceId) && !unit.id().equals(targetId)
                            && relayAllowed.test(unit)) {
                        relays.add(toNode(unit));
                        if (relays.size() > NexusTeleportRoutePlanner.MAX_RELAY_CANDIDATES) relays.pollLast();
                    }
                }
                validity.requireCurrent();
                if (!records.hasNext()) {
                    result = new Projection(sourceId, targetId, new RelayProjection(List.copyOf(relays)),
                            new ProjectedArrays(head, interfererCount, interfererCellCount,
                                    validity, spatialIndex), recordCount, validity, cache, geometryEpoch);
                }
                return used;
            } catch (RuntimeException | Error failure) {
                validity.invalidated = true;
                throw failure;
            }
        }

        boolean complete() { return result != null && validity.isCurrent(); }

        Projection result() {
            validity.requireCurrent();
            if (result == null) throw new IllegalStateException("Projection is incomplete");
            return result;
        }

        private void append(NexusTeleportInterferenceCalculator.InterferingArray array) {
            if (interfererCount % InterfererPage.SIZE == 0) {
                InterfererPage next = new InterfererPage();
                if (tail == null) head = next;
                else tail.next = next;
                tail = next;
            }
            tail.arrays[interfererCount++ % InterfererPage.SIZE] = array;
            interfererCellCount += array.structure().geometry().packedCells().size();
            spatialIndex.add(array);
        }
    }

    /** Only authorized relay metadata is exposed; raw interferers remain private server inputs. */
    static final class Projection {
        private final UUID sourceId;
        private final UUID targetId;
        private final RelayProjection relays;
        private final ProjectedArrays arrays;
        private final long recordCount;
        private final Validity validity;
        private final NexusTeleportEdgeGeometryCache cache;
        private final long geometryEpoch;

        private Projection(UUID sourceId, UUID targetId, RelayProjection relays,
                ProjectedArrays arrays, long recordCount, Validity validity,
                NexusTeleportEdgeGeometryCache cache, long geometryEpoch) {
            this.sourceId = sourceId;
            this.targetId = targetId;
            this.relays = relays;
            this.arrays = arrays;
            this.recordCount = recordCount;
            this.validity = validity;
            this.cache = cache;
            this.geometryEpoch = geometryEpoch;
        }

        boolean isCurrent() { return validity.isCurrent(); }

        RelayProjection relays() {
            validity.requireCurrent();
            return relays;
        }

        NexusTeleportInterferenceCalculator.Calculation beginInterference(
                NexusTeleportRoute.Edge edge, int resistance) {
            validity.requireCurrent();
            return cache == null
                    ? NexusTeleportInterferenceCalculator.begin(edge, arrays, resistance)
                    : NexusTeleportInterferenceCalculator.begin(
                            edge, arrays, resistance, cache, geometryEpoch);
        }

        List<NexusTeleportRoute.Node> planningRelays(
                NexusTeleportRoute.Node source,
                NexusTeleportRoute.Node target,
                int maximum) {
            validity.requireCurrent();
            if (maximum <= 0) throw new IllegalArgumentException("Planning relay limit must be positive");
            NexusTeleportRoute.Edge direct = new NexusTeleportRoute.Edge(source, target);
            requireAuthorizedPlanningEdge(direct);
            return relays.candidates().stream()
                    .sorted(Comparator
                            .comparingDouble((NexusTeleportRoute.Node relay) ->
                                    relay.dimension().equals(source.dimension())
                                            && relay.dimension().equals(target.dimension())
                                            ? distanceSquaredToSegment(source.pos(), target.pos(), relay.pos())
                                            : Double.POSITIVE_INFINITY)
                            .thenComparing(NexusTeleportRoute.Node::id))
                    .limit(maximum)
                    .toList();
        }

        /** Rejects forged endpoints, repeated nodes and relays outside the authorized projection. */
        void requireAuthorizedRoute(NexusTeleportRoute route) {
            validity.requireCurrent();
            Objects.requireNonNull(route, "Teleport route cannot be null");
            if (!route.nodes().getFirst().id().equals(sourceId)
                    || !route.nodes().getLast().id().equals(targetId)) {
                throw new IllegalArgumentException("Route endpoints do not match the projected request");
            }
            TreeSet<UUID> seen = new TreeSet<>();
            for (int index = 0; index < route.nodes().size(); index++) {
                NexusTeleportRoute.Node node = route.nodes().get(index);
                if (!seen.add(node.id())) {
                    throw new IllegalArgumentException("Teleport route cannot repeat a node");
                }
                if (index == 0 || index == route.nodes().size() - 1) continue;
                boolean authorized = relays.candidates().stream().anyMatch(node::equals);
                if (!authorized) {
                    throw new IllegalArgumentException("Teleport route contains an unauthorized relay");
                }
            }
        }

        void requireAuthorizedPlanningEdge(NexusTeleportRoute.Edge edge) {
            validity.requireCurrent();
            Objects.requireNonNull(edge, "Teleport edge cannot be null");
            if (edge.source().id().equals(edge.target().id())
                    || !isAuthorizedSource(edge.source())
                    || !isAuthorizedTarget(edge.target())) {
                throw new IllegalArgumentException("Planning edge is outside the authorized route graph");
            }
        }

        private boolean isAuthorizedSource(NexusTeleportRoute.Node node) {
            return node.id().equals(sourceId) || relays.candidates().stream().anyMatch(node::equals);
        }

        private boolean isAuthorizedTarget(NexusTeleportRoute.Node node) {
            return node.id().equals(targetId) || relays.candidates().stream().anyMatch(node::equals);
        }

        void requireCurrent() { validity.requireCurrent(); }

        long preplanningWorkUpperBound() {
            validity.requireCurrent();
            return Math.multiplyExact(recordCount, 2L); // capture plus projection
        }

        long sameDimensionInterferenceWorkUpperBound() {
            validity.requireCurrent();
            return arrays.workUpperBound();
        }
    }

    private static final class Validity {
        private final NexusSpaceUnitRecordSnapshot snapshot;
        private final BooleanSupplier inputsCurrent;
        private boolean invalidated;

        private Validity(NexusSpaceUnitRecordSnapshot snapshot, BooleanSupplier inputsCurrent) {
            this.snapshot = snapshot;
            this.inputsCurrent = inputsCurrent;
        }

        private boolean isCurrent() {
            if (!invalidated) {
                try {
                    invalidated = !snapshot.isCurrent() || !inputsCurrent.getAsBoolean();
                } catch (RuntimeException | Error failure) {
                    invalidated = true;
                    throw failure;
                }
            }
            return !invalidated;
        }

        private void requireCurrent() {
            if (!isCurrent()) throw new IllegalStateException("Projection inputs changed; refresh the quote");
        }
    }

    private static final class ProjectedArrays implements NexusTeleportInterferenceCalculator.SavedArraySource {
        private final InterfererPage head;
        private final int size;
        private final long cellCount;
        private final Validity validity;
        private final InterfererSpatialIndex spatialIndex;

        private ProjectedArrays(InterfererPage head, int size, long cellCount, Validity validity,
                InterfererSpatialIndex spatialIndex) {
            this.head = head;
            this.size = size;
            this.cellCount = cellCount;
            this.validity = validity;
            this.spatialIndex = spatialIndex;
        }

        @Override
        public boolean isCurrent() { return validity.isCurrent(); }

        private long workUpperBound() {
            // Per edge: at most one X transition, one Z transition and one inspection per array,
            // followed by every saved compact cell.
            return Math.addExact(Math.multiplyExact((long) size, 3L), cellCount);
        }

        @Override
        public NexusTeleportInterferenceCalculator.ArrayCursor cursorFor(
                NexusTeleportRoute.Edge edge) {
            validity.requireCurrent();
            return spatialIndex.query(edge);
        }

        @Override
        public Iterator<NexusTeleportInterferenceCalculator.InterferingArray> iterator() {
            return new Iterator<>() {
                private InterfererPage page = head;
                private int offset;
                private int remaining = size;
                @Override public boolean hasNext() { return remaining > 0; }
                @Override public NexusTeleportInterferenceCalculator.InterferingArray next() {
                    if (!hasNext()) throw new NoSuchElementException();
                    if (offset == InterfererPage.SIZE) { page = page.next; offset = 0; }
                    remaining--;
                    return page.arrays[offset++];
                }
            };
        }
    }

    /** Immutable after projection publication; buckets are dimension scoped and saved-state only. */
    private static final class InterfererSpatialIndex {
        private static final int BUCKET_SIZE = 256;
        private static final int QUERY_PADDING = NexusTeleportInterferenceGeometry.CORRIDOR_RADIUS
                + SpaceStructureSnapshot.GeometryState.RADIUS;
        private final Map<net.minecraft.resources.ResourceKey<Level>,
                NavigableMap<Integer, NavigableMap<Integer,
                        List<NexusTeleportInterferenceCalculator.InterferingArray>>>> dimensions =
                new HashMap<>();

        private void add(NexusTeleportInterferenceCalculator.InterferingArray array) {
            BlockPos position = array.structure().pos();
            dimensions.computeIfAbsent(array.structure().dimension(), ignored -> new TreeMap<>())
                    .computeIfAbsent(Math.floorDiv(position.getX(), BUCKET_SIZE), ignored -> new TreeMap<>())
                    .computeIfAbsent(Math.floorDiv(position.getZ(), BUCKET_SIZE), ignored -> new ArrayList<>())
                    .add(array);
        }

        private NexusTeleportInterferenceCalculator.ArrayCursor query(
                NexusTeleportRoute.Edge edge) {
            if (!edge.source().dimension().equals(edge.target().dimension())) return emptyCursor();
            NavigableMap<Integer, NavigableMap<Integer,
                    List<NexusTeleportInterferenceCalculator.InterferingArray>>> xBuckets =
                    dimensions.get(edge.source().dimension());
            if (xBuckets == null) return emptyCursor();
            int minimumX = bucket(Math.min(edge.source().pos().getX(), edge.target().pos().getX())
                    - (long) QUERY_PADDING);
            int maximumX = bucket(Math.max(edge.source().pos().getX(), edge.target().pos().getX())
                    + (long) QUERY_PADDING);
            int minimumZ = bucket(Math.min(edge.source().pos().getZ(), edge.target().pos().getZ())
                    - (long) QUERY_PADDING);
            int maximumZ = bucket(Math.max(edge.source().pos().getZ(), edge.target().pos().getZ())
                    + (long) QUERY_PADDING);
            Iterator<NavigableMap<Integer, List<NexusTeleportInterferenceCalculator.InterferingArray>>> xIterator =
                    xBuckets.subMap(minimumX, true, maximumX, true).values().iterator();
            return new SpatialQueryCursor(xIterator, minimumZ, maximumZ);
        }

        private static NexusTeleportInterferenceCalculator.ArrayCursor emptyCursor() {
            return new NexusTeleportInterferenceCalculator.ArrayCursor() {
                @Override public boolean complete() { return true; }
                @Override public NexusTeleportInterferenceCalculator.InterferingArray advance() {
                    throw new IllegalStateException("Interfering-array cursor is complete");
                }
            };
        }

        private static int bucket(long coordinate) {
            return Math.toIntExact(Math.floorDiv(coordinate, BUCKET_SIZE));
        }

        private static final class SpatialQueryCursor
                implements NexusTeleportInterferenceCalculator.ArrayCursor {
            private final Iterator<NavigableMap<Integer,
                    List<NexusTeleportInterferenceCalculator.InterferingArray>>> xBuckets;
            private final int minimumZ;
            private final int maximumZ;
            private Iterator<List<NexusTeleportInterferenceCalculator.InterferingArray>> zBuckets =
                    List.<List<NexusTeleportInterferenceCalculator.InterferingArray>>of().iterator();
            private Iterator<NexusTeleportInterferenceCalculator.InterferingArray> arrays =
                    List.<NexusTeleportInterferenceCalculator.InterferingArray>of().iterator();

            private SpatialQueryCursor(
                    Iterator<NavigableMap<Integer,
                            List<NexusTeleportInterferenceCalculator.InterferingArray>>> xBuckets,
                    int minimumZ,
                    int maximumZ) {
                this.xBuckets = xBuckets;
                this.minimumZ = minimumZ;
                this.maximumZ = maximumZ;
            }

            @Override
            public boolean complete() {
                return !arrays.hasNext() && !zBuckets.hasNext() && !xBuckets.hasNext();
            }

            @Override
            public NexusTeleportInterferenceCalculator.InterferingArray advance() {
                if (complete()) throw new IllegalStateException("Interfering-array cursor is complete");
                if (arrays.hasNext()) return arrays.next();
                if (zBuckets.hasNext()) {
                    arrays = zBuckets.next().iterator();
                    return null;
                }
                NavigableMap<Integer, List<NexusTeleportInterferenceCalculator.InterferingArray>> next =
                        xBuckets.next();
                zBuckets = next.subMap(minimumZ, true, maximumZ, true).values().iterator();
                return null;
            }
        }
    }

    private static final class InterfererPage {
        private static final int SIZE = 64;
        private final NexusTeleportInterferenceCalculator.InterferingArray[] arrays =
                new NexusTeleportInterferenceCalculator.InterferingArray[SIZE];
        private InterfererPage next;
    }

    private static double distanceSquaredToSegment(BlockPos source, BlockPos target, BlockPos point) {
        double segmentX = target.getX() - (double) source.getX();
        double segmentY = target.getY() - (double) source.getY();
        double segmentZ = target.getZ() - (double) source.getZ();
        double pointX = point.getX() - (double) source.getX();
        double pointY = point.getY() - (double) source.getY();
        double pointZ = point.getZ() - (double) source.getZ();
        double lengthSquared = segmentX * segmentX + segmentY * segmentY + segmentZ * segmentZ;
        double projection = lengthSquared == 0.0D ? 0.0D
                : (pointX * segmentX + pointY * segmentY + pointZ * segmentZ) / lengthSquared;
        projection = Math.max(0.0D, Math.min(1.0D, projection));
        double offsetX = pointX - segmentX * projection;
        double offsetY = pointY - segmentY * projection;
        double offsetZ = pointZ - segmentZ * projection;
        return offsetX * offsetX + offsetY * offsetY + offsetZ * offsetZ;
    }

    static RelayProjection authorizedRelays(
            NexusSpaceUnitSavedData units,
            UUID playerId,
            BiPredicate<UUID, UUID> areFriends) {
        Objects.requireNonNull(units, "Space Unit registry cannot be null");
        Objects.requireNonNull(playerId, "Route player cannot be null");
        Objects.requireNonNull(areFriends, "Friendship resolver cannot be null");

        List<NexusTeleportRoute.Node> relays = new ArrayList<>();
        units.forEachRecord(unit -> {
            if (!isActiveArray(unit)
                    || !unit.canView(playerId, areFriends.test(playerId, unit.owner()))) {
                return;
            }
            relays.add(toNode(unit));
        });
        relays.sort(NODE_ORDER);
        return new RelayProjection(relays);
    }

    static EdgeInterferenceProjection aggregateInterference(
            NexusSpaceUnitSavedData units,
            NexusTeleportRoute.Edge edge,
            int endpointInterferenceResistance,
            Predicate<UUID> isBusy) {
        Objects.requireNonNull(units, "Space Unit registry cannot be null");
        Objects.requireNonNull(edge, "Teleport edge cannot be null");
        Objects.requireNonNull(isBusy, "Busy-state resolver cannot be null");

        List<NexusTeleportInterferenceCalculator.InterferingArray> interferers = new ArrayList<>();
        units.forEachRecord(unit -> {
            if (!isActiveArray(unit)) {
                return;
            }
            interferers.add(new NexusTeleportInterferenceCalculator.InterferingArray(
                    new NexusTeleportInterferenceGeometry.SavedStructure(
                            unit.id(), unit.dimension(), unit.pos(), unit.structure().geometry()),
                    true,
                    isBusy.test(unit.id())));
        });
        return new EdgeInterferenceProjection(NexusTeleportInterferenceCalculator.edgeTicks(
                edge, interferers, endpointInterferenceResistance));
    }

    private static boolean isActiveArray(NexusSpaceUnitRecord unit) {
        return unit.type() == SpaceUnitType.LODESTONE && unit.status() == SpaceUnitStatus.ACTIVE;
    }

    private static NexusTeleportRoute.Node toNode(NexusSpaceUnitRecord unit) {
        return new NexusTeleportRoute.Node(unit.id(), unit.type(), unit.dimension(), unit.pos());
    }

    /** Contains only arrays the current player may identify and use as relays. */
    record RelayProjection(List<NexusTeleportRoute.Node> candidates) {
        RelayProjection {
            candidates = List.copyOf(Objects.requireNonNull(candidates, "Relay candidates cannot be null"));
        }
    }

    /** Deliberately contains no source-array identity, name, position or individual contribution. */
    record EdgeInterferenceProjection(int aggregateTicks) {
        EdgeInterferenceProjection {
            if (aggregateTicks < 0) {
                throw new IllegalArgumentException("Aggregate interference cannot be negative");
            }
        }
    }
}
