package dev.totem.nexus.space;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Resumable server-side preparation of every edge in one bounded route.
 * The caller-owned resolver must read only stable saved state and perform bounded work.
 */
final class NexusTeleportRouteEdgePreparation {
    private NexusTeleportRouteEdgePreparation() {
    }

    static Preparation begin(NexusTeleportRouteProjectionService.Projection projection,
            NexusTeleportRoute route, RouteContext context, EdgeQuoteResolver resolver) {
        Objects.requireNonNull(projection, "Route projection cannot be null").requireAuthorizedRoute(route);
        return new Preparation(projection, route, Objects.requireNonNull(context, "Route context cannot be null"),
                Objects.requireNonNull(resolver, "Edge resolver cannot be null"));
    }

    static EdgePreparation beginEdge(NexusTeleportRouteProjectionService.Projection projection,
            NexusTeleportRoute.Edge edge, EdgeQuoteResolver resolver) {
        Objects.requireNonNull(projection, "Route projection cannot be null").requireAuthorizedPlanningEdge(edge);
        return new EdgePreparation(projection, edge,
                Objects.requireNonNull(resolver, "Edge resolver cannot be null"));
    }

    static final class Preparation {
        private final NexusTeleportRouteProjectionService.Projection projection;
        private final NexusTeleportRoute route;
        private final RouteContext context;
        private final EdgeQuoteResolver resolver;
        private final List<PreparedEdge> preparedEdges = new ArrayList<>(NexusTeleportRoute.MAX_RELAYS + 1);
        private int edgeIndex;
        private EdgeInput currentInput;
        private NexusTeleportInterferenceCalculator.Calculation currentInterference;
        private Optional<PreparedRoute> result;
        private boolean failed;

        private Preparation(NexusTeleportRouteProjectionService.Projection projection,
                NexusTeleportRoute route, RouteContext context, EdgeQuoteResolver resolver) {
            this.projection = projection;
            this.route = route;
            this.context = context;
            this.resolver = resolver;
        }

        /**
         * Consumes at most {@code workBudget} units. Resolving and finalizing an edge each consume
         * one unit; interference preserves its one-array/one-cell accounting between them.
         */
        int advance(int workBudget) {
            if (workBudget <= 0) throw new IllegalArgumentException("Edge preparation budget must be positive");
            requireUsable();
            projection.requireCurrent();
            if (result != null) return 0;
            int used = 0;
            try {
                while (result == null && used < workBudget) {
                    projection.requireCurrent();
                    if (currentInput == null) {
                        Optional<EdgeInput> resolved = Objects.requireNonNull(
                                resolver.resolve(route.edges().get(edgeIndex)),
                                "Edge resolver result cannot be null");
                        used++;
                        if (resolved.isEmpty() || !resolved.get().quote().canTeleport()) {
                            result = Optional.empty();
                            break;
                        }
                        currentInput = resolved.get();
                        currentInterference = projection.beginInterference(
                                route.edges().get(edgeIndex), currentInput.endpointInterferenceResistance());
                    }

                    int remaining = workBudget - used;
                    if (!currentInterference.complete() && remaining > 0) {
                        used += currentInterference.advance(remaining);
                    }
                    if (!currentInterference.complete()) break;
                    if (used == workBudget) break;
                    finishEdge(currentInterference.result());
                    used++;
                    if (++edgeIndex == route.edges().size()) {
                        result = aggregate();
                    } else {
                        currentInput = null;
                        currentInterference = null;
                    }
                }
                projection.requireCurrent();
                return used;
            } catch (RuntimeException | Error failure) {
                failed = true;
                throw failure;
            }
        }

        boolean complete() {
            return !failed && result != null && projection.isCurrent();
        }

        Optional<PreparedRoute> result() {
            requireUsable();
            projection.requireCurrent();
            if (result == null) throw new IllegalStateException("Route edge preparation is incomplete");
            return result;
        }

        private void finishEdge(int interferenceTicks) {
            NexusTeleportRoute.Edge edge = route.edges().get(edgeIndex);
            preparedEdges.add(prepareEdge(edge, currentInput, interferenceTicks));
        }

        private Optional<PreparedRoute> aggregate() {
            return aggregatePrepared(route, context, preparedEdges);
        }

        private void requireUsable() {
            if (failed) throw new IllegalStateException("Failed route edge preparation cannot resume");
        }

    }

    static final class EdgePreparation {
        private final NexusTeleportRouteProjectionService.Projection projection;
        private final NexusTeleportRoute.Edge edge;
        private final EdgeQuoteResolver resolver;
        private EdgeInput input;
        private NexusTeleportInterferenceCalculator.Calculation interference;
        private Optional<PreparedEdge> result;
        private boolean failed;

        private EdgePreparation(NexusTeleportRouteProjectionService.Projection projection,
                NexusTeleportRoute.Edge edge, EdgeQuoteResolver resolver) {
            this.projection = projection;
            this.edge = edge;
            this.resolver = resolver;
        }

