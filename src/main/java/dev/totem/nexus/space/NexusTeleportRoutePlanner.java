package dev.totem.nexus.space;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Deterministic, resumable enumeration over saved relay projections. */
final class NexusTeleportRoutePlanner {
    static final int MAX_RELAY_CANDIDATES = 128;
    static final int MAX_EVALUATED_ROUTES = 1
            + MAX_RELAY_CANDIDATES
            + MAX_RELAY_CANDIDATES * (MAX_RELAY_CANDIDATES - 1)
            + MAX_RELAY_CANDIDATES * (MAX_RELAY_CANDIDATES - 1) * (MAX_RELAY_CANDIDATES - 2);
    private static final Comparator<NexusTeleportRoute.Node> NODE_ORDER =
            Comparator.comparing(NexusTeleportRoute.Node::id);

    private NexusTeleportRoutePlanner() {
    }

    static Optional<Plan> plan(
            NexusTeleportRoute.Node source,
            NexusTeleportRoute.Node target,
            List<NexusTeleportRoute.Node> relayCandidates,
            RouteEvaluator evaluator) {
        Search search = begin(source, target, relayCandidates, evaluator);
        search.advance(MAX_EVALUATED_ROUTES);
        return search.result();
    }

    /**
     * Creates a search without evaluating routes. A server scheduler must advance it with a
     * per-tick budget; the synchronous convenience method above is not a tick-time bound.
     * Candidate collection and each evaluator invocation need their own bounded work policy.
     */
    static Search begin(
            NexusTeleportRoute.Node source,
            NexusTeleportRoute.Node target,
            List<NexusTeleportRoute.Node> relayCandidates,
            RouteEvaluator evaluator) {
        Objects.requireNonNull(source, "Route source cannot be null");
        Objects.requireNonNull(target, "Route target cannot be null");
        Objects.requireNonNull(relayCandidates, "Relay candidates cannot be null");
        Objects.requireNonNull(evaluator, "Route evaluator cannot be null");

        return new Search(source, target, boundedRelays(source, target, relayCandidates), evaluator);
    }

    /** One owner/thread advances a search against a stable saved-state evaluator. */
    static final class Search {
        private final NexusTeleportRoute.Node source;
        private final NexusTeleportRoute.Node target;
        private final List<NexusTeleportRoute.Node> relays;
        private final RouteEvaluator evaluator;
        private final Best best = new Best();
        private final int[] indices = new int[NexusTeleportRoute.MAX_RELAYS];
        private int depth;
        private boolean complete;
        private boolean failed;

        private Search(NexusTeleportRoute.Node source, NexusTeleportRoute.Node target,
                List<NexusTeleportRoute.Node> relays, RouteEvaluator evaluator) {
            this.source = source;
            this.target = target;
            this.relays = relays;
            this.evaluator = evaluator;
        }

        /** Evaluates at most routeBudget routes, returning the actual work consumed. */
        int advance(int routeBudget) {
            if (routeBudget <= 0) throw new IllegalArgumentException("Route budget must be positive");
            if (failed) throw new IllegalStateException("Failed route search cannot resume");
            int used = 0;
            while (!complete && used < routeBudget) {
                List<NexusTeleportRoute.Node> nodes = new ArrayList<>(depth + 2);
                nodes.add(source);
                for (int index = 0; index < depth; index++) nodes.add(relays.get(indices[index]));
                nodes.add(target);
                try {
                    evaluate(NexusTeleportRoute.fromNodes(nodes), evaluator, best);
                } catch (RuntimeException | Error failure) {
                    failed = true;
                    throw failure;
                }
                used++;
                advanceCursor();
            }
            return used;
        }

        boolean complete() {
            return complete;
        }

        /** Never exposes an incomplete best-so-far route as the final shortest route. */
        Optional<Plan> result() {
            if (!complete || failed) throw new IllegalStateException("Route search has no final result");
            return best.selection == null ? Optional.empty() : Optional.of(new Plan(
                    best.selection.route(), best.selection.score(), relays.size(), best.evaluatedRoutes));
        }

        private void advanceCursor() {
            if (depth < indices.length) {
                int child = nextUnused(0, depth);
                if (child < relays.size()) {
                    indices[depth++] = child;
                    return;
                }
            }
            while (depth > 0) {
                int position = depth - 1;
                int sibling = nextUnused(indices[position] + 1, position);
                if (sibling < relays.size()) {
                    indices[position] = sibling;
                    return;
                }
                depth--;
            }
            complete = true;
        }

