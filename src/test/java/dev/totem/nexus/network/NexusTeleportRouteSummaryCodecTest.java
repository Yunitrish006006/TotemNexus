package dev.totem.nexus.network;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class NexusTeleportRouteSummaryCodecTest {
    @Test
    void maximalAuthorizedSummaryRoundTripsWithinPacketBudget() {
        NexusTeleportRouteSummary summary = maximalSummary();
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            NexusTeleportRouteSummary.CODEC.encode(buffer, summary);
            assertTrue(buffer.readableBytes() <= NexusTeleportRouteSummary.MAX_ENCODED_BYTES);
            assertEquals(summary, NexusTeleportRouteSummary.CODEC.decode(buffer));
        } finally {
            buffer.release();
        }
    }

    @Test
    void mapPayloadCarriesOnlySummariesForAuthorizedTargets() {
        UUID target = UUID.randomUUID();
        SpaceUnitMapPayload.Entry entry = entry(target);
        SpaceUnitMapPayload payload = new SpaceUnitMapPayload(
                UUID.randomUUID(), "lodestone", "Source", "minecraft:overworld",
                0, 64, 0, dev.totem.nexus.space.TeleportInterfaceType.COMPASS, -1,
                List.of(entry), SpaceUnitMapPayload.MaterialSummary.EMPTY,
                List.of(new SpaceUnitMapPayload.TargetRoute(target, maximalSummary())));
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            SpaceUnitMapPayload.CODEC.encode(buffer, payload);
            assertEquals(payload, SpaceUnitMapPayload.CODEC.decode(buffer));
        } finally {
            buffer.release();
        }

        assertThrows(IllegalArgumentException.class, () -> new SpaceUnitMapPayload(
                UUID.randomUUID(), "lodestone", "Source", "minecraft:overworld",
                0, 64, 0, dev.totem.nexus.space.TeleportInterfaceType.COMPASS, -1,
                List.of(entry), SpaceUnitMapPayload.MaterialSummary.EMPTY,
                List.of(new SpaceUnitMapPayload.TargetRoute(UUID.randomUUID(), maximalSummary()))));
    }

    @Test
    void rejectsTooManyRelaysAndMalformedRelayCount() {
        List<NexusTeleportRouteSummary.Relay> excessive = IntStream.rangeClosed(
                        0, NexusTeleportRouteSummary.MAX_RELAYS)
                .mapToObj(index -> new NexusTeleportRouteSummary.Relay(
                        UUID.randomUUID(), "Relay " + index))
                .toList();
        assertThrows(IllegalArgumentException.class, () -> summary(excessive));

        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buffer.writeInt(NexusTeleportRouteSummary.FORMAT_VERSION);
            buffer.writeBoolean(true);
            buffer.writeInt(NexusTeleportRouteSummary.MAX_RELAYS + 1);
            assertThrows(DecoderException.class,
                    () -> NexusTeleportRouteSummary.CODEC.decode(buffer));
        } finally {
            buffer.release();
        }
    }

    @Test
    void rejectsOversizedOrInconsistentSemanticFields() {
        assertThrows(IllegalArgumentException.class, () -> new NexusTeleportRouteSummary.Relay(
                UUID.randomUUID(), "x".repeat(NexusTeleportRouteSummary.MAX_RELAY_NAME_LENGTH + 1)));
        assertThrows(IllegalArgumentException.class, () -> new NexusTeleportRouteSummary(
                true, List.of(), 100, 101, 0, 0, 0, 0, 0, 1.0D, "fingerprint"));
        assertThrows(IllegalArgumentException.class, () -> new NexusTeleportRouteSummary(
                true, List.of(), 100, 90,
                NexusTeleportRouteSummary.MAX_AGGREGATE_INTERFERENCE_TICKS + 1,
                0, 0, 0, 0, 1.0D, "fingerprint"));
        assertThrows(IllegalArgumentException.class, () -> new NexusTeleportRouteSummary(
                true, List.of(), 100, 90, 0, 0, 0, 0, 0, 1.0D,
                "f".repeat(NexusTeleportRouteSummary.MAX_FINGERPRINT_LENGTH + 1)));
    }

    @Test
    void semanticRecordsContainNoPrivateGeometryOrInterfererFields() {
        List<String> summaryFields = Arrays.stream(NexusTeleportRouteSummary.class.getRecordComponents())
                .map(RecordComponent::getName).toList();
        assertEquals(List.of(
                "available", "relays", "directDurationTicks", "selectedDurationTicks",
                "aggregateInterferenceTicks", "foodCost", "amethystShards",
                "damageChancePercent", "worstHorizontalDeviation", "weakestStability",
                "fingerprint"), summaryFields);
        assertEquals(List.of("id", "name"),
                Arrays.stream(NexusTeleportRouteSummary.Relay.class.getRecordComponents())
                        .map(RecordComponent::getName).toList());
        assertFalse(summaryFields.stream().anyMatch(name ->
                name.contains("position") || name.contains("dimension")
                        || name.contains("geometry") || name.contains("interferer")));
    }

    private static NexusTeleportRouteSummary maximalSummary() {
        return new NexusTeleportRouteSummary(
                true,
                IntStream.range(0, NexusTeleportRouteSummary.MAX_RELAYS)
                        .mapToObj(index -> new NexusTeleportRouteSummary.Relay(
                                UUID.randomUUID(), "R".repeat(NexusTeleportRouteSummary.MAX_RELAY_NAME_LENGTH)))
                        .toList(),
                NexusTeleportRouteSummary.MAX_DURATION_TICKS,
                NexusTeleportRouteSummary.MAX_DURATION_TICKS,
                NexusTeleportRouteSummary.MAX_AGGREGATE_INTERFERENCE_TICKS,
                NexusTeleportRouteSummary.MAX_AGGREGATE_FOOD_COST,
                NexusTeleportRouteSummary.MAX_AGGREGATE_AMETHYST_SHARDS,
                60,
                dev.totem.nexus.space.TeleportInterfaceQuotePolicy.MAX_DEVIATION,
                1.0D,
                "f".repeat(NexusTeleportRouteSummary.MAX_FINGERPRINT_LENGTH));
    }

    private static NexusTeleportRouteSummary summary(List<NexusTeleportRouteSummary.Relay> relays) {
        return new NexusTeleportRouteSummary(
                true, relays, 100, 90, 20, 4, 2, 10, 8, 0.8D, "fingerprint");
    }

    private static SpaceUnitMapPayload.Entry entry(UUID id) {
        return new SpaceUnitMapPayload.Entry(
                id, "lodestone", "Target", "public", false, "minecraft:overworld",
                0, 64, 0, 1.0D, 1, 10,
                0, 0, 0, 20, 0, 0, 60, 0, 0, 0,
                false, "message.totem.space_unit.interface_bonus.compass",
                false, false, false, 0, 0, true, "");
    }
}
