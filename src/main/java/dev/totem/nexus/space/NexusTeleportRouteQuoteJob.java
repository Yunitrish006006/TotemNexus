package dev.totem.nexus.space;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/** Bounded pipeline from registry capture through projection to a final planned route. */
final class NexusTeleportRouteQuoteJob implements NexusTeleportRouteJobManager.ManagedJob {
    private final NexusSpaceUnitRecordSnapshot.Capture capture;
    private final UUID playerId;
    private final NexusTeleportRoute.Node source;
    private final NexusTeleportRoute.Node target;
    private final BiPredicate<UUID, UUID> areFriends;
    private final Predicate<NexusSpaceUnitRecord> relayAllowed;
    private final Predicate<UUID> isBusy;
    private final BooleanSupplier inputsCurrent;
    private final NexusTeleportRouteEdgePreparation.RouteContext context;
    private final NexusTeleportRouteEdgePreparation.EdgeQuoteResolver resolver;
    private final NexusTeleportEdgeGeometryCache cache;
    private final long geometryEpoch;
    private final long totalWorkBudget;
    private long totalWorkUsed;
    private NexusTeleportRouteProjectionService.ProjectionBuilder projection;
    private NexusTeleportRoutePlanningJob.Job planning;
    private Optional<NexusTeleportRoutePlanningJob.PlannedRoute> result;
    private boolean cancelled;
    private boolean failed;

    static NexusTeleportRouteQuoteJob begin(
            NexusSpaceUnitSavedData units,
            UUID playerId,
            NexusTeleportRoute.Node source,
            NexusTeleportRoute.Node target,
            BiPredicate<UUID, UUID> areFriends,
            Predicate<UUID> isBusy,
            BooleanSupplier inputsCurrent,
            NexusTeleportRouteEdgePreparation.RouteContext context,
            NexusTeleportRouteEdgePreparation.EdgeQuoteResolver resolver) {
        Objects.requireNonNull(units, "Space Unit registry cannot be null");
        return new NexusTeleportRouteQuoteJob(
                units.beginRecordSnapshot(), playerId, source, target, areFriends, null,
                isBusy, inputsCurrent, context, resolver,
                units.edgeGeometryCache(), units.geometryEpoch());
    }

    static NexusTeleportRouteQuoteJob begin(
            NexusSpaceUnitSavedData units,
            UUID playerId,
            NexusTeleportRoute.Node source,
            NexusTeleportRoute.Node target,
            BiPredicate<UUID, UUID> areFriends,
            Predicate<UUID> isBusy,
            BooleanSupplier inputsCurrent,
            NexusTeleportRouteEdgePreparation.RouteContext context,
            NexusTeleportRouteEdgePreparation.EdgeQuoteResolver resolver,
            long totalWorkBudget) {
        Objects.requireNonNull(units, "Space Unit registry cannot be null");
        return new NexusTeleportRouteQuoteJob(
                units.beginRecordSnapshot(), playerId, source, target, areFriends, null,
                isBusy, inputsCurrent, context, resolver,
                units.edgeGeometryCache(), units.geometryEpoch(), totalWorkBudget);
    }

    static NexusTeleportRouteQuoteJob beginAuthorized(
            NexusSpaceUnitSavedData units,
            UUID playerId,
            NexusTeleportRoute.Node source,
            NexusTeleportRoute.Node target,
            Predicate<NexusSpaceUnitRecord> relayAllowed,
            Predicate<UUID> isBusy,
            BooleanSupplier inputsCurrent,
            NexusTeleportRouteEdgePreparation.RouteContext context,
            NexusTeleportRouteEdgePreparation.EdgeQuoteResolver resolver) {
        Objects.requireNonNull(units, "Space Unit registry cannot be null");
        return new NexusTeleportRouteQuoteJob(
                units.beginRecordSnapshot(), playerId, source, target, null, relayAllowed,
                isBusy, inputsCurrent, context, resolver,
                units.edgeGeometryCache(), units.geometryEpoch());
    }

    static NexusTeleportRouteQuoteJob beginAuthorized(
            NexusSpaceUnitSavedData units,
            UUID playerId,
            NexusTeleportRoute.Node source,
            NexusTeleportRoute.Node target,
            Predicate<NexusSpaceUnitRecord> relayAllowed,
            Predicate<UUID> isBusy,
            BooleanSupplier inputsCurrent,
            NexusTeleportRouteEdgePreparation.RouteContext context,
            NexusTeleportRouteEdgePreparation.EdgeQuoteResolver resolver,
            long totalWorkBudget) {
        Objects.requireNonNull(units, "Space Unit registry cannot be null");
        return new NexusTeleportRouteQuoteJob(
                units.beginRecordSnapshot(), playerId, source, target, null, relayAllowed,
                isBusy, inputsCurrent, context, resolver,
                units.edgeGeometryCache(), units.geometryEpoch(), totalWorkBudget);
    }

