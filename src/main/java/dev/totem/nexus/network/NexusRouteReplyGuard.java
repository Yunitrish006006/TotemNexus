package dev.totem.nexus.network;

import java.util.UUID;

/** Per-screen correlation; a reply can consume a pending request only once. */
public final class NexusRouteReplyGuard {
    private UUID requestId;
    private UUID targetId;

    public void begin(UUID requestId, UUID targetId) {
        this.requestId = java.util.Objects.requireNonNull(requestId);
        this.targetId = java.util.Objects.requireNonNull(targetId);
    }

    public void clear() { requestId = null; targetId = null; }

    public boolean consume(UUID requestId, UUID targetId) {
        if (this.requestId == null || !this.requestId.equals(requestId) || !this.targetId.equals(targetId)) return false;
        clear();
        return true;
    }
}
