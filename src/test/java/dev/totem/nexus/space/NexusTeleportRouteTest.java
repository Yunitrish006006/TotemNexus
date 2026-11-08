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
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class NexusTeleportRouteTest {
    private static final ResourceKey<Level> TEST_DIMENSION = ResourceKey.create(
            Registries.DIMENSION,
            Identifier.fromNamespaceAndPath("totem_nexus_test", "route_dimension"));

    @Test
    void directRouteRetainsOrderedEndpointsEdgesAndAggregateQuote() {
        NexusTeleportRoute.Node source = node(1, 10, 64, 20);
        NexusTeleportRoute.Node target = node(2, -30, 70, 45);
        NexusTeleportRoute route = NexusTeleportRoute.direct(source, target);
        NexusMapQuote aggregate = quote();
        NexusTeleportRouteFingerprint fingerprint = new NexusTeleportRouteFingerprint("direct-route-fingerprint");

        NexusTeleportRouteQuote quoted = new NexusTeleportRouteQuote(route, aggregate, fingerprint);

        assertEquals(List.of(source, target), quoted.route().nodes());
        assertEquals(List.of(new NexusTeleportRoute.Edge(source, target)), quoted.route().edges());
        assertEquals(0, quoted.route().relayCount());
        assertEquals(aggregate, quoted.aggregateQuote());
        assertEquals(fingerprint, quoted.fingerprint());
    }

    @Test
    void routeAcceptsAtMostThreeRelays() {
        List<NexusTeleportRoute.Node> maximum = List.of(
                node(1, 0, 64, 0),
                node(2, 10, 64, 0),
                node(3, 20, 64, 0),
                node(4, 30, 64, 0),
                node(5, 40, 64, 0));

        assertEquals(3, NexusTeleportRoute.fromNodes(maximum).relayCount());
        assertThrows(IllegalArgumentException.class, () -> NexusTeleportRoute.fromNodes(List.of(
                maximum.get(0), maximum.get(1), maximum.get(2), maximum.get(3), maximum.get(4),
                node(6, 50, 64, 0))));
    }

    @Test
    void routeDefensivelyCopiesCollectionsAndMutablePositions() {
        BlockPos.MutableBlockPos mutablePos = new BlockPos.MutableBlockPos(1, 2, 3);
        NexusTeleportRoute.Node source = new NexusTeleportRoute.Node(
                uuid(1), SpaceUnitType.LODESTONE, TEST_DIMENSION, mutablePos);
        NexusTeleportRoute.Node target = node(2, 4, 5, 6);
        List<NexusTeleportRoute.Node> nodes = new ArrayList<>(List.of(source, target));
        NexusTeleportRoute route = NexusTeleportRoute.fromNodes(nodes);

        mutablePos.set(100, 100, 100);
        nodes.clear();

        assertEquals(new BlockPos(1, 2, 3), route.nodes().getFirst().pos());
        assertNotSame(mutablePos, route.nodes().getFirst().pos());
        assertEquals(2, route.nodes().size());
        assertThrows(UnsupportedOperationException.class, () -> route.nodes().clear());
        assertThrows(UnsupportedOperationException.class, () -> route.edges().clear());
    }

    @Test
    void explicitEdgesMustMatchOrderedNodes() {
        NexusTeleportRoute.Node source = node(1, 0, 64, 0);
        NexusTeleportRoute.Node relay = node(2, 10, 64, 0);
        NexusTeleportRoute.Node target = node(3, 20, 64, 0);

        assertThrows(IllegalArgumentException.class, () -> new NexusTeleportRoute(
                List.of(source, relay, target),
                List.of(new NexusTeleportRoute.Edge(source, target),
                        new NexusTeleportRoute.Edge(target, relay))));
    }

    private static NexusTeleportRoute.Node node(int id, int x, int y, int z) {
        return new NexusTeleportRoute.Node(uuid(id), SpaceUnitType.LODESTONE, TEST_DIMENSION, new BlockPos(x, y, z));
    }

    private static UUID uuid(int value) {
        return new UUID(0L, value);
    }

    private static NexusMapQuote quote() {
        return new NexusMapQuote(
                0.85D, 2, 64,
                3, 2, 1, 1, 0, 10,
                0, 5, 0, 0, 0, 0,
                80, 72, 3, 2,
                4, 5, 3,
                true, "message.totem.space_unit.interface_bonus.map", true, "");
    }
}
