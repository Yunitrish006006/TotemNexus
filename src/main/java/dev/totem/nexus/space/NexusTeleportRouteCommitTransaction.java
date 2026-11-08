package dev.totem.nexus.space;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Commits one accepted route without exposing relay or aggregate authority to the client. */
final class NexusTeleportRouteCommitTransaction {
    private NexusTeleportRouteCommitTransaction() {
    }

    static Result commit(
            NexusTeleportRouteSessionStore.AcceptedSession accepted,
            long gameTime,
            TeleportRouteReservationStore reservations,
            NexusTeleportRouteEndpointLoadManager endpointLoads,
            Payment payment,
            BooleanSupplier finalLanding,
            SuccessfulRouteEffects successfulEffects,
            AuditSink auditSink) {
        Objects.requireNonNull(accepted, "Accepted route session cannot be null");
        Objects.requireNonNull(reservations, "Route reservations cannot be null");
        Objects.requireNonNull(endpointLoads, "Route endpoint loads cannot be null");
        Objects.requireNonNull(payment, "Route payment cannot be null");
        Objects.requireNonNull(finalLanding, "Final landing action cannot be null");
        Objects.requireNonNull(successfulEffects, "Successful route effects cannot be null");
        Objects.requireNonNull(auditSink, "Route audit sink cannot be null");

        UUID playerId = accepted.playerId();
        Cost cost = new Cost(
                accepted.binding().foodCost(),
                accepted.binding().amethystShards());
        if (!reservations.contains(playerId)) {
            endpointLoads.release(playerId,
                    NexusTeleportRouteEndpointLoadManager.ReleaseReason.FAILURE);
            return Result.INVALID_RESERVATION;
        }

        boolean debited = false;
        boolean landed = false;
        try {
            debited = payment.deduct(cost);
            if (!debited) {
                payment.rollback();
                NexusTeleportRouteReservationOrchestrator.cancel(reservations, playerId);
                return Result.PAYMENT_FAILED;
            }
            if (!finalLanding.getAsBoolean()) {
                payment.rollback();
                debited = false;
                NexusTeleportRouteReservationOrchestrator.cancel(reservations, playerId);
                return Result.LANDING_FAILED;
            }
            landed = true;

            List<NexusTeleportRoute.Node> usedArrays = uniqueUsedArrays(accepted.binding().route());
            if (!NexusTeleportRouteReservationOrchestrator.complete(reservations, playerId, gameTime)) {
                throw new IllegalStateException("Accepted route lost its reservation during commit");
            }
            successfulEffects.apply(usedArrays);
            auditSink.publish(new Audit(
                    playerId,
                    accepted.requestedTargetId(),
                    usedArrays.stream().map(NexusTeleportRoute.Node::id).toList(),
                    cost,
                    accepted.binding().durationTicks(),
                    accepted.binding().route().relayCount()));
            return Result.SUCCESS;
        } catch (RuntimeException | Error failure) {
            if (!landed) {
                if (debited) payment.rollback();
                NexusTeleportRouteReservationOrchestrator.cancel(reservations, playerId);
            }
            throw failure;
        } finally {
            endpointLoads.release(playerId, landed
                    ? NexusTeleportRouteEndpointLoadManager.ReleaseReason.SUCCESS
                    : NexusTeleportRouteEndpointLoadManager.ReleaseReason.FAILURE);
        }
    }

    private static List<NexusTeleportRoute.Node> uniqueUsedArrays(NexusTeleportRoute route) {
        Set<UUID> seen = new LinkedHashSet<>();
        List<NexusTeleportRoute.Node> arrays = new ArrayList<>();
        for (NexusTeleportRoute.Node node : route.nodes()) {
            if (node.type() == SpaceUnitType.LODESTONE && seen.add(node.id())) {
                arrays.add(node);
            }
        }
        return List.copyOf(arrays);
    }

    enum Result { SUCCESS, INVALID_RESERVATION, PAYMENT_FAILED, LANDING_FAILED }

    record Cost(int food, int amethystShards) {
        Cost {
            if (food < 0 || amethystShards < 0) {
                throw new IllegalArgumentException("Route payment cannot be negative");
            }
        }
    }

    record Audit(
            UUID playerId,
            UUID targetId,
            List<UUID> usedArrayIds,
            Cost cost,
            int durationTicks,
            int relayCount) {
        Audit {
            Objects.requireNonNull(playerId);
            Objects.requireNonNull(targetId);
            usedArrayIds = List.copyOf(Objects.requireNonNull(usedArrayIds));
            Objects.requireNonNull(cost);
            if (durationTicks < 0 || relayCount < 0 || relayCount > NexusTeleportRoute.MAX_RELAYS) {
                throw new IllegalArgumentException("Route audit is outside bounded route limits");
            }
        }
    }

    interface Payment {
        boolean deduct(Cost cost);

        void rollback();
    }

    @FunctionalInterface
    interface SuccessfulRouteEffects {
        void apply(List<NexusTeleportRoute.Node> uniqueUsedArrays);
    }

    @FunctionalInterface
    interface AuditSink {
        void publish(Audit audit);
    }
}
