package dev.totem.nexus.space;

import dev.totem.nexus.network.NexusTeleportRouteSummary;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.GameType;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Server-thread transaction checks for routed landing, payment, lifecycle and audit effects. */
public final class NexusTeleportRouteCommitGameTest {
    @GameTest(maxTicks = 30)
    public void failedFinalLandingRollsBackWithoutLifecycleEffects(GameTestHelper helper) {
        Fixture fixture = fixture("failed-landing");

        var result = fixture.commit(false);

        check(result == NexusTeleportRouteCommitTransaction.Result.LANDING_FAILED,
                "Failed landing returned the wrong result");
        check(fixture.payment.rollbackCount == 1, "Failed landing did not restore payment");
        check(!fixture.reservations.contains(fixture.player), "Failed landing retained its reservation");
        check(!fixture.loads.hasActiveLoad(fixture.player), "Failed landing leaked endpoint tickets");
        check(fixture.usedArrays.isEmpty(), "Failed landing mutated an array lifecycle");
        check(fixture.audits.isEmpty(), "Failed landing published an audit");
        helper.succeed();
    }

    @GameTest(maxTicks = 30)
    public void successfulRouteChargesExactAggregateAndAccountsEveryArray(GameTestHelper helper) {
        Fixture fixture = fixture("successful-route");

        var result = fixture.commit(true);

        check(result == NexusTeleportRouteCommitTransaction.Result.SUCCESS,
                "Successful landing did not commit");
        check(fixture.payment.requested.equals(new NexusTeleportRouteCommitTransaction.Cost(7, 3)),
                "Route did not charge the signed aggregate cost exactly once");
        check(fixture.payment.deductCount == 1 && fixture.payment.rollbackCount == 0,
                "Successful payment was repeated or restored");
        check(fixture.usedArrays.equals(List.of(fixture.source, fixture.relay, fixture.target)),
                "Not every used array received lifecycle accounting");
        check(fixture.audits.size() == 1, "Successful route did not publish exactly one audit");
        check(fixture.audits.getFirst().usedArrayIds().equals(
                        List.of(fixture.source.id(), fixture.relay.id(), fixture.target.id())),
                "Route audit did not match the used arrays");
        check(fixture.reservations.contains(fixture.player),
                "Successful route did not enter reservation recovery");
        check(!fixture.loads.hasActiveLoad(fixture.player), "Successful route leaked endpoint tickets");
        helper.succeed();
    }

    @GameTest(maxTicks = 30)
    public void rejectedPaymentNeverAttemptsLandingOrLifecycleMutation(GameTestHelper helper) {
        Fixture fixture = fixture("rejected-payment");
        fixture.payment.accept = false;

        var result = NexusTeleportRouteCommitTransaction.commit(
                fixture.accepted, 20L, fixture.reservations, fixture.loads, fixture.payment,
                () -> { throw new AssertionError("Landing ran after rejected payment"); },
                fixture.usedArrays::addAll, fixture.audits::add);

        check(result == NexusTeleportRouteCommitTransaction.Result.PAYMENT_FAILED,
                "Rejected payment returned the wrong result");
        check(fixture.payment.rollbackCount == 1, "Rejected payment was not restored defensively");
        check(!fixture.reservations.contains(fixture.player), "Rejected payment retained its reservation");
        check(!fixture.loads.hasActiveLoad(fixture.player), "Rejected payment leaked endpoint tickets");
        check(fixture.usedArrays.isEmpty() && fixture.audits.isEmpty(),
                "Rejected payment produced success effects");
        helper.succeed();
    }

