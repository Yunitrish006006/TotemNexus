package dev.totem.nexus.space;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Owns the bounded endpoint tickets for accepted server-authored routes. */
final class NexusTeleportRouteEndpointLoadManager {
    static final int MAX_ENDPOINT_TICKETS = NexusTeleportRoute.MAX_RELAYS + 1;

    private final Map<UUID, ActiveLoad> activeByPlayer = new HashMap<>();

    AcquireStatus acquireAccepted(
            NexusTeleportRouteSessionStore.AcceptedSession accepted,
            long gameTime,
            TicketFactory factory) {
        Objects.requireNonNull(accepted, "Accepted route session cannot be null");
        Objects.requireNonNull(factory, "Route ticket factory cannot be null");
        if (activeByPlayer.containsKey(accepted.playerId())) {
            return AcquireStatus.ALREADY_ACTIVE;
        }
        if (gameTime > accepted.binding().expiresAtGameTime()) {
            return AcquireStatus.EXPIRED;
        }

        NexusTeleportRoute route = accepted.binding().route();
        NexusTeleportRoute.Node finalTarget = route.nodes().get(route.nodes().size() - 1);
        if (!finalTarget.id().equals(accepted.requestedTargetId())) {
            throw new IllegalArgumentException("Accepted route target does not match its final endpoint");
        }
        List<NexusTeleportRoute.Node> endpoints = route.nodes().subList(1, route.nodes().size());
        if (endpoints.size() > MAX_ENDPOINT_TICKETS) {
            throw new IllegalArgumentException("Accepted route exceeds the endpoint ticket limit");
        }

        List<Ticket> tickets = new ArrayList<>(endpoints.size());
        try {
            for (NexusTeleportRoute.Node endpoint : endpoints) {
                Optional<Ticket> ticket = Objects.requireNonNull(
                        factory.acquire(endpoint, gameTime), "Route ticket result cannot be null");
                if (ticket.isEmpty()) {
                    closeAll(tickets);
                    return AcquireStatus.FAILED;
                }
                tickets.add(Objects.requireNonNull(ticket.get(), "Route ticket cannot be null"));
            }
        } catch (RuntimeException failure) {
            closeAll(tickets);
            return AcquireStatus.FAILED;
        }
        activeByPlayer.put(accepted.playerId(), new ActiveLoad(
                List.copyOf(tickets), accepted.binding().expiresAtGameTime()));
        return AcquireStatus.ACQUIRED;
    }

    PollStatus poll(UUID playerId, long gameTime) {
        ActiveLoad active = activeByPlayer.get(Objects.requireNonNull(playerId));
        if (active == null) return PollStatus.NONE;
        if (gameTime > active.deadline()) {
            release(playerId, ReleaseReason.TIMEOUT);
            return PollStatus.TIMED_OUT;
        }
        for (Ticket ticket : active.tickets()) {
            if (ticket.failed(gameTime)) {
                release(playerId, ReleaseReason.FAILURE);
                return PollStatus.FAILED;
            }
        }
        return active.tickets().stream().allMatch(Ticket::ready)
                ? PollStatus.READY
                : PollStatus.LOADING;
    }

    boolean release(UUID playerId, ReleaseReason reason) {
        Objects.requireNonNull(reason, "Route load release reason cannot be null");
        ActiveLoad active = activeByPlayer.remove(Objects.requireNonNull(playerId));
        if (active == null) return false;
        closeAll(active.tickets());
        return true;
    }

    void clearForServerStop() {
        activeByPlayer.values().forEach(active -> closeAll(active.tickets()));
        activeByPlayer.clear();
    }

    boolean hasActiveLoad(UUID playerId) {
        return activeByPlayer.containsKey(playerId);
    }

    int activeEndpointCount(UUID playerId) {
        ActiveLoad active = activeByPlayer.get(playerId);
        return active == null ? 0 : active.tickets().size();
    }

    static TicketFactory serverFactory(MinecraftServer server) {
        Objects.requireNonNull(server, "Minecraft server cannot be null");
        return (endpoint, gameTime) -> {
            ServerLevel level = server.getLevel(endpoint.dimension());
            return level == null
                    ? Optional.empty()
                    : Optional.of(new NexusEndpointLoad(level, endpoint.pos(), gameTime));
        };
    }

    private static void closeAll(List<? extends Ticket> tickets) {
        for (int index = tickets.size() - 1; index >= 0; index--) {
            tickets.get(index).close();
        }
    }

    enum AcquireStatus { ACQUIRED, ALREADY_ACTIVE, EXPIRED, FAILED }

    enum PollStatus { NONE, LOADING, READY, TIMED_OUT, FAILED }

    enum ReleaseReason { SUCCESS, CANCELLED, DISCONNECTED, TIMEOUT, FAILURE }

    @FunctionalInterface
    interface TicketFactory {
        Optional<Ticket> acquire(NexusTeleportRoute.Node endpoint, long gameTime);
    }

    interface Ticket extends AutoCloseable {
        boolean ready();

        boolean failed(long gameTime);

        @Override
        void close();
    }

    private record ActiveLoad(List<Ticket> tickets, long deadline) { }
}
