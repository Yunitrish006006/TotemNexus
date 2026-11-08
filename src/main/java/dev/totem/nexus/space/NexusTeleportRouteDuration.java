package dev.totem.nexus.space;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** One-session duration assembled from every edge of an already selected route. */
record NexusTeleportRouteDuration(
        int fixedPreparationTicks,
        int finalTargetSurchargeTicks,
        int edgeTravelTicks,
        int stabilityPenaltyTicks,
        int interferenceTicks,
        int phaseSpeedTicks,
        int unadjustedTicks,
        int totalTicks) {
    static NexusTeleportRouteDuration calculate(
            NexusTeleportRoute route,
            List<EdgeTerms> edgeTerms,
            List<ArraySpeed> arraySpeeds) {
        Objects.requireNonNull(route, "Teleport route cannot be null");
        Objects.requireNonNull(edgeTerms, "Route edge terms cannot be null");
        Objects.requireNonNull(arraySpeeds, "Route array speeds cannot be null");
        if (edgeTerms.size() != route.edges().size()) {
            throw new IllegalArgumentException("Every route edge requires exactly one duration term");
        }

        int travel = 0;
        int stability = 0;
        int interference = 0;
        for (int index = 0; index < edgeTerms.size(); index++) {
            EdgeTerms terms = Objects.requireNonNull(edgeTerms.get(index), "Route edge term cannot be null");
            if (!terms.edge().equals(route.edges().get(index))) {
                throw new IllegalArgumentException("Route edge duration terms must retain route order");
            }
            travel = Math.addExact(travel, terms.edgeTravelTicks());
            stability = Math.addExact(stability, terms.stabilityPenaltyTicks());
            interference = Math.addExact(interference, terms.interferenceTicks());
        }

        Set<UUID> routeNodeIds = new HashSet<>();
        route.nodes().forEach(node -> routeNodeIds.add(node.id()));
        Map<UUID, Integer> uniqueSpeeds = new LinkedHashMap<>();
        for (ArraySpeed speed : arraySpeeds) {
            Objects.requireNonNull(speed, "Route array speed cannot be null");
            if (!routeNodeIds.contains(speed.arrayId())) {
                throw new IllegalArgumentException("Phase-speed contribution does not belong to the route");
            }
            Integer existing = uniqueSpeeds.putIfAbsent(speed.arrayId(), speed.phaseSpeedTicks());
            if (existing != null && existing != speed.phaseSpeedTicks()) {
                throw new IllegalArgumentException("Duplicate route array has conflicting phase speed");
            }
        }
        int phaseSpeed = 0;
        for (int speed : uniqueSpeeds.values()) {
            phaseSpeed = Math.addExact(phaseSpeed, speed);
        }

        int fixed = NexusTeleportDurationTerms.FIXED_PREPARATION_TICKS;
        int targetSurcharge = NexusTeleportDurationTerms.targetSurchargeTicks(route.nodes().getLast().type());
        int raw = Math.addExact(
                Math.addExact(Math.addExact(fixed, targetSurcharge), Math.addExact(travel, stability)),
                interference);
        int unadjusted = NexusTeleportDurationTerms.clamp(
                raw,
                NexusTeleportDurationTerms.MINIMUM_TOTAL_TICKS,
                NexusTeleportDurationTerms.MAXIMUM_TOTAL_TICKS);
        int total = NexusTeleportDurationTerms.clamp(
                Math.subtractExact(unadjusted, phaseSpeed),
                NexusTeleportDurationTerms.MINIMUM_TOTAL_TICKS,
                NexusTeleportDurationTerms.MAXIMUM_TOTAL_TICKS);
        return new NexusTeleportRouteDuration(
                fixed,
                targetSurcharge,
                travel,
                stability,
                interference,
                phaseSpeed,
                unadjusted,
                total);
    }

    record EdgeTerms(
            NexusTeleportRoute.Edge edge,
            int edgeTravelTicks,
            int stabilityPenaltyTicks,
            int interferenceTicks) {
        EdgeTerms {
            Objects.requireNonNull(edge, "Duration edge cannot be null");
            if (edgeTravelTicks < 0 || stabilityPenaltyTicks < 0 || interferenceTicks < 0) {
                throw new IllegalArgumentException("Route edge duration terms cannot be negative");
            }
        }
    }

    record ArraySpeed(UUID arrayId, int phaseSpeedTicks) {
        ArraySpeed {
            Objects.requireNonNull(arrayId, "Phase-speed array ID cannot be null");
        }
    }
}