        int advance(int workBudget) {
            if (workBudget <= 0) throw new IllegalArgumentException("Edge preparation budget must be positive");
            if (failed) throw new IllegalStateException("Failed edge preparation cannot resume");
            projection.requireCurrent();
            if (result != null) return 0;
            int used = 0;
            try {
                if (input == null) {
                    Optional<EdgeInput> resolved = Objects.requireNonNull(
                            resolver.resolve(edge), "Edge resolver result cannot be null");
                    used++;
                    if (resolved.isEmpty() || !resolved.get().quote().canTeleport()) {
                        result = Optional.empty();
                        return used;
                    }
                    input = resolved.get();
                    interference = projection.beginInterference(edge, input.endpointInterferenceResistance());
                }
                int remaining = workBudget - used;
                if (!interference.complete() && remaining > 0) used += interference.advance(remaining);
                if (interference.complete() && used < workBudget) {
                    result = Optional.of(prepareEdge(edge, input, interference.result()));
                    used++;
                }
                projection.requireCurrent();
                return used;
            } catch (RuntimeException | Error failure) {
                failed = true;
                throw failure;
            }
        }

        boolean complete() { return !failed && result != null && projection.isCurrent(); }

        Optional<PreparedEdge> result() {
            if (failed) throw new IllegalStateException("Failed edge preparation has no result");
            projection.requireCurrent();
            if (result == null) throw new IllegalStateException("Edge preparation is incomplete");
            return result;
        }
    }

    static Optional<PreparedRoute> aggregatePrepared(
            NexusTeleportRoute route, RouteContext context, List<PreparedEdge> preparedEdges) {
        Objects.requireNonNull(route, "Teleport route cannot be null");
        Objects.requireNonNull(context, "Route context cannot be null");
        if (preparedEdges.size() != route.edges().size()) {
            throw new IllegalArgumentException("Every route edge requires prepared data");
        }
        List<NexusMapQuote> quotes = new ArrayList<>(preparedEdges.size());
        List<NexusTeleportRouteDuration.EdgeTerms> durationTerms = new ArrayList<>(preparedEdges.size());
        List<NexusTeleportRouteDuration.ArraySpeed> arraySpeeds = new ArrayList<>(route.nodes().size() * 2);
        for (int index = 0; index < preparedEdges.size(); index++) {
            PreparedEdge prepared = Objects.requireNonNull(preparedEdges.get(index), "Prepared edge cannot be null");
            if (!prepared.edge().equals(route.edges().get(index))) {
                throw new IllegalArgumentException("Prepared edges must retain route order");
            }
            quotes.add(prepared.quote());
            durationTerms.add(prepared.durationTerms());
            arraySpeeds.add(new NexusTeleportRouteDuration.ArraySpeed(
                    prepared.edge().source().id(), prepared.sourcePhaseSpeedTicks()));
            arraySpeeds.add(new NexusTeleportRouteDuration.ArraySpeed(
                    prepared.edge().target().id(), prepared.targetPhaseSpeedTicks()));
        }
        NexusTeleportRouteDuration duration = NexusTeleportRouteDuration.calculate(route, durationTerms, arraySpeeds);
        NexusTeleportRouteAggregateCalculator.Aggregate aggregate =
                NexusTeleportRouteAggregateCalculator.aggregateBase(route, quotes);
        int baseWear = quotes.stream().mapToInt(NexusMapQuote::baseStructureWearChancePercent).max().orElse(0);
        TeleportInterfaceQuotePolicy.Quote specialized = TeleportInterfaceQuotePolicy.specialize(
                context.interfaceType(), route.nodes().getLast().type(), context.finalTargetOwnedByPlayer(),
                context.filledMapCoversFinalTarget(), aggregate.foodCost(), duration.totalTicks(),
                aggregate.worstHorizontalDeviation(), baseWear);
        NexusTeleportQuoteCalculator.Resources resources = context.resources();
        int payableFood = resources.creative() ? 0 : specialized.foodCost();
        int saturation = resources.creative() ? 0 : Math.min(payableFood, Math.max(0, resources.saturation()));
        int remaining = payableFood - saturation;
        int hunger = resources.creative() ? 0 : Math.min(remaining, Math.max(0, resources.foodLevel() - 1));
        int foodNeeded = resources.creative() ? 0 : Math.max(0, remaining - hunger);
        if (foodNeeded > resources.safeFoodPoints() || aggregate.amethystShards() > resources.amethyst()) {
            return Optional.empty();
        }
        RouteOutcome outcome = new RouteOutcome(
                payableFood, saturation, hunger, foodNeeded, aggregate.amethystShards(),
                specialized.prepareTicks(), specialized.maxHorizontalDeviation(),
                aggregate.damageChancePercent(), specialized.structureWearChancePercent(),
                specialized.bonusActive(), specialized.bonusMessageKey());
        return Optional.of(new PreparedRoute(route, quotes, durationTerms, duration, aggregate, outcome,
                new NexusTeleportRoutePlanner.RouteScore(outcome.durationTicks(), outcome.amethystShards(),
                        outcome.foodCost(), outcome.damageChancePercent())));
    }

