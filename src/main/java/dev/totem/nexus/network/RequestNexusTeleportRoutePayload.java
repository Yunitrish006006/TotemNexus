package dev.totem.nexus.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.Objects;
import java.util.UUID;

/** Requests a server-selected route for one currently visible map destination. */
public record RequestNexusTeleportRoutePayload(
        String sourceType,
        UUID sourceUnitId,
        UUID targetUnitId) implements CustomPacketPayload {
    public static final Type<RequestNexusTeleportRoutePayload> TYPE = new Type<>(
            Identifier.fromNamespaceAndPath("totem", "nexus/request_teleport_route_v1"));
    public static final StreamCodec<FriendlyByteBuf, RequestNexusTeleportRoutePayload> CODEC = StreamCodec.of(
            (buffer, payload) -> {
                buffer.writeUtf(payload.sourceType(), 32);
                buffer.writeUUID(payload.sourceUnitId());
                buffer.writeUUID(payload.targetUnitId());
            },
            buffer -> new RequestNexusTeleportRoutePayload(
                    buffer.readUtf(32), buffer.readUUID(), buffer.readUUID()));

    public RequestNexusTeleportRoutePayload {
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
