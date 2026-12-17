package dev.totem.nexus.network;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record NexusRefreshV2Payload(UUID requestId, Optional<SpaceUnitMapPayload> map) implements CustomPacketPayload {
    public NexusRefreshV2Payload { Objects.requireNonNull(requestId); Objects.requireNonNull(map); }
    public static final Type<NexusRefreshV2Payload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("totem", "nexus/refresh_quote_result_v2"));
    public static final StreamCodec<FriendlyByteBuf, NexusRefreshV2Payload> CODEC = StreamCodec.of(
            (b, p) -> { b.writeUUID(p.requestId); b.writeBoolean(p.map.isPresent()); p.map.ifPresent(map -> SpaceUnitMapPayload.CODEC.encode(b, map)); },
            b -> new NexusRefreshV2Payload(b.readUUID(), b.readBoolean() ? Optional.of(SpaceUnitMapPayload.CODEC.decode(b)) : Optional.empty()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