    private NexusTeleportRouteQuoteJob(
            NexusSpaceUnitRecordSnapshot.Capture capture,
            UUID playerId,
            NexusTeleportRoute.Node source,
            NexusTeleportRoute.Node target,
            BiPredicate<UUID, UUID> areFriends,
            Predicate<NexusSpaceUnitRecord> relayAllowed,
            Predicate<UUID> isBusy,
            BooleanSupplier inputsCurrent,
            NexusTeleportRouteEdgePreparation.RouteContext context,
            NexusTeleportRouteEdgePreparation.EdgeQuoteResolver resolver,
            NexusTeleportEdgeGeometryCache cache,
            long geometryEpoch) {
        this(capture, playerId, source, target, areFriends, relayAllowed, isBusy,
                inputsCurrent, context, resolver, cache, geometryEpoch,
                NexusTeleportRoutePlanningJob.FAIR_INTERFACE_WORK_BUDGET);
    }

    private NexusTeleportRouteQuoteJob(
            NexusSpaceUnitRecordSnapshot.Capture capture,
            UUID playerId,
            NexusTeleportRoute.Node source,
            NexusTeleportRoute.Node target,
            BiPredicate<UUID, UUID> areFriends,
            Predicate<NexusSpaceUnitRecord> relayAllowed,
            Predicate<UUID> isBusy,
            BooleanSupplier inputsCurrent,
            NexusTeleportRouteEdgePreparation.RouteContext context,
            NexusTeleportRouteEdgePreparation.EdgeQuoteResolver resolver,
            NexusTeleportEdgeGeometryCache cache,
            long geometryEpoch,
            long totalWorkBudget) {
        this.capture = capture;
        this.playerId = Objects.requireNonNull(playerId, "Route player cannot be null");
        this.source = Objects.requireNonNull(source, "Route source cannot be null");
        this.target = Objects.requireNonNull(target, "Route target cannot be null");
        if ((areFriends == null) == (relayAllowed == null)) {
            throw new IllegalArgumentException("Exactly one route relay authorization policy is required");
        }
        this.areFriends = areFriends;
        this.relayAllowed = relayAllowed;
        this.isBusy = Objects.requireNonNull(isBusy, "Busy-state resolver cannot be null");
        this.inputsCurrent = Objects.requireNonNull(inputsCurrent, "Route validity guard cannot be null");
        this.context = Objects.requireNonNull(context, "Route context cannot be null");
        this.resolver = Objects.requireNonNull(resolver, "Edge resolver cannot be null");
        this.cache = Objects.requireNonNull(cache, "Edge geometry cache cannot be null");
        if (geometryEpoch < 0L) throw new IllegalArgumentException("Geometry epoch cannot be negative");
        this.geometryEpoch = geometryEpoch;
        if (totalWorkBudget <= 0L) throw new IllegalArgumentException("Quote work budget must be positive");
        this.totalWorkBudget = totalWorkBudget;
    }

    @Override
    public int advance(int workBudget) {
        if (workBudget <= 0) throw new IllegalArgumentException("Quote job budget must be positive");
        requireUsable();
        requireCurrent();
        if (result != null) return 0;
        int used = 0;
        try {
            while (used < workBudget && result == null) {
                requireCurrent();
                int available = (int) Math.min(
                        workBudget - used, totalWorkBudget - totalWorkUsed);
                if (available <= 0) {
                    result = Optional.empty();
                    break;
                }
                if (projection == null) {
                    if (!capture.complete()) used += recordWork(capture.advance(available));
                    if (!capture.complete() || used == workBudget) continue;
                    projection = relayAllowed == null
                            ? NexusTeleportRouteProjectionService.beginProjection(
                                    capture.result(), playerId, source.id(), target.id(),
                                    areFriends, isBusy, inputsCurrent, cache, geometryEpoch)
                            : NexusTeleportRouteProjectionService.beginProjection(
                                    capture.result(), playerId, source.id(), target.id(),
                                    relayAllowed, isBusy, inputsCurrent, cache, geometryEpoch);
                    continue;
                }
                if (planning == null) {
                    if (!projection.complete()) used += recordWork(projection.advance(available));
                    if (!projection.complete() || used == workBudget) continue;
                    planning = NexusTeleportRoutePlanningJob.begin(
                            projection.result(), source, target, context, resolver,
                            totalWorkBudget);
                    continue;
                }
                used += recordWork(planning.advance(available));
                if (planning.complete()) result = planning.result();
            }
            requireCurrent();
            return used;
        } catch (RuntimeException | Error failure) {
            failed = true;
            throw failure;
        }
    }

    @Override
    public boolean complete() {
        return !cancelled && !failed && result != null && current();
    }

    @Override
    public Optional<NexusTeleportRoutePlanningJob.PlannedRoute> result() {
        requireUsable();
        requireCurrent();
        if (result == null) throw new IllegalStateException("Route quote job is incomplete");
        return result;
    }

    @Override
    public boolean refreshValidity() { return !cancelled && !failed && current(); }

    @Override
    public void cancel() { cancelled = true; }

    private void requireUsable() {
        if (cancelled) throw new IllegalStateException("Cancelled route quote job cannot resume");
        if (failed) throw new IllegalStateException("Failed route quote job cannot resume");
    }

    private void requireCurrent() {
        if (!current()) {
            failed = true;
            throw new IllegalStateException("Route quote inputs changed; refresh the map");
        }
    }

    private boolean current() {
        try {
            boolean current = inputsCurrent.getAsBoolean();
            if (!current) failed = true;
            return current;
        } catch (RuntimeException | Error failure) {
            failed = true;
            return false;
        }
    }

    private int recordWork(int used) {
        totalWorkUsed = Math.addExact(totalWorkUsed, used);
        return used;
    }
}