    @GameTest(maxTicks = 30)
    public void saturatedRelayRejectsWholeRouteWithoutPartialReservation(GameTestHelper helper) {
        UUID occupyingPlayer = id("capacity-occupant");
        UUID rejectedPlayer = id("capacity-rejected");
        NexusTeleportRoute.Node source = node("capacity-source", 0);
        NexusTeleportRoute.Node relay = node("capacity-relay", 100);
        NexusTeleportRoute.Node target = node("capacity-target", 200);
        NexusTeleportRoute route = NexusTeleportRoute.fromNodes(List.of(source, relay, target));
        TeleportRouteReservationStore reservations = new TeleportRouteReservationStore();
        check(reservations.reserve(occupyingPlayer,
                        List.of(new TeleportRouteReservationStore.Endpoint(relay.id(), 1, 20)), 10L),
                "Could not create saturated relay fixture");

        boolean accepted = NexusTeleportRouteReservationOrchestrator.start(
                reservations, rejectedPlayer, route,
                node -> Optional.of(new TeleportRouteReservationStore.Endpoint(node.id(), 1, 20)),
                10L, () -> true);

        check(!accepted, "Route crossed a relay whose only load slot was occupied");
        check(!reservations.contains(rejectedPlayer), "Rejected route retained a partial reservation");
        check(reservations.reservedSlotCount(source.id()) == 0
                        && reservations.reservedSlotCount(target.id()) == 0
                        && reservations.reservedSlotCount(relay.id()) == 1,
                "Capacity failure changed unrelated endpoint reservations");
        helper.succeed();
    }

    @GameTest(maxTicks = 30)
    public void acceptedRouteInvalidatesWhenServerBindingChanges(GameTestHelper helper) {
        UUID player = id("invalidation-player");
        NexusTeleportRoute.Node source = node("invalidation-source", 0);
        NexusTeleportRoute.Node relay = node("invalidation-relay", 100);
        NexusTeleportRoute.Node target = node("invalidation-target", 200);
        NexusTeleportRoute route = NexusTeleportRoute.fromNodes(List.of(source, relay, target));
        NexusTeleportRouteFingerprint.Binding quoted = binding(route, 7, 100L);
        NexusTeleportRouteSessionStore sessions = new NexusTeleportRouteSessionStore();
        var pending = sessions.publish(player, target.id(), quoted);
        var acceptance = sessions.accept(
                player, target.id(), pending.fingerprint(), 10L, () -> quoted);
        check(acceptance.status() == NexusTeleportRouteSessionStore.Status.ACCEPTED,
                "Unchanged server route was not accepted");

        NexusTeleportRouteFingerprint.Binding changedCost = binding(route, 8, 100L);
        check(sessions.revalidate(player, 20L, () -> changedCost)
                        == NexusTeleportRouteSessionStore.Status.REFRESH_REQUIRED,
                "Changed server cost did not invalidate the accepted route");
        check(sessions.accepted(player).isEmpty(), "Invalidated route remained executable");
        helper.succeed();
    }

