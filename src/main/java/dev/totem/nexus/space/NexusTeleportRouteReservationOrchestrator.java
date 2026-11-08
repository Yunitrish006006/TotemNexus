package dev.totem.nexus.space;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Coordinates all unique route-array reservations with start-publication rollback. */
final class NexusTeleportRouteReservationOrchestrator {
    private NexusTeleportRouteReservationOrchestrator() {
    }

    static boolean start(
            TeleportRouteReservationStore store,
            UUID reservationId,
            NexusTeleportRoute route,
            EndpointResolver endpointResolver,
            long gameTime,
            BooleanSupplier publishStart) {
        Objects.requireNonNull(store, "Reservation store cannot be null");
        Objects.requireNonNull(reservationId, "Reservation ID cannot be null");
        Objects.requireNonNull(route, "Teleport route cannot be null");
        Objects.requireNonNull(endpointResolver, "Endpoint resolver cannot be null");
        Objects.requireNonNull(publishStart, "Start publisher cannot be null");

        Optional<List<TeleportRouteReservationStore.Endpoint>> endpoints =
                resolveUniqueEndpoints(route, endpointResolver);
        if (endpoints.isEmpty()) {
            return false;
        }
        boolean reserved = endpoints.get().isEmpty()
                || store.reserve(reservationId, endpoints.get(), gameTime);
        if (!reserved) {
            return false;
        }

        boolean published = false;
        try {
            published = publishStart.getAsBoolean();
            return published;
        } finally {
            if (!published && !endpoints.get().isEmpty()) {
                store.release(reservationId);
            }
        }
    }

    static boolean complete(
            TeleportRouteReservationStore store,
            UUID reservationId,
            long gameTime) {
        Objects.requireNonNull(store, "Reservation store cannot be null");
        Objects.requireNonNull(reservationId, "Reservation ID cannot be null");
        return store.scheduleRecovery(reservationId, gameTime);
    }

    static boolean cancel(TeleportRouteReservationStore store, UUID reservationId) {
        Objects.requireNonNull(store, "Reservation store cannot be null");
        Objects.requireNonNull(reservationId, "Reservation ID cannot be null");
        return store.release(reservationId);
    }

    private static Optional<List<TeleportRouteReservationStore.Endpoint>> resolveUniqueEndpoints(
            NexusTeleportRoute route,
            EndpointResolver endpointResolver) {
        Set<UUID> seen = new LinkedHashSet<>();
        List<TeleportRouteReservationStore.Endpoint> endpoints = new ArrayList<>();
        for (NexusTeleportRoute.Node node : route.nodes()) {
            if (node.type() != SpaceUnitType.LODESTONE || !seen.add(node.id())) {
                continue;
            }
            Optional<TeleportRouteReservationStore.Endpoint> endpoint = Objects.requireNonNull(
                    endpointResolver.resolve(node), "Endpoint resolver result cannot be null");
            if (endpoint.isEmpty() || !endpoint.get().unitId().equals(node.id())) {
                return Optional.empty();
            }
            endpoints.add(endpoint.get());
        }
        return Optional.of(List.copyOf(endpoints));
    }

    @FunctionalInterface
    interface EndpointResolver {
        Optional<TeleportRouteReservationStore.Endpoint> resolve(NexusTeleportRoute.Node node);
    }
}
