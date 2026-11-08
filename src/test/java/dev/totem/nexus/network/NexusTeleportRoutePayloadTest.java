package dev.totem.nexus.network;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class NexusTeleportRoutePayloadTest {
    private static final UUID SOURCE = new UUID(0L, 1L);
    private static final UUID TARGET = new UUID(0L, 2L);

    @Test
    void requestRoundTripsOnlySelectedSourceAndTarget() {
        roundTrip(
                new RequestNexusTeleportRoutePayload("lodestone", SOURCE, TARGET),
                RequestNexusTeleportRoutePayload.CODEC);
    }

    @Test
    void responseRoundTripsAvailableAndFailClosedSummaries() {
        NexusTeleportRouteSummary available = new NexusTeleportRouteSummary(
                true,
                List.of(new NexusTeleportRouteSummary.Relay(new UUID(0L, 3L), "Relay")),
                120, 90, 20, 4, 2, 10, 3, 0.8D, "fingerprint");
        roundTrip(new NexusTeleportRoutePayload("lodestone", SOURCE, TARGET, available),
                NexusTeleportRoutePayload.CODEC);
        roundTrip(new NexusTeleportRoutePayload(
                        "lodestone", SOURCE, TARGET, NexusTeleportRouteSummary.UNAVAILABLE),
                NexusTeleportRoutePayload.CODEC);
    }

    private static <T> void roundTrip(
            T payload, net.minecraft.network.codec.StreamCodec<FriendlyByteBuf, T> codec) {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            codec.encode(buffer, payload);
            assertEquals(payload, codec.decode(buffer));
        } finally {
            buffer.release();
        }
    }
}
