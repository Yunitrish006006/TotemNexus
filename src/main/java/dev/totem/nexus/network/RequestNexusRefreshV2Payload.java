package dev.totem.nexus.network;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Correlation does not grant permission to refresh the source or target. */
public record RequestNexusRefreshV2Payload(UUID requestId, String sourceType, UUID sourceId, UUID targetId) implements CustomPacketPayload {
    public RequestNexusRefreshV2Payload {
        Objects.requireNonNull(requestId); Objects.requireNonNull(sourceId); Objects.requireNonNull(targetId);
        if (!("player".equals(sourceType) || "lodestone".equals(sourceType))) throw new IllegalArgumentException("Invalid source");
    }
    public static final Type<RequestNexusRefreshV2Payload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("totem", "nexus/refresh_quote_v2"));
    public static final StreamCodec<FriendlyByteBuf, RequestNexusRefreshV2Payload> CODEC = StreamCodec.of(
            (b, p) -> { b.writeUUID(p.requestId); b.writeUtf(p.sourceType, 32); b.writeUUID(p.sourceId); b.writeUUID(p.targetId); },
            b -> new RequestNexusRefreshV2Payload(b.readUUID(), b.readUtf(32), b.readUUID(), b.readUUID()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
