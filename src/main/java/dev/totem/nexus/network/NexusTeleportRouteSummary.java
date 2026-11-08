package dev.totem.nexus.network;

import dev.totem.nexus.space.NexusTeleportRoute;
import dev.totem.nexus.space.TeleportInterfaceQuotePolicy;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Privacy-bounded client semantics for one server-selected teleport route. */
public record NexusTeleportRouteSummary(
        boolean available,
        List<Relay> relays,
        int directDurationTicks,
        int selectedDurationTicks,
        int aggregateInterferenceTicks,
        int foodCost,
        int amethystShards,
        int damageChancePercent,
        int worstHorizontalDeviation,
        double weakestStability,
        String fingerprint) {
    public static final int FORMAT_VERSION = 1;
    public static final int MAX_RELAYS = NexusTeleportRoute.MAX_RELAYS;
    public static final int MAX_RELAY_NAME_LENGTH = 128;
    public static final int MAX_FINGERPRINT_LENGTH = AcceptNexusTeleportRoutePayload.MAX_FINGERPRINT_LENGTH;
    public static final int MAX_DURATION_TICKS =
            TeleportInterfaceQuotePolicy.MAX_PREPARE_TICKS * (NexusTeleportRoute.MAX_RELAYS + 1);
    public static final int MAX_AGGREGATE_INTERFERENCE_TICKS = 120 * (NexusTeleportRoute.MAX_RELAYS + 1);
    public static final int MAX_AGGREGATE_FOOD_COST =
            TeleportInterfaceQuotePolicy.MAX_FOOD_COST * (NexusTeleportRoute.MAX_RELAYS + 1);
    public static final int MAX_AGGREGATE_AMETHYST_SHARDS =
            SpaceUnitMapPayload.MAX_BASE_AMETHYST_COST * (NexusTeleportRoute.MAX_RELAYS + 1);
    public static final int MAX_ENCODED_BYTES = 2_048;

    public static final NexusTeleportRouteSummary UNAVAILABLE = new NexusTeleportRouteSummary(
            false, List.of(), 0, 0, 0, 0, 0, 0, 0, 0.0D, "");

    public static final StreamCodec<FriendlyByteBuf, NexusTeleportRouteSummary> CODEC = StreamCodec.of(
            NexusTeleportRouteSummary::write,
            NexusTeleportRouteSummary::read);

    public NexusTeleportRouteSummary {
        relays = List.copyOf(Objects.requireNonNull(relays, "Route relays cannot be null"));
        fingerprint = Objects.requireNonNull(fingerprint, "Route fingerprint cannot be null");
        if (!available) {
            if (!relays.isEmpty() || directDurationTicks != 0 || selectedDurationTicks != 0
                    || aggregateInterferenceTicks != 0 || foodCost != 0 || amethystShards != 0
                    || damageChancePercent != 0 || worstHorizontalDeviation != 0
                    || Double.compare(weakestStability, 0.0D) != 0 || !fingerprint.isEmpty()) {
                throw new IllegalArgumentException("Unavailable route summary must contain no route data");
            }
        } else {
            if (relays.size() > MAX_RELAYS) {
                throw new IllegalArgumentException("Route summary exceeds the relay limit");
            }
            requireRange("direct duration", directDurationTicks, 0, MAX_DURATION_TICKS);
            requireRange("selected duration", selectedDurationTicks, 0, MAX_DURATION_TICKS);
            if (selectedDurationTicks > directDurationTicks) {
                throw new IllegalArgumentException("Selected route cannot be slower than the direct route");
            }
            requireRange("aggregate interference", aggregateInterferenceTicks,
                    0, MAX_AGGREGATE_INTERFERENCE_TICKS);
            requireRange("food cost", foodCost, 0, MAX_AGGREGATE_FOOD_COST);
            requireRange("amethyst shards", amethystShards, 0, MAX_AGGREGATE_AMETHYST_SHARDS);
            requireRange("damage chance", damageChancePercent, 0, 60);
            requireRange("horizontal deviation", worstHorizontalDeviation,
                    0, TeleportInterfaceQuotePolicy.MAX_DEVIATION);
            if (!Double.isFinite(weakestStability)
                    || weakestStability < 0.0D || weakestStability > 1.0D) {
                throw new IllegalArgumentException("Weakest route stability must be between 0 and 1");
            }
            if (fingerprint.isBlank() || fingerprint.length() > MAX_FINGERPRINT_LENGTH) {
                throw new IllegalArgumentException("Route fingerprint is outside its wire limit");
            }
            requireUtf8Budget(fingerprint, MAX_FINGERPRINT_LENGTH, "Route fingerprint");
        }
    }

    public record Relay(UUID id, String name) {
        public Relay {
            Objects.requireNonNull(id, "Authorized relay ID cannot be null");
            name = Objects.requireNonNull(name, "Authorized relay name cannot be null");
            if (name.isBlank() || name.length() > MAX_RELAY_NAME_LENGTH) {
                throw new IllegalArgumentException("Authorized relay name is outside its wire limit");
            }
            requireUtf8Budget(name, MAX_RELAY_NAME_LENGTH, "Authorized relay name");
        }
    }

    private static void write(FriendlyByteBuf buffer, NexusTeleportRouteSummary summary) {
        buffer.writeInt(FORMAT_VERSION);
        buffer.writeBoolean(summary.available());
        if (!summary.available()) return;
        buffer.writeInt(summary.relays().size());
        for (Relay relay : summary.relays()) {
            buffer.writeUUID(relay.id());
            buffer.writeUtf(relay.name(), MAX_RELAY_NAME_LENGTH);
        }
        buffer.writeInt(summary.directDurationTicks());
        buffer.writeInt(summary.selectedDurationTicks());
        buffer.writeInt(summary.aggregateInterferenceTicks());
        buffer.writeInt(summary.foodCost());
        buffer.writeInt(summary.amethystShards());
        buffer.writeInt(summary.damageChancePercent());
        buffer.writeInt(summary.worstHorizontalDeviation());
        buffer.writeDouble(summary.weakestStability());
        buffer.writeUtf(summary.fingerprint(), MAX_FINGERPRINT_LENGTH);
    }

    private static NexusTeleportRouteSummary read(FriendlyByteBuf buffer) {
        int version = buffer.readInt();
        if (version != FORMAT_VERSION) {
            throw new DecoderException("Unsupported Nexus route summary version: " + version);
        }
        if (!buffer.readBoolean()) return UNAVAILABLE;
        int relayCount = buffer.readInt();
        if (relayCount < 0 || relayCount > MAX_RELAYS) {
            throw new DecoderException("Nexus route relay count out of range: " + relayCount);
        }
        List<Relay> relays = new ArrayList<>(relayCount);
        for (int index = 0; index < relayCount; index++) {
            relays.add(new Relay(buffer.readUUID(), buffer.readUtf(MAX_RELAY_NAME_LENGTH)));
        }
        return new NexusTeleportRouteSummary(
                true,
                relays,
                buffer.readInt(),
                buffer.readInt(),
                buffer.readInt(),
                buffer.readInt(),
                buffer.readInt(),
                buffer.readInt(),
                buffer.readInt(),
                buffer.readDouble(),
                buffer.readUtf(MAX_FINGERPRINT_LENGTH));
    }

    private static void requireRange(String label, int value, int minimum, int maximum) {
        if (value < minimum || value > maximum) {
            throw new IllegalArgumentException(label + " is outside its wire limit: " + value);
        }
    }

    private static void requireUtf8Budget(String value, int maximumCharacters, String label) {
        if (value.getBytes(StandardCharsets.UTF_8).length > maximumCharacters * 3) {
            throw new IllegalArgumentException(label + " exceeds its UTF-8 wire budget");
        }
    }
}