    // Quotes capture a revision of the shared server registry. Run this live
    // flow separately from fixtures that mutate that same registry.
    @GameTest(maxTicks = 1000, environment = "totem-nexus-gametest:live_route_commit")
    public void liveAuthorityRejectsStaleThenRequotesAndCommits(GameTestHelper helper) {
        LiveFixture fixture = liveFixture(helper, "live-flow");
        FixtureTargetPin targetPin;
        try {
            targetPin = new FixtureTargetPin(helper.getLevel(), fixture.target());
        } catch (RuntimeException failure) {
            cleanupLiveFixture(fixture, fixture.player().getUUID(), null);
            throw failure;
        }
        watchLiveFixture(helper, fixture, targetPin);
        AtomicReference<Optional<NexusTeleportRouteSummary>> quoted = new AtomicReference<>();
        AtomicBoolean sawActiveSession = new AtomicBoolean();
        AtomicReference<BlockPos> movedSource = new AtomicReference<>();

        helper.startSequence()
                .thenWaitUntil(() -> {
                    if (!targetPin.ready()) throw helper.assertionException("Waiting for pinned 3×3 target chunks");
                })
                .thenExecuteAfter(2, () -> checkGameTest(helper,
                        NexusSpaceUnitAuthority.queueTeleportRouteQuote(
                                fixture.player(), NexusSpaceUnitAuthority.SOURCE_TYPE_PLAYER,
                                fixture.player().getUUID(), fixture.targetId(), quoted::set),
                        "Live route quote was not queued"))
                .thenWaitUntil(() -> requireQuote(helper, quoted))
                .thenExecute(() -> {
                    fixture.player().setPos(
                            fixture.player().getX() + 1.0D,
                            fixture.player().getY(),
                            fixture.player().getZ());
                    movedSource.set(fixture.player().blockPosition());
                    NexusSpaceUnitAuthority.acceptTeleportRoute(
                            fixture.player(), fixture.targetId(),
                            quoted.get().orElseThrow().fingerprint());
                })
                .thenExecuteAfter(10, () -> {
                    checkGameTest(helper, !NexusSpaceUnitAuthority.hasActiveTeleportSession(
                                    fixture.player().getUUID()),
                            "Changed source position started a route from a stale fingerprint");
                    checkGameTest(helper, !NexusSpaceUnitAuthority.hasActiveRoutedEndpointLoadOrSession(
                            fixture.player().getUUID()),
                            "Rejected stale fingerprint leaked endpoint-load or accepted-session state");
                    checkGameTest(helper, !NexusSpaceUnitAuthority.hasRouteReservation(
                                    fixture.player().getUUID()),
                            "Rejected stale fingerprint retained a route reservation");
                    checkGameTest(helper, fixture.player().blockPosition().equals(movedSource.get()),
                            "Rejected stale fingerprint moved the player");
                    checkGameTest(helper, fixture.player().getInventory().getItem(10).getCount() == 32
                                    && fixture.player().getInventory().getItem(11).getCount() == 7
                                    && fixture.player().getFoodData().getFoodLevel() == 1
                                    && fixture.player().getFoodData().getSaturationLevel() == 0F,
                            "Rejected stale fingerprint changed survival payment resources");
                    quoted.set(null);
                    checkGameTest(helper,
                        NexusSpaceUnitAuthority.queueTeleportRouteQuote(
                                fixture.player(), NexusSpaceUnitAuthority.SOURCE_TYPE_PLAYER,
                                fixture.player().getUUID(), fixture.targetId(), quoted::set),
                        "Replacement live route quote was not queued");
                })
                .thenWaitUntil(() -> requireQuote(helper, quoted))
                .thenExecute(() -> {
                    NexusTeleportRouteSummary quote = quoted.get().orElseThrow();
                    checkGameTest(helper, !fixture.player().getAbilities().instabuild
                                    && quote.foodCost() > 0 && quote.amethystShards() == 0,
                            "Same-dimension survival fixture must require real food payment");
                    checkGameTest(helper, Math.abs(movedSource.get().getX() - fixture.target().getX())
                                    > quote.worstHorizontalDeviation(),
                            "Starting position must be outside the quoted landing area");
                    NexusSpaceUnitAuthority.acceptTeleportRoute(
                            fixture.player(), fixture.targetId(), quote.fingerprint());
                })
                .thenWaitUntil(() -> {
                    if (NexusSpaceUnitAuthority.hasActiveTeleportSession(fixture.player().getUUID())) {
                        sawActiveSession.set(true);
                        throw helper.assertionException("Waiting for routed teleport completion");
                    }
                    if (!sawActiveSession.get()) {
                        throw helper.assertionException("Waiting for accepted routed teleport session");
                    }
                })
                .thenExecute(() -> {
                    NexusTeleportRouteSummary quote = quoted.get().orElseThrow();
                    BlockPos landed = fixture.player().blockPosition();
                    boolean reached = fixture.player().level() == helper.getLevel()
                            && !landed.equals(movedSource.get())
                            && Math.abs(landed.getX() - fixture.target().getX()) <= quote.worstHorizontalDeviation()
                            && Math.abs(landed.getZ() - fixture.target().getZ()) <= quote.worstHorizontalDeviation()
                            && Math.abs(landed.getY() - fixture.target().above().getY()) <= 4;
                    if (!reached) {
                        checkGameTest(helper, false,
                                "Live accepted route did not reach its destination: landed=" + landed
                                        + ", source=" + movedSource.get()
                                        + ", target=" + fixture.target()
                                        + ", deviation=" + quote.worstHorizontalDeviation()
                                        + ", diagnostic=" + safeLiveFixtureDiagnostic(fixture, targetPin));
                    }
                    int nutrition = new ItemStack(Items.BREAD).get(DataComponents.FOOD).nutrition();
                    int paidBread = (quote.foodCost() + nutrition - 1) / nutrition;
                    checkGameTest(helper, fixture.player().getInventory().getItem(10).getCount() == 32 - paidBread
                                    && fixture.player().getInventory().getItem(11).getCount() == 7
                                    && fixture.player().getFoodData().getFoodLevel() == 1
                                    && fixture.player().getFoodData().getSaturationLevel() == 0F,
                            "Successful route did not deduct the quoted survival cost exactly once");
                    checkGameTest(helper, !NexusSpaceUnitAuthority.hasActiveRoutedEndpointLoadOrSession(
                                    fixture.player().getUUID()),
                            "Live accepted route leaked endpoint-load or accepted-session state");
                    checkGameTest(helper, NexusSpaceUnitAuthority.hasRouteReservation(
                                    fixture.player().getUUID()),
                            "Live accepted route did not enter cooldown recovery");
                    NexusSpaceUnitAuthority.cancelTeleport(
                            fixture.player(), Component.literal("simulated post-arrival damage"));
                    checkGameTest(helper, NexusSpaceUnitAuthority.hasRouteReservation(
                                    fixture.player().getUUID()),
                            "Post-arrival damage cleared completed route cooldown recovery");
                    NexusSpaceUnitAuthority.clearInterfaceContext(fixture.player().getUUID());
                    fixture.player().discard();
                })
                .thenSucceed();
    }