        private int nextUnused(int start, int prefixLength) {
            for (int candidate = start; candidate < relays.size(); candidate++) {
                boolean used = false;
                for (int prefix = 0; prefix < prefixLength; prefix++) {
                    if (indices[prefix] == candidate) {
                        used = true;
                        break;
                    }
                }
                if (!used) return candidate;
            }
            return relays.size();
        }
    }

    private static List<NexusTeleportRoute.Node> boundedRelays(
            NexusTeleportRoute.Node source,
            NexusTeleportRoute.Node target,
            List<NexusTeleportRoute.Node> relayCandidates) {
        List<NexusTeleportRoute.Node> sorted = new ArrayList<>(relayCandidates.size());
        for (NexusTeleportRoute.Node relay : relayCandidates) {
            sorted.add(Objects.requireNonNull(relay, "Relay candidate cannot be null"));
        }
        sorted.sort(NODE_ORDER);

        Map<UUID, NexusTeleportRoute.Node> unique = new LinkedHashMap<>();
        for (NexusTeleportRoute.Node relay : sorted) {
            if (relay.type() != SpaceUnitType.LODESTONE
                    || relay.id().equals(source.id())
                    || relay.id().equals(target.id())) {
                continue;
            }
            NexusTeleportRoute.Node existing = unique.putIfAbsent(relay.id(), relay);
            if (existing != null && !existing.equals(relay)) {
                throw new IllegalArgumentException("Duplicate relay ID has conflicting saved projection");
            }
            if (unique.size() == MAX_RELAY_CANDIDATES) {
                break;
            }
        }
        return List.copyOf(unique.values());
    }

    private static void evaluate(NexusTeleportRoute route, RouteEvaluator evaluator, Best best) {
        best.evaluatedRoutes++;
        Optional<RouteScore> evaluated = Objects.requireNonNull(
                evaluator.evaluate(route), "Route evaluator result cannot be null");
        if (evaluated.isEmpty()) {
            return;
        }
        Selection candidate = new Selection(route, evaluated.get());
        if (best.selection == null || compare(candidate, best.selection) < 0) {
            best.selection = candidate;
        }
    }

    private static int compare(Selection left, Selection right) {
        int comparison = Integer.compare(left.score().durationTicks(), right.score().durationTicks());
        if (comparison != 0) {
            return comparison;
        }
        comparison = Boolean.compare(left.route().relayCount() != 0, right.route().relayCount() != 0);
        if (comparison != 0) {
            return comparison;
        }
        comparison = Integer.compare(left.route().relayCount(), right.route().relayCount());
        if (comparison != 0) {
            return comparison;
        }
        comparison = Integer.compare(left.score().amethystShards(), right.score().amethystShards());
        if (comparison != 0) {
            return comparison;
        }
        comparison = Integer.compare(left.score().foodCost(), right.score().foodCost());
        if (comparison != 0) {
            return comparison;
        }
        comparison = Integer.compare(left.score().aggregateRisk(), right.score().aggregateRisk());
        if (comparison != 0) {
            return comparison;
        }
        int nodeCount = Math.min(left.route().nodes().size(), right.route().nodes().size());
        for (int index = 0; index < nodeCount; index++) {
            comparison = left.route().nodes().get(index).id().compareTo(right.route().nodes().get(index).id());
            if (comparison != 0) {
                return comparison;
            }
        }
        return Integer.compare(left.route().nodes().size(), right.route().nodes().size());
    }

    @FunctionalInterface
    interface RouteEvaluator {
        Optional<RouteScore> evaluate(NexusTeleportRoute route);
    }

    record RouteScore(int durationTicks, int amethystShards, int foodCost, int aggregateRisk) {
        RouteScore {
            if (durationTicks < 0 || amethystShards < 0 || foodCost < 0 || aggregateRisk < 0) {
                throw new IllegalArgumentException("Legal route scores cannot contain negative values");
            }
        }
    }

    record Plan(
            NexusTeleportRoute route,
            RouteScore score,
            int relayCandidateCount,
            int evaluatedRouteCount) {
        Plan {
            Objects.requireNonNull(route, "Planned route cannot be null");
            Objects.requireNonNull(score, "Planned route score cannot be null");
        }
    }

    private record Selection(NexusTeleportRoute route, RouteScore score) {
    }

    private static final class Best {
        private Selection selection;
        private int evaluatedRoutes;
    }
}
