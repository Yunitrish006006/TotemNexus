package dev.totem.nexus.space;

import dev.totem.nexus.network.NexusTeleportRouteSummary;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/** Builds and submits one route quote exclusively from current server-owned state. */
final class NexusTeleportRouteQuoteAuthority {
    private NexusTeleportRouteQuoteAuthority() {
    }

    static boolean submit(ServerPlayer player, TeleportInterfaceContext interfaceContext, UUID targetId,
            Consumer<Optional<QuotedRoute>> completion) {
        return submit(player, interfaceContext, targetId, null, completion);
    }

    static boolean submit(
            ServerPlayer player,
            TeleportInterfaceContext interfaceContext,
            UUID targetId,
            UUID permittedReservationId,
            Consumer<Optional<QuotedRoute>> completion) {
        Objects.requireNonNull(completion, "Route quote completion cannot be null");
        if (player == null || interfaceContext == null || targetId == null
                || !interfaceContext.playerId().equals(player.getUUID())
                || interfaceContext.isExpired(player.level().getGameTime())
                || !interfaceContext.isStillHeldBy(player)) {
            return false;
        }
        long totalWorkBudget = remainingInterfaceWorkBudget(
                player.level().getGameTime(), interfaceContext.expiresGameTime());
        if (totalWorkBudget <= 0L) return false;

        NexusTeleportQuoteCalculator.Source source = NexusTeleportResolver.source(
                player, interfaceContext.sourceType(), interfaceContext.sourceId(), interfaceContext).orElse(null);
        NexusTeleportQuoteCalculator.Target target = NexusTeleportResolver.target(
                player, targetId, interfaceContext).orElse(null);
        if (source == null || target == null) return false;

        NexusTeleportRoute.Node sourceNode = sourceNode(source);
        NexusTeleportRoute.Node targetNode = targetNode(target);
        if (sourceNode.id().equals(targetNode.id())) return false;

        NexusSpaceUnitSavedData units = NexusSpaceUnitSavedData.loadCanonical(
                player.level().getServer().overworld().getDataStorage());
        NexusTeleportQuoteCalculator.Resources resources = NexusTeleportCost.resources(player);
        long reservationRevision = NexusSpaceUnitAuthority.routeReservationRevision();
        boolean targetOwnedByPlayer = player.getUUID().equals(target.ownerId());
        boolean mapCoversTarget = interfaceContext.interfaceType() == TeleportInterfaceType.FILLED_MAP
                && NexusMapRecordedCoverage.covers(
                        player, interfaceContext.mapId(), target.dimension(), target.pos());

        var routeContext = new NexusTeleportRouteEdgePreparation.RouteContext(
                interfaceContext.interfaceType(), targetOwnedByPlayer, mapCoversTarget, resources);
        var job = NexusTeleportRouteQuoteJob.beginAuthorized(
                units,
                player.getUUID(),
                sourceNode,
                targetNode,
                unit -> NexusInterfaceAccess.allows(player, interfaceContext, unit),
                unitId -> NexusSpaceUnitAuthority.isRouteEndpointBusy(
                        unitId, permittedReservationId),
                () -> baseInputsCurrent(
                        player, interfaceContext, source, target, reservationRevision),
                routeContext,
                edge -> resolveEdge(units, edge, sourceNode, source, targetNode, target, resources),
                totalWorkBudget);

        return NexusTeleportRouteJobManager.replace(player.getUUID(), job, result -> {
            Optional<QuotedRoute> current = result.filter(planned ->
                    baseInputsCurrent(player, interfaceContext, source, target, reservationRevision)
                            && resources.equals(NexusTeleportCost.resources(player))
                            && routeStillAuthorized(player, interfaceContext, units, planned.plan().route()))
                    .map(planned -> quotedRoute(
                            units, interfaceContext, planned));
            completion.accept(current);
        });
    }

