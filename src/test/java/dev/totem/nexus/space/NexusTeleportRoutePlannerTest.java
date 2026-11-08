package dev.totem.nexus.space;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusTeleportRoutePlannerTest {
    private static final ResourceKey<Level> DIMENSION = ResourceKey.create(
            Registries.DIMENSION,
            Identifier.fromNamespaceAndPath("totem_nexus_test", "route_planner"));
    private static final NexusTeleportRoute.Node SOURCE = node(1);
    private static final NexusTeleportRoute.Node TARGET = node(999);

    @Test
    void fasterRelayBeatsDirectTravelWithoutRemovingDirectCandidate() {
        NexusTeleportRoute.Node relay = node(10);
        AtomicInteger directEvaluations = new AtomicInteger();

        NexusTeleportRoutePlanner.Plan plan = NexusTeleportRoutePlanner.plan(
                SOURCE,
                TARGET,
                List.of(relay),
                route -> {
                    if (route.relayCount() == 0) {
                        directEvaluations.incrementAndGet();
                    }
                    return Optional.of(score(route.relayCount() == 0 ? 100 : 80, 0, 0, 0));
                }).orElseThrow();

        assertEquals(1, directEvaluations.get());
        assertEquals(List.of(SOURCE, relay, TARGET), plan.route().nodes());
    }

    @Test
    void enumerationIsBoundedAndNeverCreatesCycles() {
        NexusTeleportRoute.Node first = node(10);
        NexusTeleportRoute.Node second = node(20);
        NexusTeleportRoute.Node third = node(30);
        AtomicInteger evaluations = new AtomicInteger();

        NexusTeleportRoutePlanner.Plan plan = NexusTeleportRoutePlanner.plan(
                SOURCE,
                TARGET,
                List.of(first, second, third, first, SOURCE, TARGET),
                route -> {
                    evaluations.incrementAndGet();
                    assertEquals(route.nodes().size(), new HashSet<>(route.nodes()).size());
                    assertTrue(route.relayCount() <= NexusTeleportRoute.MAX_RELAYS);
                    return Optional.of(score(100 + route.relayCount(), 0, 0, 0));
                }).orElseThrow();

        assertEquals(16, evaluations.get());
        assertEquals(3, plan.relayCandidateCount());
        assertEquals(16, plan.evaluatedRouteCount());
    }

    @Test
    void exactDurationTieAlwaysPrefersDirectTravel() {
        NexusTeleportRoutePlanner.Plan plan = NexusTeleportRoutePlanner.plan(
                SOURCE,
                TARGET,
                List.of(node(10)),
                route -> Optional.of(route.relayCount() == 0
                        ? score(80, 64, 64, 64)
                        : score(80, 0, 0, 0))).orElseThrow();

        assertEquals(0, plan.route().relayCount());
    }

    @Test
    void nonDirectTiesUseRelayCountCostsRiskThenStableNodeOrder() {
        NexusTeleportRoute.Node lowId = node(10);
        NexusTeleportRoute.Node highId = node(20);
        List<NexusTeleportRoute.Node> shuffled = new ArrayList<>(List.of(highId, lowId));
        Collections.shuffle(shuffled, new java.util.Random(42L));

        NexusTeleportRoutePlanner.Plan plan = NexusTeleportRoutePlanner.plan(
                SOURCE,
                TARGET,
                shuffled,
                route -> {
                    if (route.relayCount() == 0) {
                        return Optional.empty();
                    }
                    return Optional.of(score(80, 2, 3, 4));
                }).orElseThrow();

        assertEquals(List.of(SOURCE, lowId, TARGET), plan.route().nodes());

        NexusTeleportRoutePlanner.Plan fewerRelays = NexusTeleportRoutePlanner.plan(
                SOURCE,
                TARGET,
                List.of(lowId, highId),
                route -> route.relayCount() == 0
                        ? Optional.empty()
                        : Optional.of(route.relayCount() == 1
                        ? score(80, 9, 9, 9)
                        : score(80, 0, 0, 0))).orElseThrow();
        assertEquals(1, fewerRelays.route().relayCount());
    }

    @Test
    void costAndRiskTieBreakersFollowTheApprovedOrder() {
        NexusTeleportRoute.Node shardsWinner = node(10);
        NexusTeleportRoute.Node foodWinner = node(20);
        NexusTeleportRoute.Node riskWinner = node(30);

        NexusTeleportRoutePlanner.Plan plan = NexusTeleportRoutePlanner.plan(
                SOURCE,
                TARGET,
                List.of(riskWinner, foodWinner, shardsWinner),
                route -> {
                    if (route.relayCount() != 1) {
                        return Optional.empty();
                    }
                    UUID relayId = route.nodes().get(1).id();
                    if (relayId.equals(shardsWinner.id())) {
                        return Optional.of(score(80, 1, 99, 99));
                    }
                    if (relayId.equals(foodWinner.id())) {
                        return Optional.of(score(80, 2, 1, 99));
                    }
                    return Optional.of(score(80, 2, 1, 1));
                }).orElseThrow();

        assertEquals(shardsWinner.id(), plan.route().nodes().get(1).id());

        NexusTeleportRoutePlanner.Plan foodPlan = NexusTeleportRoutePlanner.plan(
                SOURCE,
                TARGET,
                List.of(riskWinner, foodWinner),
                route -> {
                    if (route.relayCount() != 1) {
                        return Optional.empty();
                    }
                    return Optional.of(route.nodes().get(1).id().equals(foodWinner.id())
                            ? score(80, 2, 1, 99)
                            : score(80, 2, 2, 0));
                }).orElseThrow();
        assertEquals(foodWinner.id(), foodPlan.route().nodes().get(1).id());

        NexusTeleportRoutePlanner.Plan riskPlan = NexusTeleportRoutePlanner.plan(
                SOURCE,
                TARGET,
                List.of(riskWinner, foodWinner),
                route -> route.relayCount() == 1
                        ? Optional.of(route.nodes().get(1).id().equals(riskWinner.id())
                        ? score(80, 2, 1, 1)
                        : score(80, 2, 1, 9))
                        : Optional.empty()).orElseThrow();
        assertEquals(riskWinner.id(), riskPlan.route().nodes().get(1).id());
    }

    @Test
    void conflictingDuplicateRelayProjectionIsRejected() {
        NexusTeleportRoute.Node first = node(10);
        NexusTeleportRoute.Node conflict = new NexusTeleportRoute.Node(
                first.id(), SpaceUnitType.LODESTONE, DIMENSION, first.pos().east());

        assertThrows(IllegalArgumentException.class, () -> NexusTeleportRoutePlanner.plan(
                SOURCE, TARGET, List.of(first, conflict), route -> Optional.of(score(1, 0, 0, 0))));
    }

    @Test
    void worstCaseInputIsCappedAtOneHundredTwentyEightCandidates() {
        List<NexusTeleportRoute.Node> candidates = new ArrayList<>();
        for (int id = 2; id < 202; id++) {
            candidates.add(node(id));
        }
        AtomicInteger evaluations = new AtomicInteger();

        Optional<NexusTeleportRoutePlanner.Plan> plan = assertTimeout(Duration.ofSeconds(30), () ->
                NexusTeleportRoutePlanner.plan(SOURCE, TARGET, candidates, route -> {
                    evaluations.incrementAndGet();
                    return Optional.empty();
                }));

        assertFalse(plan.isPresent());
        assertEquals(NexusTeleportRoutePlanner.MAX_EVALUATED_ROUTES, evaluations.get());
    }

    private static NexusTeleportRoutePlanner.RouteScore score(int ticks, int shards, int food, int risk) {
        return new NexusTeleportRoutePlanner.RouteScore(ticks, shards, food, risk);
    }

    private static NexusTeleportRoute.Node node(int id) {
        return new NexusTeleportRoute.Node(
                uuid(id), SpaceUnitType.LODESTONE, DIMENSION, new BlockPos(id, 64, id));
    }

    private static UUID uuid(int value) {
        return new UUID(0L, value);
    }
}
