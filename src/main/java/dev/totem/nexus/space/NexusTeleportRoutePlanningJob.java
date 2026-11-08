package dev.totem.nexus.space;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Two-phase bounded planning: prepare each unique directed edge once, then enumerate routes. */
final class NexusTeleportRoutePlanningJob {
    static final int MAX_PLANNING_RELAY_CANDIDATES = 16;
    static final long FAIR_INTERFACE_WORK_BUDGET =
            (long) (NexusTeleportRouteJobManager.GLOBAL_WORK_BUDGET
                    / NexusTeleportRouteJobManager.MAX_ACTIVE_JOBS) * 20L * 60L * 10L;

    private NexusTeleportRoutePlanningJob() {
    }

    static Job begin(NexusTeleportRouteProjectionService.Projection projection,
            NexusTeleportRoute.Node source, NexusTeleportRoute.Node target,
            NexusTeleportRouteEdgePreparation.RouteContext context,
            NexusTeleportRouteEdgePreparation.EdgeQuoteResolver resolver) {
        return begin(projection, source, target, context, resolver, FAIR_INTERFACE_WORK_BUDGET);
    }

    static Job begin(NexusTeleportRouteProjectionService.Projection projection,
            NexusTeleportRoute.Node source, NexusTeleportRoute.Node target,
            NexusTeleportRouteEdgePreparation.RouteContext context,
            NexusTeleportRouteEdgePreparation.EdgeQuoteResolver resolver,
            long totalWorkBudget) {
        if (totalWorkBudget <= 0L) {
            throw new IllegalArgumentException("Total route-planning work budget must be positive");
        }
        Objects.requireNonNull(projection, "Route projection cannot be null")
                .requireAuthorizedRoute(NexusTeleportRoute.direct(source, target));
        List<NexusTeleportRoute.Node> candidates = projection.planningRelays(
                source, target, MAX_PLANNING_RELAY_CANDIDATES);
        Admission admission = admitRelays(
                projection, source, target, candidates, totalWorkBudget);
        return new Job(projection, source, target, admission.relays(), admission.admitted(),
                Objects.requireNonNull(context, "Route context cannot be null"),
                Objects.requireNonNull(resolver, "Edge resolver cannot be null"));
    }

    private static Admission admitRelays(NexusTeleportRouteProjectionService.Projection projection,
            NexusTeleportRoute.Node source, NexusTeleportRoute.Node target,
            List<NexusTeleportRoute.Node> candidates,
            long totalWorkBudget) {
        long planningBudget = totalWorkBudget - projection.preplanningWorkUpperBound();
        if (planningBudget <= 0L) return new Admission(List.of(), false);
        for (int count = candidates.size(); count >= 0; count--) {
            List<NexusTeleportRoute.Node> relays = candidates.subList(0, count);
            if (estimatedPlanningWork(projection, source, target, relays, planningBudget)
                    <= planningBudget) {
                return new Admission(List.copyOf(relays), true);
            }
        }
        return new Admission(List.of(), false);
    }

    private static long estimatedPlanningWork(NexusTeleportRouteProjectionService.Projection projection,
            NexusTeleportRoute.Node source, NexusTeleportRoute.Node target,
            List<NexusTeleportRoute.Node> relays, long limit) {
        List<NexusTeleportRoute.Node> nodes = new ArrayList<>(relays.size() + 2);
        nodes.add(source);
        nodes.addAll(relays);
        nodes.add(target);
        long work = routeCount(relays.size());
        long interference = projection.sameDimensionInterferenceWorkUpperBound();
        int last = nodes.size() - 1;
        for (int from = 0; from < last; from++) {
            for (int to = 1; to <= last; to++) {
                if (from == to) continue;
                work = addBounded(work, 2L, limit); // resolver and edge finalizer
                if (nodes.get(from).dimension().equals(nodes.get(to).dimension())) {
                    work = addBounded(work, interference, limit);
                }
                if (work > limit) return work;
            }
        }
        return work;
    }

    private static long routeCount(int relayCount) {
        long count = 1L + relayCount;
        if (relayCount >= 2) count += (long) relayCount * (relayCount - 1);
        if (relayCount >= 3) count += (long) relayCount * (relayCount - 1) * (relayCount - 2);
        return count;
    }

    private static long addBounded(long current, long addition, long limit) {
        return addition > limit - current ? limit + 1L : current + addition;
    }

    private record Admission(List<NexusTeleportRoute.Node> relays, boolean admitted) { }

    static final class Job {
        private final NexusTeleportRouteProjectionService.Projection projection;
        private final NexusTeleportRoute.Node source;
        private final NexusTeleportRoute.Node target;
        private final List<NexusTeleportRoute.Node> relays;
        private final List<NexusTeleportRoute.Node> graphNodes;
        private final NexusTeleportRouteEdgePreparation.RouteContext context;
        private final NexusTeleportRouteEdgePreparation.EdgeQuoteResolver resolver;
        private final Map<NexusTeleportRoute.Edge, Optional<NexusTeleportRouteEdgePreparation.PreparedEdge>>
                preparedEdges = new LinkedHashMap<>();
        private int fromIndex;
        private int toIndex = 1;
        private NexusTeleportRoute.Edge currentEdge;
        private NexusTeleportRouteEdgePreparation.EdgePreparation currentPreparation;
        private NexusTeleportRoutePlanner.Search search;
        private Optional<PlannedRoute> result;
        private boolean failed;

