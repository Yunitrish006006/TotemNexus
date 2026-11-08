package dev.totem.nexus.space;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class NexusTeleportRouteDurationTest {
    private static final ResourceKey<Level> DIMENSION = ResourceKey.create(
            Registries.DIMENSION,
            Identifier.fromNamespaceAndPath("totem_nexus_test", "route_duration"));

    @Test
    void oneEdgeMatchesTheExistingDirectDuration() {
        NexusTeleportRoute route = NexusTeleportRoute.direct(
                node(1, SpaceUnitType.LODESTONE), node(2, SpaceUnitType.LODESTONE));
        NexusTeleportRouteDuration duration = NexusTeleportRouteDuration.calculate(
                route,
                List.of(terms(route.edges().getFirst(), 10, 20, 0)),
                List.of(speed(1, 5), speed(2, 7)));

        assertEquals(60, duration.fixedPreparationTicks());
        assertEquals(0, duration.finalTargetSurchargeTicks());
        assertEquals(10, duration.edgeTravelTicks());
        assertEquals(20, duration.stabilityPenaltyTicks());
        assertEquals(0, duration.interferenceTicks());
        assertEquals(12, duration.phaseSpeedTicks());
        assertEquals(90, duration.unadjustedTicks());
        assertEquals(78, duration.totalTicks());
    }

    @Test
    void twoEdgesChargePreparationAndFinalTargetOnlyOnce() {
        NexusTeleportRoute route = NexusTeleportRoute.fromNodes(List.of(
                node(1, SpaceUnitType.LODESTONE),
                node(2, SpaceUnitType.LODESTONE),
                node(3, SpaceUnitType.DEATH)));
        NexusTeleportRouteDuration duration = NexusTeleportRouteDuration.calculate(
                route,
                List.of(
                        terms(route.edges().get(0), 10, 8, 3),
                        terms(route.edges().get(1), 20, 16, 4)),
                List.of(speed(1, 5), speed(2, 6)));

        assertEquals(60, duration.fixedPreparationTicks());
        assertEquals(40, duration.finalTargetSurchargeTicks());
        assertEquals(30, duration.edgeTravelTicks());
        assertEquals(24, duration.stabilityPenaltyTicks());
        assertEquals(7, duration.interferenceTicks());
        assertEquals(161, duration.unadjustedTicks());
        assertEquals(150, duration.totalTicks());
    }

    @Test
    void fourEdgesReceiveOneRouteLevelClamp() {
        NexusTeleportRoute route = NexusTeleportRoute.fromNodes(List.of(
                node(1, SpaceUnitType.LODESTONE),
                node(2, SpaceUnitType.LODESTONE),
                node(3, SpaceUnitType.LODESTONE),
                node(4, SpaceUnitType.LODESTONE),
                node(5, SpaceUnitType.PLAYER)));
        List<NexusTeleportRouteDuration.EdgeTerms> edges = new ArrayList<>();
        for (NexusTeleportRoute.Edge edge : route.edges()) {
            edges.add(terms(edge, 100, 20, 10));
        }

        NexusTeleportRouteDuration duration = NexusTeleportRouteDuration.calculate(
                route, edges, List.of(speed(1, 8), speed(2, 4), speed(3, 4), speed(4, 2), speed(5, 2)));

        assertEquals(400, duration.edgeTravelTicks());
        assertEquals(80, duration.stabilityPenaltyTicks());
        assertEquals(40, duration.interferenceTicks());
        assertEquals(300, duration.unadjustedTicks());
        assertEquals(280, duration.totalTicks());
    }

    @Test
    void intermediateEdgesCannotRepeatTheMinimumClamp() {
        NexusTeleportRoute route = NexusTeleportRoute.fromNodes(List.of(
                node(1, SpaceUnitType.LODESTONE),
                node(2, SpaceUnitType.LODESTONE),
                node(3, SpaceUnitType.LODESTONE)));

        NexusTeleportRouteDuration duration = NexusTeleportRouteDuration.calculate(
                route,
                List.of(terms(route.edges().get(0), 0, 0, 0), terms(route.edges().get(1), 0, 0, 0)),
                List.of());

        assertEquals(60, duration.totalTicks());
    }

    @Test
    void eachUsedArrayContributesPhaseSpeedAtMostOnce() {
        NexusTeleportRoute route = NexusTeleportRoute.direct(
                node(1, SpaceUnitType.LODESTONE), node(2, SpaceUnitType.LODESTONE));
        NexusTeleportRouteDuration duration = NexusTeleportRouteDuration.calculate(
                route,
                List.of(terms(route.edges().getFirst(), 40, 20, 0)),
                List.of(speed(1, 8), speed(1, 8), speed(2, 4)));

        assertEquals(12, duration.phaseSpeedTicks());
        assertEquals(108, duration.totalTicks());
        assertThrows(IllegalArgumentException.class, () -> NexusTeleportRouteDuration.calculate(
                route,
                List.of(terms(route.edges().getFirst(), 40, 20, 0)),
                List.of(speed(1, 8), speed(1, 7))));
    }

    @Test
    void edgeTermsMustMatchTheOrderedRoute() {
        NexusTeleportRoute route = NexusTeleportRoute.fromNodes(List.of(
                node(1, SpaceUnitType.LODESTONE),
                node(2, SpaceUnitType.LODESTONE),
                node(3, SpaceUnitType.LODESTONE)));

        assertThrows(IllegalArgumentException.class, () -> NexusTeleportRouteDuration.calculate(
                route,
                List.of(terms(route.edges().get(1), 1, 1, 1), terms(route.edges().get(0), 1, 1, 1)),
                List.of()));
    }

    private static NexusTeleportRouteDuration.EdgeTerms terms(
            NexusTeleportRoute.Edge edge,
            int travel,
            int stability,
            int interference) {
        return new NexusTeleportRouteDuration.EdgeTerms(edge, travel, stability, interference);
    }

    private static NexusTeleportRouteDuration.ArraySpeed speed(int id, int ticks) {
        return new NexusTeleportRouteDuration.ArraySpeed(uuid(id), ticks);
    }

    private static NexusTeleportRoute.Node node(int id, SpaceUnitType type) {
        return new NexusTeleportRoute.Node(uuid(id), type, DIMENSION, new BlockPos(id * 10, 64, 0));
    }

    private static UUID uuid(int value) {
        return new UUID(0L, value);
    }
}
