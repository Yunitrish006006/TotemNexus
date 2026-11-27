package dev.totem.nexus.map;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class NexusMapRoutePathTest {
    private static final UUID SOURCE = id(1);
    private static final UUID RELAY = id(2);
    private static final UUID TARGET = id(3);
    private static final UUID OTHER_DIMENSION = id(4);

    @Test
    void directRouteProducesOneOrderedEdge() {
        var nodes = Map.of(SOURCE, node(SOURCE, "overworld"), TARGET, node(TARGET, "overworld"));

        var result = NexusMapRoutePath.resolve(SOURCE, List.of(), TARGET, nodes::get);

        assertEquals(List.of(new NexusMapRoutePath.Edge(SOURCE, TARGET)), result.edges());
        assertEquals(1, result.totalEdges());
        assertFalse(result.partial());
    }

    @Test
    void relaysRemainInServerOrder() {
        var nodes = Map.of(
                SOURCE, node(SOURCE, "overworld"),
                RELAY, node(RELAY, "overworld"),
                TARGET, node(TARGET, "overworld"));

        var result = NexusMapRoutePath.resolve(SOURCE, List.of(RELAY), TARGET, nodes::get);

        assertEquals(List.of(
                new NexusMapRoutePath.Edge(SOURCE, RELAY),
                new NexusMapRoutePath.Edge(RELAY, TARGET)), result.edges());
        assertFalse(result.partial());
    }

    @Test
    void missingAndCrossDimensionNodesCreateDiscontinuitiesWithoutFabricatedEdges() {
        var nodes = Map.of(
                SOURCE, node(SOURCE, "overworld"),
                RELAY, node(RELAY, "overworld"),
                OTHER_DIMENSION, node(OTHER_DIMENSION, "nether"),
                TARGET, node(TARGET, "nether"));

        var crossDimension = NexusMapRoutePath.resolve(
                SOURCE, List.of(RELAY, OTHER_DIMENSION), TARGET, nodes::get);
        var missing = NexusMapRoutePath.resolve(SOURCE, List.of(id(99)), TARGET, nodes::get);

        assertEquals(List.of(
                new NexusMapRoutePath.Edge(SOURCE, RELAY),
                new NexusMapRoutePath.Edge(OTHER_DIMENSION, TARGET)), crossDimension.edges());
        assertEquals(1, crossDimension.omittedEdges());
        assertTrue(crossDimension.partial());
        assertTrue(missing.edges().isEmpty());
        assertEquals(2, missing.omittedEdges());
    }

    private static NexusMapRoutePath.RouteNode node(UUID id, String dimension) {
        return new NexusMapRoutePath.RouteNode(id, dimension);
    }

    private static UUID id(long value) {
        return new UUID(0L, value);
    }
}
