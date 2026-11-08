package dev.totem.nexus.space;

import java.util.Objects;

/** Immutable aggregate quote bound to an ordered route and its server fingerprint. */
public record NexusTeleportRouteQuote(
        NexusTeleportRoute route,
        NexusMapQuote aggregateQuote,
        NexusTeleportRouteFingerprint fingerprint) {
    public NexusTeleportRouteQuote {
        Objects.requireNonNull(route, "Quoted route cannot be null");
        Objects.requireNonNull(aggregateQuote, "Aggregate route quote cannot be null");
        Objects.requireNonNull(fingerprint, "Route fingerprint cannot be null");
    }
}