    private static void watchLiveFixture(GameTestHelper helper, LiveFixture fixture, FixtureTargetPin targetPin) {
        UUID playerId = fixture.player().getUUID();
        NexusTeleportTestMessages.watch(playerId);
        try {
            var field = GameTestHelper.class.getDeclaredField("testInfo");
            field.setAccessible(true);
            var info = (net.minecraft.gametest.framework.GameTestInfo) field.get(helper);
            info.addListener(new net.minecraft.gametest.framework.GameTestListener() {
                @Override public void testStructureLoaded(net.minecraft.gametest.framework.GameTestInfo ignored) { }
                @Override public void testPassed(net.minecraft.gametest.framework.GameTestInfo ignored,
                        net.minecraft.gametest.framework.GameTestRunner runner) { cleanup(); }
                @Override public void testFailed(net.minecraft.gametest.framework.GameTestInfo ignored,
                        net.minecraft.gametest.framework.GameTestRunner runner) {
                    try { System.err.println("Live route fixture failure: " + safeLiveFixtureDiagnostic(fixture, targetPin)); }
                    catch (Throwable ignoredDiagnosticFailure) { }
                    finally { cleanup(); }
                }
                @Override public void testAddedForRerun(net.minecraft.gametest.framework.GameTestInfo previous,
                        net.minecraft.gametest.framework.GameTestInfo next,
                        net.minecraft.gametest.framework.GameTestRunner runner) { }
                private void cleanup() {
                    cleanupLiveFixture(fixture, playerId, targetPin);
                }
            });
        } catch (ReflectiveOperationException | RuntimeException failure) {
            cleanupLiveFixture(fixture, playerId, targetPin);
            throw new AssertionError("Cannot register live route diagnostic cleanup", failure);
        }
    }

    private static void cleanupLiveFixture(LiveFixture fixture, UUID playerId, FixtureTargetPin targetPin) {
        try { if (targetPin != null) targetPin.close(); } catch (Throwable ignored) { }
        try { NexusTeleportTestMessages.clear(playerId); } catch (Throwable ignored) { }
        try { NexusSpaceUnitAuthority.clearInterfaceContext(playerId); } catch (Throwable ignored) { }
        try { fixture.player().discard(); } catch (Throwable ignored) { }
    }

