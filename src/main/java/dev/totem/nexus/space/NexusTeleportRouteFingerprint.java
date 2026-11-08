package dev.totem.nexus.space;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

/** Opaque server-generated identity for the exact ordered route and quote inputs. */
public record NexusTeleportRouteFingerprint(String value) {
    public NexusTeleportRouteFingerprint {
        value = Objects.requireNonNull(value, "Route fingerprint cannot be null");
        if (value.isBlank()) {
            throw new IllegalArgumentException("Route fingerprint cannot be blank");
        }
    }

    static NexusTeleportRouteFingerprint generate(Binding binding) {
        Objects.requireNonNull(binding, "Route fingerprint binding cannot be null");
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (DataOutputStream output = new DataOutputStream(bytes)) {
                output.writeInt(2);
                output.writeInt(binding.route().nodes().size());
                for (NexusTeleportRoute.Node node : binding.route().nodes()) {
                    output.writeLong(node.id().getMostSignificantBits());
                    output.writeLong(node.id().getLeastSignificantBits());
                    output.writeUTF(node.type().id());
                    output.writeUTF(node.dimension().identifier().toString());
                    output.writeInt(node.pos().getX());
                    output.writeInt(node.pos().getY());
                    output.writeInt(node.pos().getZ());
                }
                output.writeInt(binding.durationTicks());
                output.writeInt(binding.foodCost());
                output.writeInt(binding.saturationCost());
                output.writeInt(binding.hungerCost());
                output.writeInt(binding.foodPointsNeeded());
                output.writeInt(binding.amethystShards());
                output.writeInt(binding.aggregateInterferenceTicks());
                output.writeInt(binding.damageChancePercent());
                output.writeInt(binding.worstHorizontalDeviation());
                output.writeInt(binding.structureWearChancePercent());
                output.writeLong(Double.doubleToLongBits(binding.weakestStability()));
                output.writeUTF(binding.authorizationState());
                output.writeUTF(binding.routeState());
                output.writeLong(binding.expiresAtGameTime());
            }
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return new NexusTeleportRouteFingerprint(HexFormat.of().formatHex(digest.digest(bytes.toByteArray())));
        } catch (IOException | NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Cannot generate route fingerprint", exception);
        }
    }

    boolean securelyEquals(NexusTeleportRouteFingerprint other) {
        return other != null && MessageDigest.isEqual(
                value.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                other.value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    record Binding(
            NexusTeleportRoute route,
            int durationTicks,
            int foodCost,
            int saturationCost,
            int hungerCost,
            int foodPointsNeeded,
            int amethystShards,
            int aggregateInterferenceTicks,
            int damageChancePercent,
            int worstHorizontalDeviation,
            int structureWearChancePercent,
            double weakestStability,
            String authorizationState,
            String routeState,
            long expiresAtGameTime) {
        Binding(
                NexusTeleportRoute route,
                int durationTicks,
                int foodCost,
                int amethystShards,
                int aggregateInterferenceTicks,
                int damageChancePercent,
                int worstHorizontalDeviation,
                double weakestStability,
                String authorizationState,
                String routeState,
                long expiresAtGameTime) {
            this(route, durationTicks, foodCost, 0, 0, foodCost, amethystShards,
                    aggregateInterferenceTicks, damageChancePercent,
                    worstHorizontalDeviation, 0, weakestStability,
                    authorizationState, routeState, expiresAtGameTime);
        }

        Binding {
            Objects.requireNonNull(route, "Bound route cannot be null");
            authorizationState = boundedState(authorizationState, "Authorization state");
            routeState = boundedState(routeState, "Route state");
            if (foodCost != Math.addExact(
                    Math.addExact(saturationCost, hungerCost), foodPointsNeeded)) {
                throw new IllegalArgumentException("Bound route food terms must equal its total food cost");
            }
            if (durationTicks < 0 || foodCost < 0 || saturationCost < 0
                    || hungerCost < 0 || foodPointsNeeded < 0 || amethystShards < 0
                    || aggregateInterferenceTicks < 0
                    || damageChancePercent < 0
                    || damageChancePercent > NexusTeleportRouteAggregateCalculator.MAX_DAMAGE_CHANCE_PERCENT
                    || worstHorizontalDeviation < 0
                    || worstHorizontalDeviation > TeleportInterfaceQuotePolicy.MAX_DEVIATION
                    || structureWearChancePercent < 0
                    || structureWearChancePercent > TeleportInterfaceQuotePolicy.MAX_WEAR_CHANCE_PERCENT
                    || !Double.isFinite(weakestStability)
                    || weakestStability < 0.0D || weakestStability > 1.0D
                    || expiresAtGameTime < 0L) {
                throw new IllegalArgumentException("Route fingerprint binding is outside legal bounds");
            }
        }

        private static String boundedState(String value, String label) {
            value = Objects.requireNonNull(value, label + " cannot be null");
            if (value.isBlank() || value.length() > 256) {
                throw new IllegalArgumentException(label + " must contain 1 to 256 characters");
            }
            return value;
        }
    }
}
