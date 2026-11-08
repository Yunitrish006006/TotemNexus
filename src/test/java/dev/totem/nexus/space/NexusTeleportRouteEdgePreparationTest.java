package dev.totem.nexus.space;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class NexusTeleportRouteEdgePreparationTest {
    private static final UUID PLAYER = id(90);
    private static final UUID SOURCE = id(1);
    private static final UUID RELAY = id(2);
    private static final UUID TARGET = id(3);

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void preparesEveryEdgeIncrementallyAndProducesPlannerScore() {
        AtomicBoolean current = new AtomicBoolean(true);
        var projection = projection(registry(true), current);
        NexusTeleportRoute route = route(SOURCE, RELAY, TARGET);
        AtomicInteger resolutions = new AtomicInteger();
        var preparation = NexusTeleportRouteEdgePreparation.begin(projection, route, context(), edge -> {
            resolutions.incrementAndGet();
            return Optional.of(input(edge, 2, speed(edge.source().id()), speed(edge.target().id())));
        });

        int totalWork = 0;
        while (!preparation.complete()) {
            int used = preparation.advance(1);
            assertTrue(used > 0 && used <= 1);
            totalWork += used;
        }

        var prepared = preparation.result().orElseThrow();
        assertEquals(2, resolutions.get());
        assertEquals(2, prepared.edgeQuotes().size());
        assertEquals(2, prepared.durationTerms().size());
        assertTrue(totalWork > route.edges().size(), "interference scanning must consume separate work");
        assertEquals(18, prepared.duration().phaseSpeedTicks());
        assertEquals(prepared.duration().totalTicks(), prepared.score().durationTicks());
        assertEquals(4, prepared.score().foodCost());
        assertEquals(19, prepared.score().aggregateRisk());
        assertTrue(prepared.duration().interferenceTicks() > 0);
    }

    @Test
    void illegalEdgeStopsWithoutResolvingLaterEdges() {
        AtomicInteger resolutions = new AtomicInteger();
        var preparation = NexusTeleportRouteEdgePreparation.begin(
                projection(registry(false), new AtomicBoolean(true)), route(SOURCE, RELAY, TARGET), context(), edge -> {
                    int index = resolutions.getAndIncrement();
                    return index == 0 ? Optional.empty() : Optional.of(input(edge, 0, 0, 0));
                });

        assertEquals(1, preparation.advance(10));
        assertTrue(preparation.complete());
        assertTrue(preparation.result().isEmpty());
        assertEquals(1, resolutions.get());
    }

    @Test
    void rejectsForgedEndpointAndUnauthorizedRelayBeforeQuoteCallbacks() {
        var projection = projection(registry(false), new AtomicBoolean(true));
        AtomicInteger resolutions = new AtomicInteger();
        NexusTeleportRouteEdgePreparation.EdgeQuoteResolver resolver = edge -> {
            resolutions.incrementAndGet();
            return Optional.of(input(edge, 0, 0, 0));
        };

        assertThrows(IllegalArgumentException.class, () -> NexusTeleportRouteEdgePreparation.begin(
                projection, route(SOURCE, id(77), TARGET), context(), resolver));
        assertThrows(IllegalArgumentException.class, () -> NexusTeleportRouteEdgePreparation.begin(
                projection, route(id(88), RELAY, TARGET), context(), resolver));
        assertEquals(0, resolutions.get());
    }

    @Test
    void invalidationRejectsCompletedPreparedRoute() {
        AtomicBoolean current = new AtomicBoolean(true);
        var preparation = NexusTeleportRouteEdgePreparation.begin(
                projection(registry(false), current), route(SOURCE, RELAY, TARGET), context(),
                edge -> Optional.of(input(edge, 0, speed(edge.source().id()), speed(edge.target().id()))));
        while (!preparation.complete()) preparation.advance(32);
        assertTrue(preparation.result().isPresent());

        current.set(false);
        assertFalse(preparation.complete());
        assertThrows(IllegalStateException.class, preparation::result);
        current.set(true);
        assertThrows(IllegalStateException.class, preparation::result);
    }

    @Test
    void resolverFailureLatchesAndCannotResume() {
        var preparation = NexusTeleportRouteEdgePreparation.begin(
                projection(registry(false), new AtomicBoolean(true)), route(SOURCE, RELAY, TARGET), context(),
                edge -> { throw new IllegalArgumentException("broken saved input"); });

        assertThrows(IllegalArgumentException.class, () -> preparation.advance(1));
        assertThrows(IllegalStateException.class, () -> preparation.advance(1));
        assertThrows(IllegalStateException.class, preparation::result);
    }

    @Test
    void appliesInterfaceSpecializationOnceAfterSummingEdges() {
        var context = new NexusTeleportRouteEdgePreparation.RouteContext(
                TeleportInterfaceType.FILLED_MAP, false, true,
                new NexusTeleportQuoteCalculator.Resources(PLAYER, false, 20, 20, 20, 20));
        var preparation = NexusTeleportRouteEdgePreparation.begin(
                projection(registry(false), new AtomicBoolean(true)), route(SOURCE, RELAY, TARGET), context,
                edge -> Optional.of(new NexusTeleportRouteEdgePreparation.EdgeInput(
                        quote(100, true, 3), 0, speed(edge.source().id()), speed(edge.target().id()))));

        while (!preparation.complete()) preparation.advance(32);
        var prepared = preparation.result().orElseThrow();
        assertEquals(6, prepared.aggregate().foodCost());
        assertEquals(5, prepared.outcome().foodCost());
        assertEquals(5, prepared.score().foodCost());
        assertTrue(prepared.outcome().interfaceBonusActive());
    }

    @Test
    void rejectsRouteWhenAggregateCostExceedsSharedResources() {
        var context = new NexusTeleportRouteEdgePreparation.RouteContext(
                TeleportInterfaceType.COMPASS, false, false,
                new NexusTeleportQuoteCalculator.Resources(PLAYER, false, 0, 1, 5, 20));
        var preparation = NexusTeleportRouteEdgePreparation.begin(
                projection(registry(false), new AtomicBoolean(true)), route(SOURCE, RELAY, TARGET), context,
                edge -> Optional.of(new NexusTeleportRouteEdgePreparation.EdgeInput(
                        quote(100, true, 3), 0, 0, 0)));

        while (!preparation.complete()) preparation.advance(32);
        assertTrue(preparation.result().isEmpty());
    }

    private static NexusTeleportRouteProjectionService.Projection projection(
            NexusSpaceUnitSavedData registry, AtomicBoolean current) {
        var capture = registry.beginRecordSnapshot();
        while (!capture.complete()) capture.advance(8);
        var builder = NexusTeleportRouteProjectionService.beginProjection(
                capture.result(), PLAYER, SOURCE, TARGET, (player, owner) -> false, unit -> false, current::get);
        while (!builder.complete()) builder.advance(8);
        return builder.result();
    }

    private static NexusSpaceUnitSavedData registry(boolean withPrivateInterferer) {
        NexusSpaceUnitSavedData registry = new NexusSpaceUnitSavedData();
        registry.put(record(SOURCE, 0, SpaceUnitVisibility.PRIVATE, SpaceStructureSnapshot.GeometryState.EMPTY));
        registry.put(record(RELAY, 100, SpaceUnitVisibility.PUBLIC, SpaceStructureSnapshot.GeometryState.EMPTY));
        registry.put(record(TARGET, 200, SpaceUnitVisibility.PRIVATE, SpaceStructureSnapshot.GeometryState.EMPTY));
        if (withPrivateInterferer) {
            registry.put(record(id(4), 100, SpaceUnitVisibility.HIDDEN, new SpaceStructureSnapshot.GeometryState(
                    1, List.of(SpaceStructureSnapshot.GeometryState.pack(1, 0, 0, 8)))));
        }
        return registry;
    }

    private static NexusSpaceUnitRecord record(UUID id, int x, SpaceUnitVisibility visibility,
            SpaceStructureSnapshot.GeometryState geometry) {
        SpaceStructureSnapshot structure = new SpaceStructureSnapshot(1, 1, 1, 0, 1, 0, 2, 0,
                SpaceStructureSnapshot.MaterialState.EMPTY, geometry);
        return new NexusSpaceUnitRecord(id, SpaceUnitType.LODESTONE, Level.OVERWORLD, new BlockPos(x, 64, 0),
                id(91), "node", visibility, SpaceUnitStatus.ACTIVE, Set.of(), Set.of(), structure, 0, 0);
    }

    private static NexusTeleportRoute route(UUID... ids) {
        return NexusTeleportRoute.fromNodes(java.util.stream.IntStream.range(0, ids.length)
                .mapToObj(index -> new NexusTeleportRoute.Node(
                        ids[index], SpaceUnitType.LODESTONE, Level.OVERWORLD, new BlockPos(index * 100, 64, 0)))
                .toList());
    }

    private static NexusTeleportRouteEdgePreparation.EdgeInput input(
            NexusTeleportRoute.Edge edge, int resistance, int sourceSpeed, int targetSpeed) {
        int distance = (int) Math.round(Math.sqrt(edge.source().pos().distSqr(edge.target().pos())));
        return new NexusTeleportRouteEdgePreparation.EdgeInput(
                quote(distance, true), resistance, sourceSpeed, targetSpeed);
    }

    private static NexusTeleportRouteEdgePreparation.RouteContext context() {
        return new NexusTeleportRouteEdgePreparation.RouteContext(
                TeleportInterfaceType.COMPASS, false, false,
                new NexusTeleportQuoteCalculator.Resources(PLAYER, false, 20, 20, 20, 20));
    }

    private static NexusMapQuote quote(int distance, boolean canTeleport) {
        return quote(distance, canTeleport, 2);
    }

    private static NexusMapQuote quote(int distance, boolean canTeleport, int food) {
        return new NexusMapQuote(
                0.9D, 1, distance,
                food, food, 0, 0, food, 20,
                0, 20, 0, 0, 0, 0,
                60, 60, 3, 3,
                10, 10, 10,
                false, "message.test", canTeleport, canTeleport ? "" : "message.blocked");
    }

    private static int speed(UUID id) { return (int) id.getLeastSignificantBits() + 4; }

    private static UUID id(int value) { return new UUID(0L, value); }
}