    /** A test-owned ticket, distinct from the production route ticket. */
    private static final class FixtureTargetPin implements AutoCloseable {
        private final net.minecraft.server.level.TicketType type = new net.minecraft.server.level.TicketType(
                0, net.minecraft.server.level.TicketType.FLAG_LOADING | net.minecraft.server.level.TicketType.FLAG_KEEP_DIMENSION_ACTIVE);
        private final ServerLevel level;
        private final ChunkPos chunk;
        private final java.util.concurrent.CompletableFuture<?> loaded;
        private boolean closed;

        FixtureTargetPin(ServerLevel level, BlockPos target) {
            this.level = level;
            this.chunk = ChunkPos.containing(target);
            try {
                this.loaded = level.getChunkSource().addTicketAndLoadWithRadius(type, chunk, 1);
            } catch (RuntimeException failure) {
                try { level.getChunkSource().removeTicketWithRadius(type, chunk, 1); }
                catch (Throwable ignored) { }
                throw failure;
            }
        }

        boolean ready() {
            if (closed || !loaded.isDone() || loaded.isCompletedExceptionally()) return false;
            for (int x = chunk.x() - 1; x <= chunk.x() + 1; x++)
                for (int z = chunk.z() - 1; z <= chunk.z() + 1; z++)
                    if (level.getChunkSource().getChunkNow(x, z) == null) return false;
            return true;
        }

        String diagnostic() {
            int loadedMask = 0, bit = 0;
            for (int x = chunk.x() - 1; x <= chunk.x() + 1; x++)
                for (int z = chunk.z() - 1; z <= chunk.z() + 1; z++, bit++)
                    if (level.getChunkSource().getChunkNow(x, z) != null) loadedMask |= 1 << bit;
            return "pinClosed=" + closed + ", futureDone=" + loaded.isDone()
                    + ", futureException=" + loaded.isCompletedExceptionally() + ", loadedMask=" + loadedMask;
        }

        @Override public void close() {
            if (!closed) {
                closed = true;
                level.getChunkSource().removeTicketWithRadius(type, chunk, 1);
            }
        }
    }

    private static String safeLiveFixtureDiagnostic(LiveFixture fixture, FixtureTargetPin targetPin) {
        try { return liveFixtureDiagnostic(fixture) + ", " + targetPin.diagnostic(); }
        catch (Throwable failure) { return "unavailable (" + failure.getClass().getSimpleName() + ")"; }
    }

    private static String liveFixtureDiagnostic(LiveFixture fixture) {
        var player = fixture.player();
        var level = (ServerLevel) player.level();
        BlockPos target = fixture.target();
        var chunk = level.getChunkSource().getChunkNow(target.getX() >> 4, target.getZ() >> 4);
        String blocks = chunk == null ? "unloaded" : chunk.getBlockState(target) + " / "
                + chunk.getBlockState(target.above()) + " / " + chunk.getBlockState(target.above(2));
        return "messages=" + NexusTeleportTestMessages.messages(player.getUUID())
                + ", reserved=" + NexusSpaceUnitAuthority.hasRouteReservation(player.getUUID())
                + ", active=" + NexusSpaceUnitAuthority.hasActiveRoutedEndpointLoadOrSession(player.getUUID())
                + ", alive=" + player.isAlive() + ", position=" + player.blockPosition()
                + ", targetChunkLoaded=" + (chunk != null) + ", targetBlocks=" + blocks
                + ", exactAnchorSafe=" + (chunk != null && NexusSafeLanding.isSafeLoaded(level, target.above()))
                + ", food=" + player.getFoodData().getFoodLevel()
                + ", saturation=" + player.getFoodData().getSaturationLevel()
                + ", bread=" + player.getInventory().getItem(10).getCount()
                + ", amethyst=" + player.getInventory().getItem(11).getCount();
    }