        private Job(NexusTeleportRouteProjectionService.Projection projection,
                NexusTeleportRoute.Node source, NexusTeleportRoute.Node target,
                List<NexusTeleportRoute.Node> relays, boolean admitted,
                NexusTeleportRouteEdgePreparation.RouteContext context,
                NexusTeleportRouteEdgePreparation.EdgeQuoteResolver resolver) {
            this.projection = projection;
            this.source = source;
            this.target = target;
            this.relays = List.copyOf(relays);
            this.context = context;
            this.resolver = resolver;
            List<NexusTeleportRoute.Node> nodes = new ArrayList<>(relays.size() + 2);
            nodes.add(source);
            nodes.addAll(relays);
            nodes.add(target);
            this.graphNodes = List.copyOf(nodes);
            if (!admitted) result = Optional.empty();
        }

        /** Each unit is one resolver/finalizer/interference step or one complete route comparison. */
        int advance(int workBudget) {
            if (workBudget <= 0) throw new IllegalArgumentException("Planning budget must be positive");
            requireUsable();
            projection.requireCurrent();
            if (result != null) return 0;
            int used = 0;
            try {
                while (used < workBudget && result == null) {
                    projection.requireCurrent();
                    if (search == null) {
                        if (currentPreparation == null && !beginNextEdge()) {
                            search = NexusTeleportRoutePlanner.begin(source, target, relays, this::evaluatePrepared);
                            continue;
                        }
                        used += currentPreparation.advance(workBudget - used);
                        if (currentPreparation.complete()) {
                            preparedEdges.put(currentEdge, currentPreparation.result());
                            currentEdge = null;
                            currentPreparation = null;
                            advanceEdgeCursor();
                        }
                        continue;
                    }

                    used += search.advance(workBudget - used);
                    if (search.complete()) finishSearch();
                }
                projection.requireCurrent();
                return used;
            } catch (RuntimeException | Error failure) {
                failed = true;
                throw failure;
            }
        }

        boolean complete() { return !failed && result != null && projection.isCurrent(); }

        Optional<PlannedRoute> result() {
            requireUsable();
            projection.requireCurrent();
            if (result == null) throw new IllegalStateException("Route planning job is incomplete");
            return result;
        }

        int preparedEdgeCount() { return preparedEdges.size(); }

        private boolean beginNextEdge() {
            if (fromIndex >= graphNodes.size() - 1) return false;
            currentEdge = new NexusTeleportRoute.Edge(graphNodes.get(fromIndex), graphNodes.get(toIndex));
            currentPreparation = NexusTeleportRouteEdgePreparation.beginEdge(projection, currentEdge, resolver);
            return true;
        }

        private void advanceEdgeCursor() {
            int last = graphNodes.size() - 1;
            do {
                toIndex++;
                if (toIndex > last) {
                    fromIndex++;
                    toIndex = 1;
                }
            } while (fromIndex < last && toIndex == fromIndex);
        }

        private Optional<NexusTeleportRoutePlanner.RouteScore> evaluatePrepared(NexusTeleportRoute route) {
            List<NexusTeleportRouteEdgePreparation.PreparedEdge> edges = new ArrayList<>(route.edges().size());
            for (NexusTeleportRoute.Edge edge : route.edges()) {
                Optional<NexusTeleportRouteEdgePreparation.PreparedEdge> prepared = preparedEdges.get(edge);
                if (prepared == null || prepared.isEmpty()) return Optional.empty();
                edges.add(prepared.get());
            }
            return NexusTeleportRouteEdgePreparation.aggregatePrepared(route, context, edges)
                    .map(NexusTeleportRouteEdgePreparation.PreparedRoute::score);
        }

        private void finishSearch() {
            Optional<NexusTeleportRoutePlanner.Plan> plan = search.result();
            if (plan.isEmpty()) {
                result = Optional.empty();
                return;
            }
            NexusTeleportRoute route = plan.get().route();
            List<NexusTeleportRouteEdgePreparation.PreparedEdge> edges = route.edges().stream()
                    .map(edge -> preparedEdges.get(edge).orElseThrow())
                    .toList();
            NexusTeleportRouteEdgePreparation.PreparedRoute prepared =
                    NexusTeleportRouteEdgePreparation.aggregatePrepared(route, context, edges).orElseThrow();
            NexusTeleportRoute direct = NexusTeleportRoute.direct(source, target);
            Optional<NexusTeleportRouteEdgePreparation.PreparedRoute> directPrepared =
                    preparedEdges.getOrDefault(direct.edges().getFirst(), Optional.empty())
                            .flatMap(edge -> NexusTeleportRouteEdgePreparation.aggregatePrepared(
                                    direct, context, List.of(edge)));
            result = Optional.of(new PlannedRoute(
                    plan.get(), prepared, directPrepared, preparedEdges.size()));
        }

        private void requireUsable() {
            if (failed) throw new IllegalStateException("Failed route planning job cannot resume");
        }
    }

    record PlannedRoute(
            NexusTeleportRoutePlanner.Plan plan,
            NexusTeleportRouteEdgePreparation.PreparedRoute preparedRoute,
            Optional<NexusTeleportRouteEdgePreparation.PreparedRoute> directRoute,
            int preparedEdgeCount) {
        PlannedRoute {
            Objects.requireNonNull(plan, "Route plan cannot be null");
            Objects.requireNonNull(preparedRoute, "Prepared route cannot be null");
            directRoute = Objects.requireNonNull(directRoute, "Direct route result cannot be null");
            if (!plan.route().equals(preparedRoute.route()) || !plan.score().equals(preparedRoute.score())
                    || preparedEdgeCount < 1) {
                throw new IllegalArgumentException("Route plan and prepared result do not match");
            }
            if (directRoute.isPresent()) {
                NexusTeleportRoute expected = NexusTeleportRoute.direct(
                        plan.route().nodes().getFirst(), plan.route().nodes().getLast());
                if (!expected.equals(directRoute.orElseThrow().route())) {
                    throw new IllegalArgumentException("Direct route result does not match plan endpoints");
                }
            }
        }
    }
}
