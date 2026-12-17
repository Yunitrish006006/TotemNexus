package dev.totem.nexus.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.Objects;
import java.util.UUID;

/** Delivers one privacy-bounded route summary without replacing the map's destination page. */
public record NexusTeleportRouteV2Payload(
        UUID requestId,
        String sourceType,
        UUID sourceUnitId,
        UUID targetUnitId,
        NexusTeleportRouteSummary summary) implements CustomPacketPayload {
    public static final Type<NexusTeleportRouteV2Payload> TYPE = new Type<>(
            Identifier.fromNamespaceAndPath("totem", "nexus/teleport_route_v2"));
    public static final StreamCodec<FriendlyByteBuf, NexusTeleportRouteV2Payload> CODEC = StreamCodec.of(
            (buffer, payload) -> {
                buffer.writeUUID(payload.requestId());
                buffer.writeUtf(payload.sourceType(), 32);
                buffer.writeUUID(payload.sourceUnitId());
                buffer.writeUUID(payload.targetUnitId());
                NexusTeleportRouteSummary.CODEC.encode(buffer, payload.summary());
            },
            buffer -> new NexusTeleportRouteV2Payload(
                    buffer.readUUID(), buffer.readUtf(32), buffer.readUUID(), buffer.readUUID(),
                    NexusTeleportRouteSummary.CODEC.decode(buffer)));

    public NexusTeleportRouteV2Payload {
        Objects.requireNonNull(requestId, "Request ID cannot be null");
        sourceType = Objects.requireNonNull(sourceType, "Route source type cannot be null");
        Objects.requireNonNull(sourceUnitId, "Route source ID cannot be null");
        Objects.requireNonNull(targetUnitId, "Route target ID cannot be null");
        Objects.requireNonNull(summary, "Route summary cannot be null");
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