    private static PreparedEdge prepareEdge(
            NexusTeleportRoute.Edge edge, EdgeInput input, int interferenceTicks) {
        NexusMapQuote quote = input.quote();
        boolean sameDimension = edge.source().dimension().equals(edge.target().dimension());
        int expectedDistance = sameDimension ? distance(edge) : -1;
        if (quote.distanceBlocks() != expectedDistance) {
            throw new IllegalArgumentException("Edge quote distance does not match its saved route nodes");
        }
        NexusTeleportDurationTerms terms = NexusTeleportDurationTerms.direct(
                false, edge.target().type(), sameDimension, expectedDistance, quote.resonance(), 0);
        return new PreparedEdge(edge, quote, new NexusTeleportRouteDuration.EdgeTerms(
                edge, terms.edgeTravelTicks(), terms.stabilityPenaltyTicks(), interferenceTicks),
                input.sourcePhaseSpeedTicks(), input.targetPhaseSpeedTicks());
    }

    private static int distance(NexusTeleportRoute.Edge edge) {
        long x = (long) edge.source().pos().getX() - edge.target().pos().getX();
        long y = (long) edge.source().pos().getY() - edge.target().pos().getY();
        long z = (long) edge.source().pos().getZ() - edge.target().pos().getZ();
        return (int) Math.round(Math.sqrt(x * x + y * y + z * z));
    }

    @FunctionalInterface
    interface EdgeQuoteResolver {
        Optional<EdgeInput> resolve(NexusTeleportRoute.Edge edge);
    }

    record RouteContext(
            TeleportInterfaceType interfaceType,
            boolean finalTargetOwnedByPlayer,
            boolean filledMapCoversFinalTarget,
            NexusTeleportQuoteCalculator.Resources resources) {
        RouteContext {
            Objects.requireNonNull(interfaceType, "Teleport interface type cannot be null");
            Objects.requireNonNull(resources, "Route resources cannot be null");
        }
    }

    record EdgeInput(
            NexusMapQuote quote,
            int endpointInterferenceResistance,
            int sourcePhaseSpeedTicks,
            int targetPhaseSpeedTicks) {
        EdgeInput {
            Objects.requireNonNull(quote, "Edge quote cannot be null");
        }
    }

    record PreparedEdge(
            NexusTeleportRoute.Edge edge,
            NexusMapQuote quote,
            NexusTeleportRouteDuration.EdgeTerms durationTerms,
            int sourcePhaseSpeedTicks,
            int targetPhaseSpeedTicks) {
        PreparedEdge {
            Objects.requireNonNull(edge, "Prepared edge cannot be null");
            Objects.requireNonNull(quote, "Prepared edge quote cannot be null");
            Objects.requireNonNull(durationTerms, "Prepared edge duration cannot be null");
            if (!edge.equals(durationTerms.edge())) {
                throw new IllegalArgumentException("Prepared edge duration does not match its edge");
            }
        }
    }

    record PreparedRoute(
            NexusTeleportRoute route,
            List<NexusMapQuote> edgeQuotes,
            List<NexusTeleportRouteDuration.EdgeTerms> durationTerms,
            NexusTeleportRouteDuration duration,
            NexusTeleportRouteAggregateCalculator.Aggregate aggregate,
            RouteOutcome outcome,
            NexusTeleportRoutePlanner.RouteScore score) {
        PreparedRoute {
            Objects.requireNonNull(route, "Prepared route cannot be null");
            edgeQuotes = List.copyOf(Objects.requireNonNull(edgeQuotes, "Edge quotes cannot be null"));
            durationTerms = List.copyOf(Objects.requireNonNull(durationTerms, "Duration terms cannot be null"));
            Objects.requireNonNull(duration, "Route duration cannot be null");
            Objects.requireNonNull(aggregate, "Route aggregate cannot be null");
            Objects.requireNonNull(outcome, "Route outcome cannot be null");
            Objects.requireNonNull(score, "Route score cannot be null");
        }
    }

    record RouteOutcome(
            int foodCost,
            int saturationCost,
            int hungerCost,
            int foodPointsNeeded,
            int amethystShards,
            int durationTicks,
            int maxHorizontalDeviation,
            int damageChancePercent,
            int structureWearChancePercent,
            boolean interfaceBonusActive,
            String interfaceBonusMessageKey) {
        RouteOutcome {
            if (foodCost < 0 || saturationCost < 0 || hungerCost < 0 || foodPointsNeeded < 0
                    || amethystShards < 0 || durationTicks < 0 || maxHorizontalDeviation < 0
                    || damageChancePercent < 0 || damageChancePercent > 60
                    || structureWearChancePercent < 0 || structureWearChancePercent > 100) {
                throw new IllegalArgumentException("Prepared route outcome is outside legal bounds");
            }
            Objects.requireNonNull(interfaceBonusMessageKey, "Interface bonus message cannot be null");
        }
    }
}
