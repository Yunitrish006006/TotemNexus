package dev.totem.nexus.network;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

final class NexusRouteReplyGuardTest {
    @Test void rejectsLateCrossScreenOutOfOrderAndReplayedReplies() {
        UUID target = UUID.randomUUID(), other = UUID.randomUUID();
        UUID old = UUID.randomUUID(), current = UUID.randomUUID();
        NexusRouteReplyGuard closed = new NexusRouteReplyGuard();
        closed.begin(old, target);
        closed.clear();
        NexusRouteReplyGuard reopened = new NexusRouteReplyGuard();
        reopened.begin(current, target);
        assertFalse(reopened.consume(old, target));
        assertFalse(reopened.consume(current, other));
        assertFalse(closed.consume(old, target));
        assertTrue(reopened.consume(current, target));
        assertFalse(reopened.consume(current, target));
        reopened.begin(old, target);
        reopened.begin(current, target);
        assertFalse(reopened.consume(old, target));
        assertTrue(reopened.consume(current, target));
    }

    @Test void refreshV2RoundTripsRequestAndExplicitFailure() {
        UUID token = UUID.randomUUID(), source = UUID.randomUUID(), target = UUID.randomUUID();
        var request = new RequestNexusRefreshV2Payload(token, "player", source, target);
        var failure = new NexusRefreshV2Payload(token, java.util.Optional.empty());
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            RequestNexusRefreshV2Payload.CODEC.encode(buf, request);
            assertEquals(request, RequestNexusRefreshV2Payload.CODEC.decode(buf));
            NexusRefreshV2Payload.CODEC.encode(buf, failure);
            assertEquals(failure, NexusRefreshV2Payload.CODEC.decode(buf));
        } finally { buf.release(); }
    }

    @Test void v2WireRoundTripsTokenForSuccessAndFailure() {
        UUID token = UUID.randomUUID(), source = UUID.randomUUID(), target = UUID.randomUUID();
        var request = new RequestNexusTeleportRouteV2Payload(token, "player", source, target);
        var response = new NexusTeleportRouteV2Payload(token, "player", source, target, NexusTeleportRouteSummary.UNAVAILABLE);
        var available = new NexusTeleportRouteV2Payload(token, "player", source, target,
                new NexusTeleportRouteSummary(true, java.util.List.of(), 100, 90, 1, 2, 0, 0, 0, 0.9D, "fingerprint"));
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            RequestNexusTeleportRouteV2Payload.CODEC.encode(buf, request);
            assertEquals(request, RequestNexusTeleportRouteV2Payload.CODEC.decode(buf));
            NexusTeleportRouteV2Payload.CODEC.encode(buf, response);
            assertEquals(response, NexusTeleportRouteV2Payload.CODEC.decode(buf));
            NexusTeleportRouteV2Payload.CODEC.encode(buf, available);
            assertEquals(available, NexusTeleportRouteV2Payload.CODEC.decode(buf));
        } finally { buf.release(); }
    }
}