    private static void requireQuote(
            GameTestHelper helper,
            AtomicReference<Optional<NexusTeleportRouteSummary>> quoted) {
        Optional<NexusTeleportRouteSummary> result = quoted.get();
        if (result == null) throw helper.assertionException("Waiting for live route quote");
        if (result.isEmpty() || !result.orElseThrow().available()) {
            throw helper.assertionException("Live route quote was unavailable");
        }
    }

    private static LiveFixture liveFixture(GameTestHelper helper, String suffix) {
        ServerLevel level = helper.getLevel();
        BlockPos source = helper.absolutePos(new BlockPos(3, 2, 3));
        BlockPos target = source.offset(256, 0, 0);
        NexusInterfaceLifecycleGameTest.buildFunctionalArray(level, source);
        NexusInterfaceLifecycleGameTest.buildFunctionalArray(level, target);
        ChunkPos targetChunk = ChunkPos.containing(target);
        for (int chunkX = targetChunk.x() - 1; chunkX <= targetChunk.x() + 1; chunkX++) {
            for (int chunkZ = targetChunk.z() - 1; chunkZ <= targetChunk.z() + 1; chunkZ++) {
                level.getChunk(chunkX, chunkZ);
            }
        }
        var player = helper.makeMockServerPlayerInLevel();
        player.setNoGravity(true);
        player.setGameMode(GameType.SURVIVAL);
        player.setPos(source.getX() + 0.5D, source.getY() + 1.0D, source.getZ() + 0.5D);
        UUID sourceId = id(suffix + "-source");
        UUID targetId = id(suffix + "-target");
        NexusInterfaceLifecycleGameTest.putLodestone(
                level, sourceId, player.getUUID(), source, SpaceUnitVisibility.PRIVATE, Set.of());
        NexusInterfaceLifecycleGameTest.putLodestone(
                level, targetId, player.getUUID(), target, SpaceUnitVisibility.PRIVATE, Set.of());
        NexusSpaceUnitSavedData units = NexusSpaceUnitSavedData.loadCanonical(
                level.getServer().overworld().getDataStorage());
        units.rescanLodestone(level, sourceId);
        units.rescanLodestone(level, targetId);
        NexusSpaceDiscoverySavedData discovery = level.getServer().overworld().getDataStorage()
                .computeIfAbsent(NexusSpaceDiscoverySavedData.TYPE);
        discovery.markDiscovered(player.getUUID(), sourceId);
        discovery.markDiscovered(player.getUUID(), targetId);
        ItemStack bound = NexusInterfaceLifecycleGameTest.bindSingle(
                helper, player, level, source, sourceId, new ItemStack(Items.RECOVERY_COMPASS));
        player.setItemInHand(InteractionHand.MAIN_HAND, bound);
        player.getFoodData().setFoodLevel(1);
        player.getFoodData().setSaturation(0F);
        player.getInventory().setItem(10, new ItemStack(Items.BREAD, 32));
        player.getInventory().setItem(11, new ItemStack(Items.AMETHYST_SHARD, 7));
        var resolved = TeleportInterfaceItemResolver.resolve(player, InteractionHand.MAIN_HAND);
        var sourceRecord = units.get(sourceId);
        NexusSpaceUnitAuthority.clearInterfaceContext(player.getUUID());
        NexusSpaceUnitAuthority.establishInterfaceContext(
                        player, InteractionHand.MAIN_HAND,
                        NexusSpaceUnitAuthority.SOURCE_TYPE_PLAYER, player.getUUID())
                .orElseThrow(() -> helper.assertionException(
                        "Bound route fixture could not establish player context: resolved=" + resolved
                                + ", binding=" + NexusInterfaceBinding.read(bound)
                                + ", source=" + sourceRecord
                                + ", validSource="
                                + NexusSpaceUnitAuthority.validateBoundInterfaceSource(
                                        player, sourceId, false)));
        return new LiveFixture(player, targetId, target);
    }

