package dev.totem.nexus.space;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class NexusTeleportRouteSessionStoreTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void forgedFingerprintIsRejectedWithoutCreatingAcceptedSession() {
        Fixture fixture = fixture();
        fixture.store.publish(fixture.player, fixture.target.id(), fixture.binding);

        var result = fixture.store.accept(
                fixture.player,
                fixture.target.id(),
                new NexusTeleportRouteFingerprint("forged-fingerprint"),
                50L,
                () -> fixture.binding);

        assertEquals(NexusTeleportRouteSessionStore.Status.FORGED, result.status());
        assertTrue(result.session().isEmpty());
        assertTrue(fixture.store.accepted(fixture.player).isEmpty());
    }

    @Test
    void reorderedRouteRequiresARefreshedQuote() {
        Fixture fixture = fixture();
        var pending = fixture.store.publish(fixture.player, fixture.target.id(), fixture.binding);
        NexusTeleportRoute reordered = NexusTeleportRoute.fromNodes(List.of(
                fixture.source, fixture.secondRelay, fixture.firstRelay, fixture.target));

        var result = fixture.store.accept(
                fixture.player,
                fixture.target.id(),
                pending.fingerprint(),
                50L,
                () -> binding(reordered, 120, 5, "allowed", "active", 100L));

        assertEquals(NexusTeleportRouteSessionStore.Status.REFRESH_REQUIRED, result.status());
        assertTrue(fixture.store.accepted(fixture.player).isEmpty());
    }

    @Test
    void repricedRouteRequiresARefreshedQuote() {
        Fixture fixture = fixture();
        var pending = fixture.store.publish(fixture.player, fixture.target.id(), fixture.binding);

        var result = fixture.store.accept(
                fixture.player,
                fixture.target.id(),
                pending.fingerprint(),
                50L,
                () -> binding(fixture.binding.route(), 120, 6, "allowed", "active", 100L));

        assertEquals(NexusTeleportRouteSessionStore.Status.REFRESH_REQUIRED, result.status());
    }

    @Test
    void changedPaymentBreakdownOrWearRequiresARefreshedQuote() {
        Fixture fixture = fixture();
        NexusTeleportRouteFingerprint.Binding detailed = detailedBinding(
                fixture.binding.route(), 2, 1, 2, 10);
        var pending = fixture.store.publish(fixture.player, fixture.target.id(), detailed);

        var result = fixture.store.accept(
                fixture.player,
                fixture.target.id(),
                pending.fingerprint(),
                50L,
                () -> detailedBinding(fixture.binding.route(), 1, 2, 2, 11));

        assertEquals(NexusTeleportRouteSessionStore.Status.REFRESH_REQUIRED, result.status());
    }

    @Test
    void changedPermissionStateRequiresARefreshedQuote() {
        Fixture fixture = fixture();
        var pending = fixture.store.publish(fixture.player, fixture.target.id(), fixture.binding);

        var result = fixture.store.accept(
                fixture.player,
                fixture.target.id(),
                pending.fingerprint(),
                50L,
                () -> binding(fixture.binding.route(), 120, 5, "revoked", "active", 100L));

        assertEquals(NexusTeleportRouteSessionStore.Status.REFRESH_REQUIRED, result.status());
    }

    @Test
    void staleQuoteCannotStartAndMustBeRefreshed() {
        Fixture fixture = fixture();
        var pending = fixture.store.publish(fixture.player, fixture.target.id(), fixture.binding);

        var result = fixture.store.accept(
                fixture.player,
                fixture.target.id(),
                pending.fingerprint(),
                101L,
                () -> fixture.binding);

        assertEquals(NexusTeleportRouteSessionStore.Status.STALE, result.status());
    }

    @Test
    void acceptedSessionKeepsServerRouteAndRevalidatesBeforeCommit() {
        Fixture fixture = fixture();
        var pending = fixture.store.publish(fixture.player, fixture.target.id(), fixture.binding);
        var accepted = fixture.store.accept(
                fixture.player,
                fixture.target.id(),
                pending.fingerprint(),
                50L,
                () -> fixture.binding);

        assertEquals(NexusTeleportRouteSessionStore.Status.ACCEPTED, accepted.status());
        assertEquals(fixture.binding.route(), accepted.session().orElseThrow().binding().route());
        assertEquals(NexusTeleportRouteSessionStore.Status.VALID,
                fixture.store.revalidate(fixture.player, 60L, () -> fixture.binding));
        assertEquals(NexusTeleportRouteSessionStore.Status.REFRESH_REQUIRED,
                fixture.store.revalidate(fixture.player, 60L, () -> binding(
                        fixture.binding.route(), 121, 5, "allowed", "active", 100L)));
        assertTrue(fixture.store.accepted(fixture.player).isEmpty());
    }

    private static Fixture fixture() {
        UUID player = id("session-player");
        NexusTeleportRoute.Node source = node("session-source", 0);
        NexusTeleportRoute.Node firstRelay = node("session-first-relay", 100);
        NexusTeleportRoute.Node secondRelay = node("session-second-relay", 200);
        NexusTeleportRoute.Node target = node("session-target", 300);
        NexusTeleportRoute route = NexusTeleportRoute.fromNodes(List.of(source, firstRelay, secondRelay, target));
        return new Fixture(
                new NexusTeleportRouteSessionStore(),
                player,
                source,
                firstRelay,
                secondRelay,
                target,
                binding(route, 120, 5, "allowed", "active", 100L));
    }

    private static NexusTeleportRouteFingerprint.Binding binding(
            NexusTeleportRoute route,
            int duration,
            int food,
            String authorization,
            String routeState,
            long expiresAt) {
        return new NexusTeleportRouteFingerprint.Binding(
                route, duration, food, 2, 12, 20, 8, 0.8D,
                authorization, routeState, expiresAt);
    }

    private static NexusTeleportRouteFingerprint.Binding detailedBinding(
            NexusTeleportRoute route,
            int saturation,
            int hunger,
            int foodItems,
            int wear) {
        return new NexusTeleportRouteFingerprint.Binding(
                route, 120, 5, saturation, hunger, foodItems,
                2, 12, 20, 8, wear, 0.8D,
                "allowed", "route-capacity:available", 100L);
    }

    private static NexusTeleportRoute.Node node(String value, int x) {
        return new NexusTeleportRoute.Node(
                id(value), SpaceUnitType.LODESTONE, Level.OVERWORLD, new BlockPos(x, 64, 0));
    }

    private static UUID id(String value) {
        return UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8));
    }

    private record Fixture(
            NexusTeleportRouteSessionStore store,
            UUID player,
            NexusTeleportRoute.Node source,
            NexusTeleportRoute.Node firstRelay,
            NexusTeleportRoute.Node secondRelay,
            NexusTeleportRoute.Node target,
            NexusTeleportRouteFingerprint.Binding binding) {
    }
}