    private static QuotedRoute quotedRoute(
            NexusSpaceUnitSavedData units,
            TeleportInterfaceContext interfaceContext,
            NexusTeleportRoutePlanningJob.PlannedRoute planned) {
        NexusTeleportRouteEdgePreparation.PreparedRoute prepared = planned.preparedRoute();
        NexusTeleportRouteEdgePreparation.RouteOutcome outcome = prepared.outcome();
        NexusTeleportRouteFingerprint.Binding binding = new NexusTeleportRouteFingerprint.Binding(
                prepared.route(),
                outcome.durationTicks(),
                outcome.foodCost(),
                outcome.saturationCost(),
                outcome.hungerCost(),
                outcome.foodPointsNeeded(),
                outcome.amethystShards(),
                prepared.duration().interferenceTicks(),
                outcome.damageChancePercent(),
                outcome.maxHorizontalDeviation(),
                outcome.structureWearChancePercent(),
                prepared.aggregate().weakestStability(),
                authorizationState(interfaceContext),
                "route-capacity:available",
                interfaceContext.expiresGameTime());
        NexusTeleportRouteFingerprint fingerprint = NexusTeleportRouteFingerprint.generate(binding);
        int selectedDuration = outcome.durationTicks();
        int directDuration = planned.directRoute()
                .map(route -> route.outcome().durationTicks())
                .orElse(selectedDuration);
        List<NexusTeleportRouteSummary.Relay> relays = new ArrayList<>();
        for (int index = 1; index < prepared.route().nodes().size() - 1; index++) {
            NexusTeleportRoute.Node node = prepared.route().nodes().get(index);
            NexusSpaceUnitRecord relay = units.get(node.id()).orElseThrow();
            relays.add(new NexusTeleportRouteSummary.Relay(node.id(), relay.name()));
        }
        NexusTeleportRouteSummary summary = new NexusTeleportRouteSummary(
                true,
                relays,
                directDuration,
                selectedDuration,
                prepared.duration().interferenceTicks(),
                outcome.foodCost(),
                outcome.amethystShards(),
                outcome.damageChancePercent(),
                outcome.maxHorizontalDeviation(),
                prepared.aggregate().weakestStability(),
                fingerprint.value());
        return new QuotedRoute(planned, binding, fingerprint, summary);
    }

    private static String authorizationState(TeleportInterfaceContext context) {
        return context.interfaceType().name() + ":" + context.sourceType() + ":" + context.sourceId()
                + ":" + (context.mapId() == null ? "none" : context.mapId().id());
    }

    static long remainingInterfaceWorkBudget(long gameTime, long expiresGameTime) {
        long remainingTicks = Math.max(0L, expiresGameTime - gameTime);
        long fairWorkPerTick = NexusTeleportRouteJobManager.GLOBAL_WORK_BUDGET
                / NexusTeleportRouteJobManager.MAX_ACTIVE_JOBS;
        return remainingTicks > Long.MAX_VALUE / fairWorkPerTick
                ? Long.MAX_VALUE
                : remainingTicks * fairWorkPerTick;
    }

    private static Optional<NexusTeleportRouteEdgePreparation.EdgeInput> resolveEdge(
            NexusSpaceUnitSavedData units,
            NexusTeleportRoute.Edge edge,
            NexusTeleportRoute.Node sourceNode,
            NexusTeleportQuoteCalculator.Source source,
            NexusTeleportRoute.Node targetNode,
            NexusTeleportQuoteCalculator.Target target,
            NexusTeleportQuoteCalculator.Resources resources) {
        NexusTeleportQuoteCalculator.Source edgeSource = edge.source().equals(sourceNode)
                ? source : sourceFromRecord(units, edge.source()).orElse(null);
        NexusTeleportQuoteCalculator.Target edgeTarget = edge.target().equals(targetNode)
                ? target : targetFromRecord(units, edge.target()).orElse(null);
        if (edgeSource == null || edgeTarget == null) return Optional.empty();

        NexusMapQuote quote = NexusTeleportQuoteCalculator.calculate(
                edgeSource, edgeTarget, TeleportInterfaceType.COMPASS, resources, false);
        int resistance = Math.addExact(
                edgeSource.materials().interferenceResistance(),
                edgeTarget.materials().interferenceResistance());
        return Optional.of(new NexusTeleportRouteEdgePreparation.EdgeInput(
                quote,
                resistance,
                edgeSource.materials().phaseSpeed(),
                edgeTarget.materials().phaseSpeed()));
    }

    private static Optional<NexusTeleportQuoteCalculator.Source> sourceFromRecord(
            NexusSpaceUnitSavedData units, NexusTeleportRoute.Node expected) {
        return activeMatchingRecord(units, expected).map(unit -> new NexusTeleportQuoteCalculator.Source(
                unit.id(), unit.type().id(), unit.dimension(), unit.pos(), unit.structure().resonance(),
                unit.structure().tier(), unit.structure().amethystCatalystBlocks(),
                unit.structure().materialAttributes()));
    }

