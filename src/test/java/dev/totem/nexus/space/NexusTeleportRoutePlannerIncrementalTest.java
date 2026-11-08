package dev.totem.nexus.space;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class NexusTeleportRoutePlannerIncrementalTest {
    private static final ResourceKey<Level> DIMENSION = ResourceKey.create(Registries.DIMENSION,
            Identifier.fromNamespaceAndPath("minecraft", "overworld"));
    private static final NexusTeleportRoute.Node SOURCE = node(1);
    private static final NexusTeleportRoute.Node TARGET = node(999);

    @Test
    void slicesPreserveExhaustiveOrderAndFinalSelection() {
        for (int count = 0; count <= 5; count++) {
            List<NexusTeleportRoute.Node> relays = relays(count);
            List<List<NexusTeleportRoute.Node>> expected = exhaustiveOrder(relays);
            for (int budget : List.of(1, 2, 7, 37)) {
                List<List<NexusTeleportRoute.Node>> actual = new ArrayList<>();
                var search = NexusTeleportRoutePlanner.begin(SOURCE, TARGET, relays, route -> {
                    actual.add(route.nodes());
                    // The final visited route wins: no earlier partial result is sufficient.
                    return Optional.of(new NexusTeleportRoutePlanner.RouteScore(
                            1000 - actual.size(), 0, 0, 0));
                });
                assertTrue(actual.isEmpty());
                while (!search.complete()) {
                    assertThrows(IllegalStateException.class, search::result);
                    int before = actual.size();
                    int used = search.advance(budget);
                    assertEquals(actual.size() - before, used);
                    assertTrue(used > 0 && used <= budget);
                }
                assertEquals(expected, actual);
                var result = search.result().orElseThrow();
                assertEquals(expected.getLast(), result.route().nodes());
                assertEquals(expected.size(), result.evaluatedRouteCount());
                assertEquals(count, result.relayCandidateCount());
                assertEquals(0, search.advance(budget));
                assertEquals(result, search.result().orElseThrow());
            }
        }
    }

    @Test
    void maximumCandidateInputDoesNotEvaluateBeyondRequestedSlice() {
        AtomicInteger calls = new AtomicInteger();
        var search = NexusTeleportRoutePlanner.begin(SOURCE, TARGET, relays(200), route -> {
            calls.incrementAndGet();
            return Optional.empty();
        });
        assertEquals(0, calls.get());
        assertEquals(3, search.advance(3));
        assertEquals(3, calls.get());
        assertEquals(1, search.advance(1));
        assertEquals(4, calls.get());
        assertFalse(search.complete());
        assertThrows(IllegalStateException.class, search::result);
    }

    @Test
    void invalidBudgetDoesNotConsumeWorkAndEmptyLegalSetCompletes() {
        AtomicInteger calls = new AtomicInteger();
        var search = NexusTeleportRoutePlanner.begin(SOURCE, TARGET, List.of(), route -> {
            calls.incrementAndGet();
            return Optional.empty();
        });
        assertThrows(IllegalArgumentException.class, () -> search.advance(0));
        assertThrows(IllegalArgumentException.class, () -> search.advance(-1));
        assertEquals(0, calls.get());
        assertEquals(1, search.advance(2));
        assertTrue(search.complete());
        assertTrue(search.result().isEmpty());
    }

    @Test
    void evaluatorFailureCannotPublishOrResumeAPartialResult() {
        AtomicInteger calls = new AtomicInteger();
        var search = NexusTeleportRoutePlanner.begin(SOURCE, TARGET, relays(1), route -> {
            if (calls.incrementAndGet() == 2) throw new IllegalArgumentException("invalid saved state");
            return Optional.of(new NexusTeleportRoutePlanner.RouteScore(100, 0, 0, 0));
        });
        assertEquals(1, search.advance(1));
        assertThrows(IllegalArgumentException.class, () -> search.advance(1));
        assertThrows(IllegalStateException.class, search::result);
        assertThrows(IllegalStateException.class, () -> search.advance(1));
        assertEquals(2, calls.get());
    }

    @Test
    void candidateListIsSnapshottedAndTiesStillPreferDirect() {
        List<NexusTeleportRoute.Node> input = relays(3);
        var search = NexusTeleportRoutePlanner.begin(SOURCE, TARGET, input,
                route -> Optional.of(new NexusTeleportRoutePlanner.RouteScore(100, 0, 0, 0)));
        input.clear();
        while (!search.complete()) search.advance(2);
        var result = search.result().orElseThrow();
        assertEquals(3, result.relayCandidateCount());
        assertEquals(16, result.evaluatedRouteCount());
        assertEquals(0, result.route().relayCount());
    }

    /** Independent oracle matching the original nested-loop enumeration, not the new cursor. */
    private static List<List<NexusTeleportRoute.Node>> exhaustiveOrder(List<NexusTeleportRoute.Node> relays) {
        List<List<NexusTeleportRoute.Node>> routes = new ArrayList<>();
        routes.add(List.of(SOURCE, TARGET));
        for (var first : relays) {
            routes.add(List.of(SOURCE, first, TARGET));
            for (var second : relays) {
                if (first.equals(second)) continue;
                routes.add(List.of(SOURCE, first, second, TARGET));
                for (var third : relays) {
                    if (third.equals(first) || third.equals(second)) continue;
                    routes.add(List.of(SOURCE, first, second, third, TARGET));
                }
            }
        }
        return routes;
    }

    private static List<NexusTeleportRoute.Node> relays(int count) {
        List<NexusTeleportRoute.Node> result = new ArrayList<>();
        for (int index = 0; index < count; index++) result.add(node(index + 10));
        return result;
    }

    private static NexusTeleportRoute.Node node(int id) {
        return new NexusTeleportRoute.Node(new UUID(0, id), SpaceUnitType.LODESTONE,
                DIMENSION, new BlockPos(id, 64, id));
    }
}
