package dev.totem.nexus.space;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Server-thread coverage for accepted-route endpoint ticket ownership and cleanup. */
public final class NexusTeleportRouteEndpointLoadGameTest {
    @GameTest(maxTicks = 30)
    public void successReleasesEveryTicket(GameTestHelper helper) {
        Fixture fixture = fixture("success");
        List<FakeTicket> tickets = fixture.acquire();
        check(fixture.loads.release(fixture.player,
                NexusTeleportRouteEndpointLoadManager.ReleaseReason.SUCCESS), "Success released no route");
        finish(helper, fixture, tickets);
    }

    @GameTest(maxTicks = 30)
    public void cancellationReleasesEveryTicket(GameTestHelper helper) {
        Fixture fixture = fixture("cancel");
        List<FakeTicket> tickets = fixture.acquire();
        check(fixture.loads.release(fixture.player,
                NexusTeleportRouteEndpointLoadManager.ReleaseReason.CANCELLED), "Cancellation released no route");
        finish(helper, fixture, tickets);
    }

    @GameTest(maxTicks = 30)
    public void disconnectReleasesEveryTicket(GameTestHelper helper) {
        Fixture fixture = fixture("disconnect");
        List<FakeTicket> tickets = fixture.acquire();
        check(fixture.loads.release(fixture.player,
                NexusTeleportRouteEndpointLoadManager.ReleaseReason.DISCONNECTED), "Disconnect released no route");
        finish(helper, fixture, tickets);
    }

    @GameTest(maxTicks = 30)
    public void timeoutReleasesEveryTicket(GameTestHelper helper) {
        Fixture fixture = fixture("timeout");
        List<FakeTicket> tickets = fixture.acquire();
        check(fixture.loads.poll(fixture.player, 101L)
                == NexusTeleportRouteEndpointLoadManager.PollStatus.TIMED_OUT, "Route did not time out");
        finish(helper, fixture, tickets);
    }

    @GameTest(maxTicks = 30)
    public void failedEndpointReleasesEveryTicket(GameTestHelper helper) {
        Fixture fixture = fixture("failure");
        List<FakeTicket> tickets = fixture.acquire();
        tickets.get(1).failed = true;
        check(fixture.loads.poll(fixture.player, 20L)
                == NexusTeleportRouteEndpointLoadManager.PollStatus.FAILED, "Route failure was not observed");
        finish(helper, fixture, tickets);
    }

    @GameTest(maxTicks = 30)
    public void serverStopReleasesEveryTicket(GameTestHelper helper) {
        Fixture fixture = fixture("server-stop");
        List<FakeTicket> tickets = fixture.acquire();
        fixture.loads.clearForServerStop();
        finish(helper, fixture, tickets);
    }

    @GameTest(maxTicks = 100_000)
    public void realColdRelayAndTargetLoadOnlyForAcceptedRoute(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos sourcePos = helper.absolutePos(new BlockPos(2, 2, 2));
        BlockPos relayPos = sourcePos.offset(8_192, 0, 8_192);
        BlockPos targetPos = sourcePos.offset(16_384, 0, 16_384);
        NexusTeleportRoute.Node source = node("real-cold-source", sourcePos);
        NexusTeleportRoute.Node relay = node("real-cold-relay", relayPos);
        NexusTeleportRoute.Node target = node("real-cold-target", targetPos);
        UUID player = id("real-cold-player");
        var accepted = accepted(player, source, relay, target, level.getGameTime() + 100_000L);
        var loads = new NexusTeleportRouteEndpointLoadManager();

        loadRadius(level, relayPos);
        loadRadius(level, targetPos);
        helper.startSequence().thenWaitUntil(() -> {
            if (!cold(level, relayPos) || !cold(level, targetPos)) {
                java.util.concurrent.locks.LockSupport.parkNanos(50_000_000L);
                throw helper.assertionException("Waiting for actual relay and target unload");
            }
        }).thenExecute(() -> {
            check(!loads.hasActiveLoad(player), "Planning unexpectedly owned endpoint tickets");
            check(cold(level, relayPos) && cold(level, targetPos),
                    "Saved-state route planning force-loaded a cold endpoint");
            check(loads.acquireAccepted(accepted, level.getGameTime(),
                            NexusTeleportRouteEndpointLoadManager.serverFactory(level.getServer()))
                            == NexusTeleportRouteEndpointLoadManager.AcquireStatus.ACQUIRED,
                    "Accepted route could not acquire real endpoint tickets");
            check(loads.activeEndpointCount(player) == 2,
                    "Accepted route did not own exactly relay and target tickets");
        }).thenWaitUntil(() -> {
            var status = loads.poll(player, level.getGameTime());
            if (status == NexusTeleportRouteEndpointLoadManager.PollStatus.LOADING) {
                java.util.concurrent.locks.LockSupport.parkNanos(50_000_000L);
                throw helper.assertionException("Waiting for real endpoint tickets");
            }
            check(status == NexusTeleportRouteEndpointLoadManager.PollStatus.READY,
                    "Real endpoint tickets failed before becoming ready: " + status);
            check(NexusEndpointLoad.structureLoaded(level, relayPos)
                            && NexusEndpointLoad.structureLoaded(level, targetPos),
                    "Ready route did not load the complete bounded endpoint regions");
        }).thenExecute(() -> {
            check(loads.release(player, NexusTeleportRouteEndpointLoadManager.ReleaseReason.SUCCESS),
                    "Successful accepted route released no tickets");
            check(!loads.hasActiveLoad(player), "Successful route retained endpoint ownership");
        }).thenWaitUntil(() -> {
            if (!cold(level, relayPos) || !cold(level, targetPos)) {
                java.util.concurrent.locks.LockSupport.parkNanos(50_000_000L);
                throw helper.assertionException("Waiting for released endpoint chunks to unload");
            }
        }).thenSucceed();
    }

