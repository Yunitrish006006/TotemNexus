package dev.totem.nexus.network;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class AcceptNexusTeleportRoutePayloadTest {
    @Test
    void codecRoundTripsOnlyTargetAndOpaqueFingerprint() {
        var payload = new AcceptNexusTeleportRoutePayload(
                UUID.fromString("1ba737ef-0ee9-4eb1-97d6-30c62887dd61"),
                "5c23c614ea3c0a086634addb95b5696d67362dca39b6cdbfb24a47456b170bca");
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            AcceptNexusTeleportRoutePayload.CODEC.encode(buffer, payload);
            assertEquals(payload, AcceptNexusTeleportRoutePayload.CODEC.decode(buffer));
        } finally {
            buffer.release();
        }

        assertEquals(
                java.util.List.of("targetUnitId", "routeFingerprint"),
                Arrays.stream(AcceptNexusTeleportRoutePayload.class.getRecordComponents())
                        .map(java.lang.reflect.RecordComponent::getName)
                        .toList());
    }
}