    private static Fixture fixture(String suffix) {
        UUID player = id("commit-gametest-player-" + suffix);
        NexusTeleportRoute.Node source = node("commit-gametest-source-" + suffix, 0);
        NexusTeleportRoute.Node relay = node("commit-gametest-relay-" + suffix, 100);
        NexusTeleportRoute.Node target = node("commit-gametest-target-" + suffix, 200);
        NexusTeleportRoute route = NexusTeleportRoute.fromNodes(List.of(source, relay, target));
        var binding = new NexusTeleportRouteFingerprint.Binding(
                route, 90, 7, 3, 20, 12, 8, 0.8D,
                "allowed", "active", 100L);
        var sessions = new NexusTeleportRouteSessionStore();
        var pending = sessions.publish(player, target.id(), binding);
        var accepted = sessions.accept(player, target.id(), pending.fingerprint(), 10L, () -> binding)
                .session().orElseThrow();
        var reservations = new TeleportRouteReservationStore();
        check(NexusTeleportRouteReservationOrchestrator.start(
                reservations, player, route,
                node -> Optional.of(new TeleportRouteReservationStore.Endpoint(node.id(), 1, 20)),
                10L, () -> true), "Could not reserve route arrays");
        var loads = new NexusTeleportRouteEndpointLoadManager();
        check(loads.acquireAccepted(accepted, 10L, (node, time) -> Optional.of(new FakeTicket()))
                        == NexusTeleportRouteEndpointLoadManager.AcquireStatus.ACQUIRED,
                "Could not acquire accepted endpoint tickets");
        return new Fixture(player, source, relay, target, accepted, reservations, loads,
                new FakePayment(), new ArrayList<>(), new ArrayList<>());
    }

    private static NexusTeleportRoute.Node node(String value, int x) {
        return new NexusTeleportRoute.Node(
                id(value), SpaceUnitType.LODESTONE, Level.OVERWORLD, new BlockPos(x, 64, 0));
    }

    private static NexusTeleportRouteFingerprint.Binding binding(
            NexusTeleportRoute route,
            int foodCost,
            long expiresAt) {
        return new NexusTeleportRouteFingerprint.Binding(
                route, 90, foodCost, 3, 20, 12, 8, 0.8D,
                "allowed", "active", expiresAt);
    }

    private static UUID id(String value) {
        return UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8));
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void checkGameTest(GameTestHelper helper, boolean condition, String message) {
        if (!condition) throw helper.assertionException(message);
    }

    private static final class FakeTicket implements NexusTeleportRouteEndpointLoadManager.Ticket {
        @Override public boolean ready() { return true; }
        @Override public boolean failed(long gameTime) { return false; }
        @Override public void close() { }
    }

    private static final class FakePayment implements NexusTeleportRouteCommitTransaction.Payment {
        private boolean accept = true;
        private NexusTeleportRouteCommitTransaction.Cost requested;
        private int deductCount;
        private int rollbackCount;

        @Override public boolean deduct(NexusTeleportRouteCommitTransaction.Cost cost) {
            requested = cost;
            deductCount++;
            return accept;
        }

        @Override public void rollback() { rollbackCount++; }
    }

    private record Fixture(
            UUID player,
            NexusTeleportRoute.Node source,
            NexusTeleportRoute.Node relay,
            NexusTeleportRoute.Node target,
            NexusTeleportRouteSessionStore.AcceptedSession accepted,
            TeleportRouteReservationStore reservations,
            NexusTeleportRouteEndpointLoadManager loads,
            FakePayment payment,
            List<NexusTeleportRoute.Node> usedArrays,
            List<NexusTeleportRouteCommitTransaction.Audit> audits) {
        NexusTeleportRouteCommitTransaction.Result commit(boolean landing) {
            return NexusTeleportRouteCommitTransaction.commit(
                    accepted, 20L, reservations, loads, payment, () -> landing,
                    usedArrays::addAll, audits::add);
        }
    }

    private record LiveFixture(
            net.minecraft.server.level.ServerPlayer player,
            UUID targetId,
            BlockPos target) {
    }
}
