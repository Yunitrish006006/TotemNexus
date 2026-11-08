package dev.totem.nexus.space;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/** Thread-confined server store for quoted and accepted route identities. */
final class NexusTeleportRouteSessionStore {
    private final Map<UUID, PendingQuote> pendingByPlayer = new HashMap<>();
    private final Map<UUID, AcceptedSession> acceptedByPlayer = new HashMap<>();

    PendingQuote publish(
            UUID playerId,
            UUID requestedTargetId,
            NexusTeleportRouteFingerprint.Binding binding) {
        Objects.requireNonNull(playerId, "Route player cannot be null");
        Objects.requireNonNull(requestedTargetId, "Requested route target cannot be null");
        Objects.requireNonNull(binding, "Route binding cannot be null");
        UUID routeTarget = binding.route().nodes().get(binding.route().nodes().size() - 1).id();
        if (!routeTarget.equals(requestedTargetId)) {
            throw new IllegalArgumentException("Requested target must match the server route target");
        }
        PendingQuote pending = new PendingQuote(
                playerId,
                requestedTargetId,
                binding,
                NexusTeleportRouteFingerprint.generate(binding));
        acceptedByPlayer.remove(playerId);
        pendingByPlayer.put(playerId, pending);
        return pending;
    }

    Acceptance accept(
            UUID playerId,
            UUID requestedTargetId,
            NexusTeleportRouteFingerprint submittedFingerprint,
            long gameTime,
            Supplier<NexusTeleportRouteFingerprint.Binding> currentBinding) {
        Objects.requireNonNull(playerId, "Route player cannot be null");
        Objects.requireNonNull(requestedTargetId, "Requested route target cannot be null");
        Objects.requireNonNull(submittedFingerprint, "Submitted route fingerprint cannot be null");
        Objects.requireNonNull(currentBinding, "Current route binding supplier cannot be null");

        PendingQuote pending = pendingByPlayer.remove(playerId);
        if (pending == null) {
            return Acceptance.rejected(Status.NO_QUOTE);
        }
        if (!pending.requestedTargetId().equals(requestedTargetId)
                || !pending.fingerprint().securelyEquals(submittedFingerprint)) {
            return Acceptance.rejected(Status.FORGED);
        }
        if (gameTime > pending.binding().expiresAtGameTime()) {
            return Acceptance.rejected(Status.STALE);
        }
        NexusTeleportRouteFingerprint.Binding current = Objects.requireNonNull(
                currentBinding.get(), "Current route binding cannot be null");
        NexusTeleportRouteFingerprint currentFingerprint = NexusTeleportRouteFingerprint.generate(current);
        if (!pending.fingerprint().securelyEquals(currentFingerprint)) {
            return Acceptance.rejected(Status.REFRESH_REQUIRED);
        }

        AcceptedSession accepted = new AcceptedSession(
                playerId, requestedTargetId, current, currentFingerprint);
        acceptedByPlayer.put(playerId, accepted);
        return Acceptance.accepted(accepted);
    }

    Status revalidate(
            UUID playerId,
            long gameTime,
            Supplier<NexusTeleportRouteFingerprint.Binding> currentBinding) {
        Objects.requireNonNull(playerId, "Route player cannot be null");
        Objects.requireNonNull(currentBinding, "Current route binding supplier cannot be null");
        AcceptedSession accepted = acceptedByPlayer.get(playerId);
        if (accepted == null) {
            return Status.NO_SESSION;
        }
        if (gameTime > accepted.binding().expiresAtGameTime()) {
            acceptedByPlayer.remove(playerId);
            return Status.STALE;
        }
        NexusTeleportRouteFingerprint.Binding current = Objects.requireNonNull(
                currentBinding.get(), "Current route binding cannot be null");
        if (!accepted.fingerprint().securelyEquals(NexusTeleportRouteFingerprint.generate(current))) {
            acceptedByPlayer.remove(playerId);
            return Status.REFRESH_REQUIRED;
        }
        return Status.VALID;
    }

    Optional<AcceptedSession> accepted(UUID playerId) {
        return Optional.ofNullable(acceptedByPlayer.get(playerId));
    }

    void cancel(UUID playerId) {
        pendingByPlayer.remove(playerId);
        acceptedByPlayer.remove(playerId);
    }

    void clear() {
        pendingByPlayer.clear();
        acceptedByPlayer.clear();
    }

    enum Status {
        ACCEPTED,
        VALID,
        NO_QUOTE,
        NO_SESSION,
        FORGED,
        STALE,
        REFRESH_REQUIRED
    }

    record PendingQuote(
            UUID playerId,
            UUID requestedTargetId,
            NexusTeleportRouteFingerprint.Binding binding,
            NexusTeleportRouteFingerprint fingerprint) {
    }

    record AcceptedSession(
            UUID playerId,
            UUID requestedTargetId,
            NexusTeleportRouteFingerprint.Binding binding,
            NexusTeleportRouteFingerprint fingerprint) {
    }

    record Acceptance(Status status, Optional<AcceptedSession> session) {
        private static Acceptance accepted(AcceptedSession session) {
            return new Acceptance(Status.ACCEPTED, Optional.of(session));
        }

        private static Acceptance rejected(Status status) {
            return new Acceptance(status, Optional.empty());
        }
    }
}
