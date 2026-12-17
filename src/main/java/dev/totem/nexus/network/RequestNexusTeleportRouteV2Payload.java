package dev.totem.nexus.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.Objects;
import java.util.UUID;

/** Requests a server-selected route for one currently visible map destination. */
public record RequestNexusTeleportRouteV2Payload(
        UUID requestId,
        String sourceType,
        UUID sourceUnitId,
        UUID targetUnitId) implements CustomPacketPayload {
    public static final Type<RequestNexusTeleportRouteV2Payload> TYPE = new Type<>(
            Identifier.fromNamespaceAndPath("totem", "nexus/request_teleport_route_v2"));
    public static final StreamCodec<FriendlyByteBuf, RequestNexusTeleportRouteV2Payload> CODEC = StreamCodec.of(
            (buffer, payload) -> {
                buffer.writeUUID(payload.requestId());
                buffer.writeUtf(payload.sourceType(), 32);
                buffer.writeUUID(payload.sourceUnitId());
                buffer.writeUUID(payload.targetUnitId());
            },
            buffer -> new RequestNexusTeleportRouteV2Payload(
                    buffer.readUUID(), buffer.readUtf(32), buffer.readUUID(), buffer.readUUID()));

    public RequestNexusTeleportRouteV2Payload {
        Objects.requireNonNull(requestId, "Request ID cannot be null");
        sourceType = Objects.requireNonNull(sourceType, "Route source type cannot be null");
        Objects.requireNonNull(sourceUnitId, "Route source ID cannot be null");
        Objects.requireNonNull(targetUnitId, "Route target ID cannot be null");
        if (!("player".equals(sourceType) || "lodestone".equals(sourceType))) {
            throw new IllegalArgumentException("Unsupported route source type");
        }
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