    private static void finish(GameTestHelper helper, Fixture fixture, List<FakeTicket> tickets) {
        check(!fixture.loads.hasActiveLoad(fixture.player), "Route load remained active");
        check(!tickets.isEmpty(), "Accepted route acquired no endpoint tickets");
        check(tickets.stream().allMatch(ticket -> ticket.closed && ticket.closeCount == 1),
                "An endpoint ticket was leaked or closed more than once");
        helper.succeed();
    }

    private static Fixture fixture(String suffix) {
        UUID player = id("gametest-player-" + suffix);
        NexusTeleportRoute.Node source = node("gametest-source-" + suffix, 0);
        NexusTeleportRoute.Node relay = node("gametest-relay-" + suffix, 100);
        NexusTeleportRoute.Node target = node("gametest-target-" + suffix, 200);
        NexusTeleportRoute route = NexusTeleportRoute.fromNodes(List.of(source, relay, target));
        var binding = new NexusTeleportRouteFingerprint.Binding(
                route, 80, 4, 0, 8, 10, 4, 0.9D,
                "allowed", "active", 100L);
        var sessions = new NexusTeleportRouteSessionStore();
        var pending = sessions.publish(player, target.id(), binding);
        var accepted = sessions.accept(player, target.id(), pending.fingerprint(), 10L, () -> binding)
                .session().orElseThrow();
        return new Fixture(new NexusTeleportRouteEndpointLoadManager(), player, accepted);
    }

    private static NexusTeleportRoute.Node node(String value, int x) {
        return new NexusTeleportRoute.Node(
                id(value), SpaceUnitType.LODESTONE, Level.OVERWORLD, new BlockPos(x, 64, 0));
    }

    private static NexusTeleportRoute.Node node(String value, BlockPos pos) {
        return new NexusTeleportRoute.Node(
                id(value), SpaceUnitType.LODESTONE, Level.OVERWORLD, pos.immutable());
    }

    private static NexusTeleportRouteSessionStore.AcceptedSession accepted(
            UUID player,
            NexusTeleportRoute.Node source,
            NexusTeleportRoute.Node relay,
            NexusTeleportRoute.Node target,
            long expiresAt) {
        NexusTeleportRoute route = NexusTeleportRoute.fromNodes(List.of(source, relay, target));
        var binding = new NexusTeleportRouteFingerprint.Binding(
                route, 80, 4, 0, 8, 10, 4, 0.9D,
                "allowed", "active", expiresAt);
        var sessions = new NexusTeleportRouteSessionStore();
        var pending = sessions.publish(player, target.id(), binding);
        return sessions.accept(player, target.id(), pending.fingerprint(), expiresAt - 1L, () -> binding)
                .session().orElseThrow();
    }

    private static void loadRadius(ServerLevel level, BlockPos anchor) {
        int centerX = anchor.getX() >> 4;
        int centerZ = anchor.getZ() >> 4;
        for (int x = centerX - 1; x <= centerX + 1; x++) {
            for (int z = centerZ - 1; z <= centerZ + 1; z++) level.getChunk(x, z);
        }
    }

    private static boolean cold(ServerLevel level, BlockPos anchor) {
        int centerX = anchor.getX() >> 4;
        int centerZ = anchor.getZ() >> 4;
        for (int x = centerX - 1; x <= centerX + 1; x++) {
            for (int z = centerZ - 1; z <= centerZ + 1; z++) {
                if (level.getChunkSource().getChunkNow(x, z) != null) return false;
            }
        }
        return true;
    }

    private static UUID id(String value) {
        return UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8));
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class FakeTicket implements NexusTeleportRouteEndpointLoadManager.Ticket {
        private boolean failed;
        private boolean closed;
        private int closeCount;

        @Override public boolean ready() { return !closed; }
        @Override public boolean failed(long gameTime) { return failed; }
        @Override public void close() { closed = true; closeCount++; }
    }

    private record Fixture(
            NexusTeleportRouteEndpointLoadManager loads,
            UUID player,
            NexusTeleportRouteSessionStore.AcceptedSession accepted) {
        List<FakeTicket> acquire() {
            List<FakeTicket> tickets = new ArrayList<>();
            var status = loads.acquireAccepted(accepted, 10L, (node, gameTime) -> {
                FakeTicket ticket = new FakeTicket();
                tickets.add(ticket);
                return Optional.of(ticket);
            });
            check(status == NexusTeleportRouteEndpointLoadManager.AcquireStatus.ACQUIRED,
                    "Accepted route could not acquire tickets");
            return tickets;
        }
    }
}
