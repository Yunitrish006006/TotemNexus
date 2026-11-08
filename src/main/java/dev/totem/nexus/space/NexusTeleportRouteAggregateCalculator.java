package dev.totem.nexus.space;

import java.util.List;
import java.util.Objects;

/** Pure aggregation of per-edge payment and safety consequences for one bounded route. */
final class NexusTeleportRouteAggregateCalculator {
    static final int MAX_DAMAGE_CHANCE_PERCENT = 60;

    private NexusTeleportRouteAggregateCalculator() {
    }

    static Aggregate aggregate(NexusTeleportRoute route, List<NexusMapQuote> edgeQuotes) {
        return aggregate(route, edgeQuotes, false);
    }

    /** Aggregates unspecialized edge values so route-level interface policy can run exactly once. */
    static Aggregate aggregateBase(NexusTeleportRoute route, List<NexusMapQuote> edgeQuotes) {
        return aggregate(route, edgeQuotes, true);
    }

    private static Aggregate aggregate(
            NexusTeleportRoute route, List<NexusMapQuote> edgeQuotes, boolean baseValues) {
        Objects.requireNonNull(route, "Teleport route cannot be null");
        Objects.requireNonNull(edgeQuotes, "Edge quotes cannot be null");
        if (edgeQuotes.size() != route.edges().size()) {
            throw new IllegalArgumentException("Every route edge requires exactly one quote");
        }

        int foodCost = 0;
        int amethystShards = 0;
        double weakestStability = 1.0D;
        int worstDeviation = 0;
        long survivalNumerator = 1L;
        long probabilityDenominator = 1L;

        for (int index = 0; index < edgeQuotes.size(); index++) {
            NexusMapQuote quote = Objects.requireNonNull(edgeQuotes.get(index), "Edge quote cannot be null");
            validateSafetyBounds(quote);
            NexusTeleportRoute.Edge edge = route.edges().get(index);
            if (!edge.source().dimension().equals(edge.target().dimension())
                    && quote.amethystCost() < AmethystCatalystDiscount.MINIMUM_CROSS_DIMENSION_COST) {
                throw new IllegalArgumentException("Every cross-dimension edge must retain its minimum shard cost");
            }

            foodCost = Math.addExact(foodCost,
                    baseValues ? quote.baseFoodCost() : quote.finalFoodCost());
            amethystShards = Math.addExact(amethystShards, quote.amethystCost());
            weakestStability = Math.min(weakestStability, quote.resonance());
            worstDeviation = Math.max(worstDeviation,
                    baseValues ? quote.baseMaxHorizontalDeviation() : quote.maxHorizontalDeviation());
            survivalNumerator = Math.multiplyExact(
                    survivalNumerator, 100L - quote.damageChancePercent());
            probabilityDenominator = Math.multiplyExact(probabilityDenominator, 100L);
        }

        long failureScaled = Math.multiplyExact(
                probabilityDenominator - survivalNumerator, 100L);
        int composedDamage = (int) Math.min(
                MAX_DAMAGE_CHANCE_PERCENT,
                Math.floorDiv(
                        Math.addExact(failureScaled, probabilityDenominator - 1L),
                        probabilityDenominator));
        return new Aggregate(
                foodCost,
                amethystShards,
                weakestStability,
                worstDeviation,
                composedDamage);
    }

    private static void validateSafetyBounds(NexusMapQuote quote) {
        if (quote.finalFoodCost() < 0 || quote.amethystCost() < 0
                || !Double.isFinite(quote.resonance())
                || quote.resonance() < 0.0D || quote.resonance() > 1.0D
                || quote.maxHorizontalDeviation() < 0
                || quote.maxHorizontalDeviation() > TeleportInterfaceQuotePolicy.MAX_DEVIATION
                || quote.damageChancePercent() < 0
                || quote.damageChancePercent() > MAX_DAMAGE_CHANCE_PERCENT) {
            throw new IllegalArgumentException("Edge quote is outside existing payment or safety bounds");
        }
    }

    record Aggregate(
            int foodCost,
            int amethystShards,
            double weakestStability,
            int worstHorizontalDeviation,
            int damageChancePercent) {
        Aggregate {
            if (foodCost < 0 || amethystShards < 0
                    || !Double.isFinite(weakestStability)
                    || weakestStability < 0.0D || weakestStability > 1.0D
                    || worstHorizontalDeviation < 0
                    || worstHorizontalDeviation > TeleportInterfaceQuotePolicy.MAX_DEVIATION
                    || damageChancePercent < 0
                    || damageChancePercent > MAX_DAMAGE_CHANCE_PERCENT) {
                throw new IllegalArgumentException("Aggregate route consequences are outside legal bounds");
            }
        }
    }
}
