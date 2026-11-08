package dev.totem.nexus.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.Objects;
import java.util.UUID;

/** Minimal acceptance request; route order, prices, duration and risks remain server-owned. */
public record AcceptNexusTeleportRoutePayload(UUID targetUnitId, String routeFingerprint)
        implements CustomPacketPayload {
    public static final int MAX_FINGERPRINT_LENGTH = 128;
    public static final Type<AcceptNexusTeleportRoutePayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath("totem", "nexus/accept_teleport_route"));
    public static final StreamCodec<FriendlyByteBuf, AcceptNexusTeleportRoutePayload> CODEC =
            StreamCodec.of(
                    (buffer, payload) -> {
                        buffer.writeUUID(payload.targetUnitId());
                        buffer.writeUtf(payload.routeFingerprint(), MAX_FINGERPRINT_LENGTH);
                    },
                    buffer -> new AcceptNexusTeleportRoutePayload(
                            buffer.readUUID(),
                            buffer.readUtf(MAX_FINGERPRINT_LENGTH)));

    public AcceptNexusTeleportRoutePayload {
        Objects.requireNonNull(targetUnitId, "Accepted route target cannot be null");
        routeFingerprint = Objects.requireNonNull(routeFingerprint, "Route fingerprint cannot be null");
        if (routeFingerprint.isBlank() || routeFingerprint.length() > MAX_FINGERPRINT_LENGTH) {
            throw new IllegalArgumentException("Route fingerprint must contain 1 to 128 characters");
        }
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
