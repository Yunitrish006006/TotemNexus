package dev.totem.nexus.space;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

final class NexusTeleportRouteAggregateCalculatorTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void sumsEveryCrossDimensionLegWithoutCollapsingMinimumShardCharges() {
        NexusTeleportRoute route = route(Level.OVERWORLD, Level.NETHER, Level.END);

        var aggregate = NexusTeleportRouteAggregateCalculator.aggregate(
                route,
                List.of(quote(0.9D, 3, 1, 3, 10), quote(0.8D, 4, 1, 8, 20)));

        assertEquals(7, aggregate.foodCost());
        assertEquals(2, aggregate.amethystShards());
    }

    @Test
    void rejectsCrossDimensionEdgeThatLostItsMinimumShardCharge() {
        NexusTeleportRoute route = route(Level.OVERWORLD, Level.NETHER);

        assertThrows(IllegalArgumentException.class, () -> NexusTeleportRouteAggregateCalculator.aggregate(
                route,
                List.of(quote(0.9D, 3, 0, 3, 10))));
    }

    @Test
    void selectsWeakestStabilityAndWorstEligibleDeviation() {
        NexusTeleportRoute route = route(Level.OVERWORLD, Level.OVERWORLD, Level.OVERWORLD, Level.OVERWORLD);

        var aggregate = NexusTeleportRouteAggregateCalculator.aggregate(
                route,
                List.of(
                        quote(0.9D, 1, 0, 3, 0),
                        quote(0.4D, 1, 0, 48, 0),
                        quote(0.7D, 1, 0, 8, 0)));

        assertEquals(0.4D, aggregate.weakestStability());
        assertEquals(48, aggregate.worstHorizontalDeviation());
    }

    @Test
    void composesIndependentDamageRiskAndAppliesExistingCap() {
        NexusTeleportRoute twoEdges = route(Level.OVERWORLD, Level.OVERWORLD, Level.OVERWORLD);
        NexusTeleportRoute oneEdge = route(Level.OVERWORLD, Level.OVERWORLD);

        assertEquals(36, NexusTeleportRouteAggregateCalculator.aggregate(
                twoEdges,
                List.of(quote(0.8D, 1, 0, 3, 20), quote(0.8D, 1, 0, 3, 20)))
                .damageChancePercent());
        assertEquals(60, NexusTeleportRouteAggregateCalculator.aggregate(
                twoEdges,
                List.of(quote(0.5D, 1, 0, 20, 40), quote(0.5D, 1, 0, 20, 40)))
                .damageChancePercent());
        assertEquals(60, NexusTeleportRouteAggregateCalculator.aggregate(
                oneEdge,
                List.of(quote(0.2D, 1, 0, 48, 60)))
                .damageChancePercent());
    }

    @Test
    void refusesMismatchedEdgesAndOutOfRangeSafetyInputs() {
        NexusTeleportRoute route = route(Level.OVERWORLD, Level.OVERWORLD);

        assertThrows(IllegalArgumentException.class, () ->
                NexusTeleportRouteAggregateCalculator.aggregate(route, List.of()));
        assertThrows(IllegalArgumentException.class, () -> NexusTeleportRouteAggregateCalculator.aggregate(
                route,
                List.of(quote(0.8D, 1, 0, TeleportInterfaceQuotePolicy.MAX_DEVIATION + 1, 10))));
    }

    @SafeVarargs
    private static NexusTeleportRoute route(ResourceKey<Level>... dimensions) {
        List<NexusTeleportRoute.Node> nodes = java.util.stream.IntStream.range(0, dimensions.length)
                .mapToObj(index -> new NexusTeleportRoute.Node(
                        UUID.nameUUIDFromBytes(("aggregate-node-" + index).getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                        SpaceUnitType.LODESTONE,
                        dimensions[index],
                        new BlockPos(index * 100, 64, 0)))
                .toList();
        return NexusTeleportRoute.fromNodes(nodes);
    }

    private static NexusMapQuote quote(
            double stability,
            int food,
            int shards,
            int deviation,
            int damage) {
        return new NexusMapQuote(
                stability, 1, 100,
                food, food, 0, 0, food, food,
                shards, shards, shards, 0, 0, 0,
                60, 60, deviation, deviation,
                damage, damage, damage,
                false, "message.test", true, "");
    }
}