    private static Optional<NexusTeleportQuoteCalculator.Target> targetFromRecord(
            NexusSpaceUnitSavedData units, NexusTeleportRoute.Node expected) {
        return activeMatchingRecord(units, expected).map(unit -> new NexusTeleportQuoteCalculator.Target(
                unit.id(), unit.type(), unit.dimension(), unit.pos(), unit.structure().resonance(),
                unit.structure().tier(), unit.structure().wear(), unit.isLodestoneAnchor(), unit.owner(),
                unit.structure().amethystCatalystBlocks(), unit.structure().materialAttributes()));
    }

    private static Optional<NexusSpaceUnitRecord> activeMatchingRecord(
            NexusSpaceUnitSavedData units, NexusTeleportRoute.Node expected) {
        return units.get(expected.id()).filter(unit ->
                unit.status() == SpaceUnitStatus.ACTIVE
                        && new NexusTeleportRoute.Node(
                                unit.id(), unit.type(), unit.dimension(), unit.pos()).equals(expected));
    }

    private static boolean baseInputsCurrent(
            ServerPlayer player,
            TeleportInterfaceContext interfaceContext,
            NexusTeleportQuoteCalculator.Source source,
            NexusTeleportQuoteCalculator.Target target,
            long reservationRevision) {
        if (player == null || player.isRemoved() || !player.isAlive()
                || interfaceContext.isExpired(player.level().getGameTime())
                || !interfaceContext.isStillHeldBy(player)
                || NexusSpaceUnitAuthority.currentInterfaceContext(player)
                        .filter(interfaceContext::equals).isEmpty()
                || NexusSpaceUnitAuthority.routeReservationRevision() != reservationRevision) {
            return false;
        }
        if ("player".equals(source.type())
                && (!source.dimension().equals(player.level().dimension())
                || !source.pos().equals(player.blockPosition()))) {
            return false;
        }
        if (target.type() != SpaceUnitType.PLAYER) return true;
        ServerPlayer currentTarget = player.level().getServer().getPlayerList().getPlayer(target.id());
        return currentTarget != null && currentTarget.isAlive() && !currentTarget.isRemoved()
                && target.dimension().equals(currentTarget.level().dimension())
                && target.pos().equals(currentTarget.blockPosition());
    }

    private static boolean routeStillAuthorized(
            ServerPlayer player,
            TeleportInterfaceContext interfaceContext,
            NexusSpaceUnitSavedData units,
            NexusTeleportRoute route) {
        if (NexusTeleportResolver.source(
                player, interfaceContext.sourceType(), interfaceContext.sourceId(), interfaceContext).isEmpty()) {
            return false;
        }
        if (NexusTeleportResolver.target(
                player, route.nodes().getLast().id(), interfaceContext).isEmpty()) {
            return false;
        }
        for (int index = 1; index < route.nodes().size() - 1; index++) {
            NexusSpaceUnitRecord relay = units.get(route.nodes().get(index).id()).orElse(null);
            if (relay == null || !relay.isLodestoneAnchor()
                    || !NexusInterfaceAccess.allows(player, interfaceContext, relay)) {
                return false;
            }
        }
        return true;
    }

    private static NexusTeleportRoute.Node sourceNode(NexusTeleportQuoteCalculator.Source source) {
        SpaceUnitType type = "player".equals(source.type()) ? SpaceUnitType.PLAYER : SpaceUnitType.LODESTONE;
        return new NexusTeleportRoute.Node(source.id(), type, source.dimension(), source.pos());
    }

    private static NexusTeleportRoute.Node targetNode(NexusTeleportQuoteCalculator.Target target) {
        return new NexusTeleportRoute.Node(target.id(), target.type(), target.dimension(), target.pos());
    }

    record QuotedRoute(
            NexusTeleportRoutePlanningJob.PlannedRoute planned,
            NexusTeleportRouteFingerprint.Binding binding,
            NexusTeleportRouteFingerprint fingerprint,
            NexusTeleportRouteSummary summary) {
        QuotedRoute {
            Objects.requireNonNull(planned, "Planned route cannot be null");
            Objects.requireNonNull(binding, "Route binding cannot be null");
            Objects.requireNonNull(fingerprint, "Route fingerprint cannot be null");
            Objects.requireNonNull(summary, "Route summary cannot be null");
            if (!fingerprint.value().equals(summary.fingerprint())) {
                throw new IllegalArgumentException("Route summary fingerprint does not match its binding");
            }
        }
    }
}
