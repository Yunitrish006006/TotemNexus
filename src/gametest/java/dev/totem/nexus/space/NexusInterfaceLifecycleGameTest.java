package dev.totem.nexus.space;

import dev.totem.core.api.v1.manual.TotemManualAssembler;
import dev.totem.nexus.network.SpaceUnitMapPayload;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.item.component.MapPostProcessing;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.maps.MapDecoration;
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.StreamSupport;

/** Server integration coverage for durable interfaces and Nexus-owned vanilla maps. */
public final class NexusInterfaceLifecycleGameTest {
    @GameTest(maxTicks = 100, structure = "totem-nexus-gametest:map_landing_region")
    public void destinationPagesReachBeyond128AndRejectChangedHeldMap(GameTestHelper helper) {
        var level = helper.getLevel();
        var player = helper.makeMockServerPlayerInLevel();
        var friend = helper.makeMockServerPlayerInLevel();
        friend.setPos(123.25, 75, -67.25);
        var friendships = level.getServer().overworld().getDataStorage().computeIfAbsent(NexusFriendSavedData.TYPE);
        friendships.inviteOrAccept(player.getUUID(), friend.getUUID());
        friendships.inviteOrAccept(friend.getUUID(), player.getUUID());
        var anchor = helper.absolutePos(new BlockPos(3, 2, 4));
        buildFunctionalArray(level, anchor);
        UUID sourceId = UUID.randomUUID();
        putLodestone(level, sourceId, player.getUUID(), anchor, SpaceUnitVisibility.PRIVATE, Set.of());
        var discovery = NexusSpaceDiscoverySavedData.loadCanonical(level.getServer().overworld().getDataStorage());
        discovery.markDiscovered(player.getUUID(), sourceId);
        var expected = new java.util.HashSet<UUID>(); expected.add(sourceId); expected.add(friend.getUUID());
        for (int i = 0; i < 130; i++) {
            UUID id = UUID.randomUUID(); expected.add(id);
            var destination = anchor.offset(10 + i % 13, 0, 10 + i / 13);
            level.setBlockAndUpdate(destination, Blocks.LODESTONE.defaultBlockState());
            putLodestone(level, id, player.getUUID(), destination, SpaceUnitVisibility.PRIVATE, Set.of());
            discovery.markDiscovered(player.getUUID(), id);
        }
        var map = NexusMapLifecycleAuthority.createExactCenteredMap(
                level, anchor, sourceId, new ItemStack(Items.MAP)).orElseThrow();
        player.setItemInHand(InteractionHand.MAIN_HAND, map);
        player.setPos(Vec3.atCenterOf(anchor.above()));
        try {
            net.fabricmc.fabric.api.event.player.UseItemCallback.EVENT.invoker().interact(player, level, InteractionHand.MAIN_HAND);
            var context = NexusSpaceUnitAuthority.currentInterfaceContext(player).orElseThrow();
            if (!NexusSpaceUnitAuthority.acquireDestinationPageRequest(player)
                    || NexusSpaceUnitAuthority.acquireDestinationPageRequest(player))
                helper.fail("Page request burst was not throttled");
            var firstRequest = new dev.totem.nexus.network.RequestMapDestinationPagePayload(UUID.randomUUID(),
                    context.sourceType(), context.sourceId(), context.mapId().id(), null);
            var first = NexusSpaceUnitAuthority.destinationPage(player, firstRequest).orElseThrow();
            if (first.map().entries().size() != 128 || first.nextAfter() == null || !first.matches(firstRequest))
                helper.fail("First destination page is not bounded or correlated: size=" + first.map().entries().size() + ", next=" + first.nextAfter());
            var secondRequest = new dev.totem.nexus.network.RequestMapDestinationPagePayload(UUID.randomUUID(),
                    context.sourceType(), context.sourceId(), context.mapId().id(), first.nextAfter());
            var second = NexusSpaceUnitAuthority.destinationPage(player, secondRequest).orElseThrow();
            var actual = new java.util.HashSet<UUID>();
            first.map().entries().forEach(e -> actual.add(e.id()));
            second.map().entries().forEach(e -> { if (!actual.add(e.id())) helper.fail("Repeated destination across pages"); });
            if (!actual.equals(expected) || second.nextAfter() != null) helper.fail("Pages lost known destinations");
            var friendEntry = java.util.stream.Stream.concat(first.map().entries().stream(), second.map().entries().stream())
                    .filter(e -> e.id().equals(friend.getUUID())).findFirst().orElseThrow();
            if (friendEntry.x() != 96 || friendEntry.y() != 72 || friendEntry.z() != -96)
                helper.fail("Page exposed precise friend coordinates");
            var wrongMap = new dev.totem.nexus.network.RequestMapDestinationPagePayload(UUID.randomUUID(),
                    context.sourceType(), context.sourceId(), context.mapId().id() + 1, null);
            if (NexusSpaceUnitAuthority.destinationPage(player, wrongMap).isPresent()) helper.fail("Wrong MapId authorized page");
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            if (NexusSpaceUnitAuthority.destinationPage(player, secondRequest).isPresent()) helper.fail("Removed held map authorized page");
            helper.succeed();
        } finally { NexusSpaceUnitAuthority.clearInterfaceContext(player.getUUID()); friendships.removeRelationship(player.getUUID(), friend.getUUID()); friend.discard(); player.discard(); }
    }

    @GameTest(maxTicks = 300, environment = "totem-nexus-gametest:compass_teleport")
    public void friendTeleportCompletesFromPlayerSource(GameTestHelper helper) {
        verifyFriendTeleport(helper, false);
    }

    @GameTest(maxTicks = 400, environment = "totem-nexus-gametest:compass_teleport", structure = "totem-nexus-gametest:map_landing_region")
    public void unpaintedMapCanTeleportToCompassAuthorizedOnlineFriend(GameTestHelper helper) {
        verifyFriendTeleport(helper, true);
    }

    private static void verifyFriendTeleport(GameTestHelper helper, boolean useMap) {
        ServerLevel level = helper.getLevel();
        var player = helper.makeMockServerPlayerInLevel();
        var friend = helper.makeMockServerPlayerInLevel();
        BlockPos source = helper.absolutePos(useMap ? new BlockPos(54, 2, 64) : new BlockPos(3, 2, 4));
        BlockPos target = helper.absolutePos(useMap ? new BlockPos(64, 2, 64) : new BlockPos(13, 2, 4));
        buildFunctionalArray(level, source);
        buildFunctionalArray(level, target);
        UUID id = UUID.randomUUID();
        putLodestone(level, id, player.getUUID(), source, SpaceUnitVisibility.PRIVATE, Set.of());
        NexusSpaceDiscoverySavedData.loadCanonical(level.getServer().overworld().getDataStorage())
                .markDiscovered(player.getUUID(), id);
        var friends = level.getServer().overworld().getDataStorage().computeIfAbsent(NexusFriendSavedData.TYPE);
        friends.inviteOrAccept(player.getUUID(), friend.getUUID());
        friends.inviteOrAccept(friend.getUUID(), player.getUUID());
        player.setPos(Vec3.atCenterOf(source.above())); player.setNoGravity(true);
        friend.setPos(Vec3.atCenterOf(target.above())); friend.setNoGravity(true);
        player.getAbilities().instabuild = true;
        ItemStack stack;
        if (useMap) {
            stack = NexusMapLifecycleAuthority.createExactCenteredMap(
                    level, source, id, new ItemStack(Items.MAP)).orElseThrow();
            for (int x = target.getX() - 48; x <= target.getX() + 48; x++)
                for (int z = target.getZ() - 48; z <= target.getZ() + 48; z++) {
                    var floor = new BlockPos(x, target.getY(), z);
                    if (!floor.equals(source) && !floor.equals(target)) level.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
                    level.setBlockAndUpdate(floor.above(), Blocks.AIR.defaultBlockState());
                    level.setBlockAndUpdate(floor.above(2), Blocks.AIR.defaultBlockState());
                }
        } else {
            stack = new ItemStack(Items.COMPASS);
            NexusInterfaceBinding.write(stack, level, source, id);
        }
        if (useMap) {
            buildFunctionalArray(level, source);
            buildFunctionalArray(level, target);
        }
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        Vec3 original = player.position();
        NexusSpaceUnitAuthority.establishInterfaceContext(player, InteractionHand.MAIN_HAND, "player", player.getUUID())
                .orElseThrow(() -> helper.assertionException("Friend fixture could not establish held interface context"));
        if (useMap) {
            var payload = NexusSpaceUnitAuthority.currentMapPayload(player)
                    .orElseThrow(() -> helper.assertionException("Friend fixture could not project current MapId payload"));
            var entry = payload.entries().stream().filter(value -> value.id().equals(friend.getUUID())).findFirst()
                    .orElseThrow(() -> helper.assertionException("Current MapId payload omitted an authorized online friend"));
            if (Math.floorMod(entry.x(), 64) != 32 || Math.floorMod(entry.y(), 16) != 8
                    || Math.floorMod(entry.z(), 64) != 32)
                throw helper.assertionException("Map friend payload exposed precise coordinates");
        }
        NexusSpaceUnitAuthority.startTeleport(player, "player", player.getUUID(), friend.getUUID());
        if (!NexusSpaceUnitAuthority.hasActiveTeleportSession(player.getUUID())) throw helper.assertionException("Friend teleport did not start");
        helper.succeedWhen(() -> {
            if (NexusSpaceUnitAuthority.hasActiveTeleportSession(player.getUUID())) throw helper.assertionException("Waiting for friend teleport");
            if (player.position().equals(original) || !NexusSafeLanding.isSafeLoaded(level, player.blockPosition()))
                throw helper.assertionException("Friend teleport did not complete at safe loaded ground");
            friends.removeRelationship(player.getUUID(), friend.getUUID());
            NexusSpaceUnitAuthority.clearInterfaceContext(player.getUUID());
            friend.discard(); player.discard();
        });
    }

    @GameTest(maxTicks = 30)
    public void clickingLodestoneUsesLodestoneAndAirUseUsesPlayer(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var player = helper.makeMockServerPlayerInLevel();
        BlockPos pos = helper.absolutePos(new BlockPos(3, 2, 3));
        UUID id = UUID.randomUUID();
        level.setBlockAndUpdate(pos, Blocks.LODESTONE.defaultBlockState());
        putLodestone(level, id, player.getUUID(), pos, SpaceUnitVisibility.PRIVATE, Set.of());
        NexusSpaceDiscoverySavedData.loadCanonical(level.getServer().overworld().getDataStorage())
                .markDiscovered(player.getUUID(), id);
        player.setPos(Vec3.atCenterOf(pos.above()));
        player.getAbilities().instabuild = false;
        try {
            for (var item : new net.minecraft.world.item.Item[]{Items.COMPASS, Items.RECOVERY_COMPASS}) {
                ItemStack stack = new ItemStack(item);
                NexusInterfaceBinding.write(stack, level, pos, id);
                player.setItemInHand(InteractionHand.MAIN_HAND, stack);
                activateLodestone(player, level, InteractionHand.MAIN_HAND, pos);
                var clicked = NexusSpaceUnitAuthority.currentInterfaceContext(player).orElseThrow();
                if (!clicked.matchesSource("lodestone", id)) throw helper.assertionException("Lodestone click became player source");
                var map = NexusSpaceUnitAuthority.currentMapPayload(player).orElseThrow();
                if (!map.sourceType().equals("lodestone") || map.sourceX() != pos.getX()
                        || map.sourceY() != pos.getY()) throw helper.assertionException("Click payload lost lodestone origin");
                net.fabricmc.fabric.api.event.player.UseItemCallback.EVENT.invoker()
                        .interact(player, level, InteractionHand.MAIN_HAND);
                var portable = NexusSpaceUnitAuthority.currentInterfaceContext(player).orElseThrow();
                if (!portable.matchesSource("player", player.getUUID())) throw helper.assertionException("Air use retained lodestone source");
                map = NexusSpaceUnitAuthority.currentMapPayload(player).orElseThrow();
                if (map.sourceY() != player.blockPosition().getY()) throw helper.assertionException("Air payload lost player position");
            }
            helper.succeed();
        } finally { NexusSpaceUnitAuthority.clearInterfaceContext(player.getUUID()); player.discard(); }
    }

    @GameTest(maxTicks = 260, environment = "totem-nexus-gametest:compass_teleport")
    public void boundCompassStartsAndCompletesServerAuthoritativeTeleport(GameTestHelper helper) {
        verifyBoundInterfaceTeleport(helper, new ItemStack(Items.COMPASS));
    }

    @GameTest(maxTicks = 260, environment = "totem-nexus-gametest:map_teleport", structure = "totem-nexus-gametest:map_landing_region")
    public void previouslyIssuedValidNexusMapStartsAndCompletesServerAuthoritativeTeleport(GameTestHelper helper) {
        verifyBoundInterfaceTeleport(helper, new ItemStack(Items.MAP));
    }

    @GameTest(maxTicks = 260, environment = "totem-nexus-gametest:map_teleport", structure = "totem-nexus-gametest:map_landing_region")
    public void boundMapReopensAndTeleportsAfterOriginalLodestoneDestroyed(GameTestHelper helper) {
        verifyBoundInterfaceTeleport(helper, new ItemStack(Items.MAP), false, true, false);
    }

    @GameTest(maxTicks = 260, environment = "totem-nexus-gametest:map_teleport", structure = "totem-nexus-gametest:map_landing_region")
    public void destroyingOriginalLodestoneDuringMapTeleportDoesNotCancelIt(GameTestHelper helper) {
        verifyBoundInterfaceTeleport(helper, new ItemStack(Items.MAP), false, false, true);
    }

    @GameTest(maxTicks = 30, environment = "totem-nexus-gametest:map_teleport", structure = "totem-nexus-gametest:map_landing_region")
    public void independentMapTeleportCancelsWhenHeldMapChanges(GameTestHelper helper) {
        verifyBoundInterfaceTeleport(helper, new ItemStack(Items.MAP), false, true, false, "held_map");
    }

    @GameTest(maxTicks = 30, environment = "totem-nexus-gametest:map_teleport", structure = "totem-nexus-gametest:map_landing_region")
    public void independentMapTeleportCancelsWhenDestinationDestroyed(GameTestHelper helper) {
        verifyBoundInterfaceTeleport(helper, new ItemStack(Items.MAP), false, true, false, "disabled_target");
    }

    @GameTest(maxTicks = 30, environment = "totem-nexus-gametest:map_teleport", structure = "totem-nexus-gametest:map_landing_region")
    public void independentMapTeleportCancelsWhenDestinationBecomesPrivate(GameTestHelper helper) {
        verifyBoundInterfaceTeleport(helper, new ItemStack(Items.MAP), false, true, false, "private_target");
    }

    @GameTest(maxTicks = 30)
    public void independentMapStillRequiresServerBindingAndDoesNotUnbindCompasses(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var player = helper.makeMockServerPlayerInLevel();
        player.getAbilities().instabuild = false;
        BlockPos anchor = helper.absolutePos(new BlockPos(3, 2, 3));
        level.setBlockAndUpdate(anchor, Blocks.LODESTONE.defaultBlockState());
        UUID origin = UUID.randomUUID();
        putLodestone(level, origin, player.getUUID(), anchor, SpaceUnitVisibility.PRIVATE, Set.of());
        player.setPos(Vec3.atCenterOf(anchor.above()));
        ItemStack map = bindSingle(helper, player, level, anchor, origin, new ItemStack(Items.MAP));
        level.setBlockAndUpdate(anchor, Blocks.AIR.defaultBlockState());
        NexusSpaceUnitSavedData.loadCanonical(level.getServer().overworld().getDataStorage())
                .disableLodestone(origin, level.getGameTime());
        try {
            player.setItemInHand(InteractionHand.MAIN_HAND, map.copy());
            if (NexusSpaceUnitAuthority.establishInterfaceContext(player, InteractionHand.MAIN_HAND,
                    "player", player.getUUID()).isEmpty())
                throw helper.assertionException("Registered map failed independent portable validation");
            ItemStack forged = map.copy(); NexusInterfaceBinding.writeIdentity(forged, UUID.randomUUID());
            player.setItemInHand(InteractionHand.MAIN_HAND, forged);
            var forgedContext = NexusSpaceUnitAuthority.establishInterfaceContext(player, InteractionHand.MAIN_HAND,
                    "player", player.getUUID()).orElse(null);
            if (forgedContext == null || forgedContext.boundUnitId() != null
                    || !forgedContext.mapId().equals(map.get(DataComponents.MAP_ID)))
                throw helper.assertionException("Item-carried map identity affected MapId authority");
            ItemStack unregistered = map.copy();
            unregistered.set(DataComponents.MAP_ID, unusedMapId(level));
            player.setItemInHand(InteractionHand.MAIN_HAND, unregistered);
            if (TeleportInterfaceItemResolver.resolve(player, InteractionHand.MAIN_HAND).isPresent())
                throw helper.assertionException("MapId without native map data was accepted");
            ItemStack compass = new ItemStack(Items.COMPASS);
            NexusInterfaceBinding.write(compass, level, anchor, origin);
            player.setItemInHand(InteractionHand.MAIN_HAND, compass);
            if (NexusSpaceUnitAuthority.establishInterfaceContext(player, InteractionHand.MAIN_HAND,
                    "player", player.getUUID()).isPresent()
                    || new NexusTeleportInterfaceAuthority(new TeleportInterfaceSessionStore())
                    .establishPlayerAnchor(player, InteractionHand.MAIN_HAND).isPresent())
                throw helper.assertionException("Map exception changed compass live-origin requirement");
            helper.succeed();
        } finally { NexusSpaceUnitAuthority.clearInterfaceContext(player.getUUID()); player.discard(); }
    }

    @GameTest(maxTicks = 400, environment = "totem-nexus-gametest:map_teleport", structure = "totem-nexus-gametest:map_landing_region")
    public void mapCountdownSurvivesCoverageLossWithDiscoveryProof(GameTestHelper helper) {
        verifyBoundInterfaceTeleport(helper, new ItemStack(Items.MAP), false, true, false, "coverage_to_discovery");
    }

    @GameTest(maxTicks = 400, environment = "totem-nexus-gametest:map_teleport", structure = "totem-nexus-gametest:map_landing_region")
    public void mapCountdownSurvivesDiscoveryLossWithCoverageProof(GameTestHelper helper) {
        verifyBoundInterfaceTeleport(helper, new ItemStack(Items.MAP), false, true, false, "discovery_to_coverage");
    }

    @GameTest(maxTicks = 30, environment = "totem-nexus-gametest:map_teleport", structure = "totem-nexus-gametest:map_landing_region")
    public void independentMapTeleportCancelsWhenDestinationIsNoLongerDrawn(GameTestHelper helper) {
        verifyBoundInterfaceTeleport(helper, new ItemStack(Items.MAP), false, true, false, "erased_coverage");
    }

    @GameTest(maxTicks = 30, environment = "totem-nexus-gametest:changed_interface_cancel")
    public void changingTheInitiatingCompassCancelsItsActiveTeleportSession(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos source = helper.absolutePos(new BlockPos(3, 2, 4));
        BlockPos target = helper.absolutePos(new BlockPos(13, 2, 4));
        buildFunctionalArray(level, source);
        buildFunctionalArray(level, target);
        var player = helper.makeMockServerPlayerInLevel();
        player.getAbilities().instabuild = false;
        player.setNoGravity(true);
        player.setPos(source.getX() + 0.5D, source.getY() + 1.0D, source.getZ() + 0.5D);
        UUID sourceId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        putLodestone(level, sourceId, player.getUUID(), source, SpaceUnitVisibility.PRIVATE, Set.of());
        putLodestone(level, targetId, player.getUUID(), target, SpaceUnitVisibility.PRIVATE, Set.of());
        var discovery = level.getServer().overworld().getDataStorage()
                .computeIfAbsent(NexusSpaceDiscoverySavedData.TYPE);
        discovery.markDiscovered(player.getUUID(), sourceId);
        discovery.markDiscovered(player.getUUID(), targetId);
        ItemStack compass = bindSingle(helper, player, level, source, sourceId, new ItemStack(Items.COMPASS));
        player.setItemInHand(InteractionHand.MAIN_HAND, compass);
        player.getAbilities().instabuild = true;
        if (NexusSpaceUnitAuthority.establishInterfaceContext(
                player, InteractionHand.MAIN_HAND, NexusSpaceUnitAuthority.SOURCE_TYPE_LODESTONE, sourceId).isEmpty()) {
            player.discard();
            helper.fail("Bound compass did not establish a teleport interface context");
            return;
        }
        NexusSpaceUnitAuthority.startTeleport(
                player, NexusSpaceUnitAuthority.SOURCE_TYPE_LODESTONE, sourceId, targetId);
        if (!NexusSpaceUnitAuthority.hasActiveTeleportSession(player.getUUID())) {
            player.discard();
            helper.fail("Valid compass teleport did not start before changed-item cancellation");
            return;
        }
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
        helper.startSequence().thenExecuteAfter(2, () -> {
            if (NexusSpaceUnitAuthority.hasActiveTeleportSession(player.getUUID())) {
                player.discard();
                helper.fail("Teleport session survived replacement of its initiating compass");
                return;
            }
            if (player.blockPosition().closerThan(target, 3.0D)) {
                player.discard();
                helper.fail("Changed-item cancellation still moved the player to the target");
                return;
            }
            player.discard();
            helper.succeed();
        });
    }

    @GameTest(maxTicks = 20)
    public void allFourInterfacesBindDiscoverManageAndInviteUnderServerAuthority(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos anchor = helper.absolutePos(new BlockPos(3, 2, 3));
        BlockPos discoveredAnchor = anchor.offset(2, 0, 0);
        level.setBlockAndUpdate(anchor, Blocks.LODESTONE.defaultBlockState());
        level.setBlockAndUpdate(discoveredAnchor, Blocks.LODESTONE.defaultBlockState());
        var owner = helper.makeMockServerPlayerInLevel();
        var targetPlayer = helper.makeMockServerPlayerInLevel();
        owner.getAbilities().instabuild = false;
        owner.setPos(anchor.getX() + 0.5D, anchor.getY() + 1.0D, anchor.getZ() + 0.5D);
        UUID sourceId = UUID.randomUUID();
        UUID discoveredId = UUID.randomUUID();
        putLodestone(level, sourceId, owner.getUUID(), anchor, SpaceUnitVisibility.PRIVATE, Set.of());
        putLodestone(level, discoveredId, owner.getUUID(), discoveredAnchor, SpaceUnitVisibility.PUBLIC, Set.of());
        var discovery = level.getServer().overworld().getDataStorage()
                .computeIfAbsent(NexusSpaceDiscoverySavedData.TYPE);
        discovery.markDiscovered(owner.getUUID(), sourceId);

        ItemStack compass = bindSingle(helper, owner, level, anchor, sourceId, new ItemStack(Items.COMPASS));
        ItemStack recovery = new ItemStack(Items.RECOVERY_COMPASS);
        recovery.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        recovery = bindSingle(helper, owner, level, anchor, sourceId, recovery);
        ItemStack book = bindSingle(helper, owner, level, anchor, sourceId, new ItemStack(Items.BOOK));
        ItemStack nexusMap = bindSingle(helper, owner, level, anchor, sourceId, new ItemStack(Items.MAP));
        java.util.List<ItemStack> interfaces = java.util.List.of(compass.copy(), recovery.copy(), book.copy(), nexusMap.copy());

        if (compass.get(DataComponents.LODESTONE_TRACKER) == null
                || !Boolean.TRUE.equals(recovery.get(DataComponents.ENCHANTMENT_GLINT_OVERRIDE))
                || !book.is(Items.BOOK) || !nexusMap.is(Items.FILLED_MAP)
                || interfaces.stream().anyMatch(stack -> stack.get(DataComponents.CUSTOM_NAME) == null)) {
            helper.fail("Binding changed native interface identity or unrelated components");
            return;
        }

        var units = level.getServer().overworld().getDataStorage().computeIfAbsent(NexusSpaceUnitSavedData.TYPE);
        NexusFriendSavedData friends = level.getServer().overworld().getDataStorage()
                .computeIfAbsent(NexusFriendSavedData.TYPE);
        for (ItemStack bound : interfaces) {
            owner.setItemInHand(InteractionHand.MAIN_HAND, bound.copy());
            var resolved = TeleportInterfaceItemResolver.resolve(owner, InteractionHand.MAIN_HAND).orElse(null);
            boolean map = bound.is(Items.FILLED_MAP);
            String contextSourceType = map ? NexusSpaceUnitAuthority.SOURCE_TYPE_PLAYER
                    : NexusSpaceUnitAuthority.SOURCE_TYPE_LODESTONE;
            UUID contextSourceId = map ? owner.getUUID() : sourceId;
            if (resolved == null || (map ? resolved.boundUnitId() != null : !sourceId.equals(resolved.boundUnitId()))
                    || NexusSpaceUnitAuthority.establishInterfaceContext(
                    owner, InteractionHand.MAIN_HAND, contextSourceType, contextSourceId).isEmpty()
                    || !NexusSpaceUnitAuthority.requireManagementCapability(
                    owner, contextSourceType, contextSourceId)
                    || !NexusSpaceUnitAuthority.requireManagementCapability(owner)) {
                helper.fail("A supported bound interface could not establish its management/friend context");
                return;
            }
            if (!resolved.type().canSelectTeleportDestination()) {
                NexusSpaceUnitAuthority.startTeleport(owner,
                        NexusSpaceUnitAuthority.SOURCE_TYPE_LODESTONE, sourceId, discoveredId);
                if (NexusSpaceUnitAuthority.hasActiveTeleportSession(owner.getUUID())) {
                    helper.fail("A management-only interface started a forged teleport session");
                    return;
                }
            }

            String managedName = "Managed " + resolved.type().id();
            NexusSpaceUnitAuthority.setLodestoneName(
                    owner, contextSourceType, contextSourceId, sourceId, managedName);
            if (!units.get(sourceId).map(NexusSpaceUnitRecord::name).filter(managedName::equals).isPresent()) {
                helper.fail("A supported bound interface could not perform a management action");
                return;
            }

            friends.removeRelationship(owner.getUUID(), targetPlayer.getUUID());
            NexusSpaceUnitAuthority.handlePlayerInterfaceActivation(
                    owner, targetPlayer, InteractionHand.MAIN_HAND, resolved);
            if (!friends.outgoingInviteTargets(owner.getUUID()).contains(targetPlayer.getUUID())) {
                helper.fail("A supported bound interface could not perform the friend action");
                return;
            }

            discovery.removeDiscovered(owner.getUUID(), discoveredId);
            NexusSpaceUnitAuthority.handleLodestoneActivation(
                    owner, level, InteractionHand.MAIN_HAND, discoveredAnchor, resolved);
            if (!discovery.hasDiscovered(owner.getUUID(), discoveredId)) {
                helper.fail("A supported bound interface could not discover an accessible lodestone");
                return;
            }
            if (map) {
                NexusSpaceUnitAuthority.handleLodestoneActivation(
                        owner, level, InteractionHand.MAIN_HAND, discoveredAnchor, resolved);
                var selectedSource = NexusSpaceUnitAuthority.currentInterfaceContext(owner).orElse(null);
                var selectedMap = NexusSpaceUnitAuthority.currentMapPayload(owner).orElse(null);
                if (selectedSource == null || !selectedSource.matchesSource(
                        NexusSpaceUnitAuthority.SOURCE_TYPE_LODESTONE, discoveredId)
                        || selectedMap == null
                        || !selectedMap.sourceType().equals(NexusSpaceUnitAuthority.SOURCE_TYPE_LODESTONE)
                        || !selectedMap.sourceUnitId().equals(discoveredId)) {
                    helper.fail("An explored lodestone clicked with a filled map did not become the map source");
                    return;
                }
            }
            NexusSpaceUnitAuthority.clearInterfaceContext(owner.getUUID());
        }
        owner.discard();
        targetPlayer.discard();
        helper.succeed();
    }

    @GameTest(maxTicks = 20)
    public void bindingSplitsSurvivalBookPreservesCreativeSourceAndDoesNotDuplicateSameBinding(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos anchor = helper.absolutePos(new BlockPos(4, 2, 4));
        level.setBlockAndUpdate(anchor, Blocks.LODESTONE.defaultBlockState());
        var player = helper.makeMockServerPlayerInLevel();
        player.getAbilities().instabuild = false;
        UUID unitId = UUID.randomUUID();
        putLodestone(level, unitId, player.getUUID(), anchor, SpaceUnitVisibility.PRIVATE, Set.of());

        ItemStack books = new ItemStack(Items.BOOK, 3);
        books.set(DataComponents.CUSTOM_NAME, Component.literal("Component-Preserving Book"));
        player.setItemInHand(InteractionHand.MAIN_HAND, books);
        var input = TeleportInterfaceItemResolver.resolveRegistrationInput(player, InteractionHand.MAIN_HAND).orElseThrow();
        if (!NexusSpaceUnitAuthority.bindInterface(
                player, InteractionHand.MAIN_HAND, books, input, level, anchor, unitId)
                || books.getCount() != 2 || NexusInterfaceBinding.read(books) != null) {
            helper.fail("Survival book stack was not split exactly once");
            return;
        }
        ItemStack boundBook = findBound(player, Items.BOOK, unitId);
        if (boundBook == null || !Component.literal("Component-Preserving Book")
                .equals(boundBook.get(DataComponents.CUSTOM_NAME))) {
            helper.fail("Split book did not retain components and binding");
            return;
        }

        player.setItemInHand(InteractionHand.MAIN_HAND, boundBook);
        int beforeSameBound = countBound(player, unitId);
        var sameInput = TeleportInterfaceItemResolver.resolveRegistrationInput(player, InteractionHand.MAIN_HAND).orElseThrow();
        if (!NexusSpaceUnitAuthority.bindInterface(
                player, InteractionHand.MAIN_HAND, boundBook, sameInput, level, anchor, unitId)
                || countBound(player, unitId) != beforeSameBound) {
            helper.fail("Rebinding the same item duplicated a bound copy");
            return;
        }

        player.getInventory().clearContent();
        player.getAbilities().instabuild = true;
        ItemStack creativeBooks = new ItemStack(Items.BOOK, 3);
        creativeBooks.set(DataComponents.CUSTOM_NAME, Component.literal("Creative Source"));
        player.setItemInHand(InteractionHand.MAIN_HAND, creativeBooks);
        var creativeInput = TeleportInterfaceItemResolver.resolveRegistrationInput(player, InteractionHand.MAIN_HAND).orElseThrow();
        if (!NexusSpaceUnitAuthority.bindInterface(
                player, InteractionHand.MAIN_HAND, creativeBooks, creativeInput, level, anchor, unitId)
                || creativeBooks.getCount() != 3 || NexusInterfaceBinding.read(creativeBooks) != null
                || countBound(player, unitId) != 1) {
            helper.fail("Creative binding changed its source stack or failed to give exactly one bound copy");
            return;
        }
        ItemStack creativeBound = findBound(player, Items.BOOK, unitId);
        if (creativeBound == null || !Component.literal("Creative Source")
                .equals(creativeBound.get(DataComponents.CUSTOM_NAME))) {
            helper.fail("Creative binding did not preserve the bound copy's native components");
            return;
        }
        player.discard();
        helper.succeed();
    }

    @GameTest(maxTicks = 20)
    public void plainBookUsePrioritizesManualWhileCrouchingRoutesToNexus(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos manualAnchor = helper.absolutePos(new BlockPos(2, 2, 2));
        BlockPos nexusAnchor = helper.absolutePos(new BlockPos(6, 2, 2));
        level.setBlockAndUpdate(manualAnchor, Blocks.LODESTONE.defaultBlockState());
        level.setBlockAndUpdate(nexusAnchor, Blocks.LODESTONE.defaultBlockState());
        var player = helper.makeMockServerPlayerInLevel();
        player.getAbilities().instabuild = false;
        var units = level.getServer().overworld().getDataStorage().computeIfAbsent(NexusSpaceUnitSavedData.TYPE);
        try {
            player.setPos(manualAnchor.getX() + 0.5D, manualAnchor.getY() + 1.0D, manualAnchor.getZ() + 0.5D);
            player.setShiftKeyDown(false);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BOOK));
            if (activateLodestone(player, level, InteractionHand.MAIN_HAND, manualAnchor)
                    != net.minecraft.world.InteractionResult.SUCCESS
                    || !TotemManualAssembler.isCanonical(player.getMainHandItem())
                    || units.getLodestone(level.dimension(), manualAnchor).isPresent()
                    || TeleportInterfaceItemResolver.resolveRegistrationInput(
                    player, InteractionHand.MAIN_HAND).isPresent()) {
                helper.fail("Normal plain-book use did not remain the manual acquisition path");
                return;
            }

            player.getInventory().clearContent();
            player.setPos(nexusAnchor.getX() + 0.5D, nexusAnchor.getY() + 1.0D, nexusAnchor.getZ() + 0.5D);
            player.setShiftKeyDown(true);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BOOK));
            if (activateLodestone(player, level, InteractionHand.MAIN_HAND, nexusAnchor)
                    != net.minecraft.world.InteractionResult.SUCCESS
                    || !player.getMainHandItem().is(Items.BOOK)
                    || TotemManualAssembler.isCanonical(player.getMainHandItem())
                    || units.getLodestone(level.dimension(), nexusAnchor).isPresent()) {
                helper.fail("Crouching plain-book use did not enter the pending Nexus path");
                return;
            }

            NexusSpaceUnitAuthority.confirmLodestoneRegistration(
                    player, level.dimension().identifier().toString(),
                    nexusAnchor.getX(), nexusAnchor.getY(), nexusAnchor.getZ());
            UUID unitId = units.getLodestone(level.dimension(), nexusAnchor)
                    .map(NexusSpaceUnitRecord::id).orElse(null);
            if (unitId == null || !unitId.equals(NexusInterfaceBinding.read(player.getMainHandItem()))) {
                helper.fail("Crouching plain-book confirmation did not bind the Nexus interface");
                return;
            }
            helper.succeed();
        } finally {
            player.setShiftKeyDown(false);
            player.discard();
        }
    }

    @GameTest(maxTicks = 20)
    public void pendingRegistrationRejectsChangedHeldIdentityAndReplay(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos anchor = helper.absolutePos(new BlockPos(7, 2, 7));
        level.setBlockAndUpdate(anchor, Blocks.LODESTONE.defaultBlockState());
        var player = helper.makeMockServerPlayerInLevel();
        player.getAbilities().instabuild = false;
        player.setPos(anchor.getX() + 0.5D, anchor.getY() + 1.0D, anchor.getZ() + 0.5D);
        ItemStack initiatingCompass = new ItemStack(Items.COMPASS);
        player.setItemInHand(InteractionHand.MAIN_HAND, initiatingCompass);
        var units = level.getServer().overworld().getDataStorage().computeIfAbsent(NexusSpaceUnitSavedData.TYPE);
        try {
            if (activateLodestone(player, level, InteractionHand.MAIN_HAND, anchor)
                    != net.minecraft.world.InteractionResult.SUCCESS
                    || units.getLodestone(level.dimension(), anchor).isPresent()
                    || NexusInterfaceBinding.read(initiatingCompass) != null) {
                helper.fail("Initial interaction did not create an unconsumed pending registration");
                return;
            }

            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.RECOVERY_COMPASS));
            confirmRegistration(player, level, anchor);
            if (units.getLodestone(level.dimension(), anchor).isPresent()
                    || NexusInterfaceBinding.read(player.getMainHandItem()) != null) {
                helper.fail("A changed held identity consumed stale pending registration");
                return;
            }

            player.setItemInHand(InteractionHand.MAIN_HAND, initiatingCompass);
            confirmRegistration(player, level, anchor);
            if (units.getLodestone(level.dimension(), anchor).isPresent()
                    || NexusInterfaceBinding.read(initiatingCompass) != null) {
                helper.fail("A replay recreated or consumed invalidated pending registration");
                return;
            }
            helper.succeed();
        } finally {
            player.discard();
        }
    }

    @GameTest(maxTicks = 20)
    public void copiedForgedAndRevokedBindingsNeverGrantServerAuthority(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos anchor = helper.absolutePos(new BlockPos(5, 2, 5));
        level.setBlockAndUpdate(anchor, Blocks.LODESTONE.defaultBlockState());
        var owner = helper.makeMockServerPlayerInLevel();
        var viewer = helper.makeMockServerPlayerInLevel();
        var target = helper.makeMockServerPlayerInLevel();
        owner.getAbilities().instabuild = false;
        viewer.setPos(anchor.getX() + 0.5D, anchor.getY() + 1.0D, anchor.getZ() + 0.5D);
        UUID sourceId = UUID.randomUUID();
        putLodestone(level, sourceId, owner.getUUID(), anchor, SpaceUnitVisibility.PRIVATE, Set.of());

        ItemStack compass = bindSingle(helper, owner, level, anchor, sourceId, new ItemStack(Items.COMPASS));
        ItemStack recovery = bindSingle(helper, owner, level, anchor, sourceId, new ItemStack(Items.RECOVERY_COMPASS));
        ItemStack book = bindSingle(helper, owner, level, anchor, sourceId, new ItemStack(Items.BOOK));
        ItemStack map = bindSingle(helper, owner, level, anchor, sourceId, new ItemStack(Items.MAP));
        NexusFriendSavedData friends = level.getServer().overworld().getDataStorage()
                .computeIfAbsent(NexusFriendSavedData.TYPE);
        for (ItemStack copied : java.util.List.of(compass, recovery, book)) {
            viewer.setItemInHand(InteractionHand.MAIN_HAND, copied.copy());
            var resolved = TeleportInterfaceItemResolver.resolve(viewer, InteractionHand.MAIN_HAND).orElse(null);
            if (resolved == null || NexusSpaceUnitAuthority.validateBoundInterfaceSource(viewer, sourceId, false)
                    || NexusSpaceUnitAuthority.establishInterfaceContext(
                    viewer, InteractionHand.MAIN_HAND, NexusSpaceUnitAuthority.SOURCE_TYPE_LODESTONE, sourceId).isPresent()) {
                helper.fail("Copied private binding granted a server context");
                return;
            }
            friends.removeRelationship(viewer.getUUID(), target.getUUID());
            NexusSpaceUnitAuthority.handlePlayerInterfaceActivation(
                    viewer, target, InteractionHand.MAIN_HAND, resolved);
            if (friends.outgoingInviteTargets(viewer.getUUID()).contains(target.getUUID())) {
                helper.fail("Copied private binding granted a friend action");
                return;
            }
        }
        viewer.setItemInHand(InteractionHand.MAIN_HAND, map.copy());
        var mapContext = NexusSpaceUnitAuthority.establishInterfaceContext(
                viewer, InteractionHand.MAIN_HAND, NexusSpaceUnitAuthority.SOURCE_TYPE_PLAYER,
                viewer.getUUID()).orElse(null);
        if (mapContext == null || mapContext.boundUnitId() != null
                || NexusSpaceUnitAuthority.validateBoundInterfaceSource(viewer, sourceId, false)) {
            helper.fail("Transferred map did not discard its former private binding identity");
            return;
        }

        ItemStack forged = new ItemStack(Items.COMPASS);
        UUID missingUnit = UUID.randomUUID();
        NexusInterfaceBinding.writeIdentity(forged, missingUnit);
        viewer.setItemInHand(InteractionHand.MAIN_HAND, forged);
        if (NexusSpaceUnitAuthority.establishInterfaceContext(
                viewer, InteractionHand.MAIN_HAND, NexusSpaceUnitAuthority.SOURCE_TYPE_LODESTONE, missingUnit).isPresent()) {
            helper.fail("Forged binding to a missing unit granted a context");
            return;
        }

        var units = level.getServer().overworld().getDataStorage().computeIfAbsent(NexusSpaceUnitSavedData.TYPE);
        units.put(units.get(sourceId).orElseThrow().withAllowedPlayer(viewer.getUUID(), true, level.getGameTime()));
        viewer.setItemInHand(InteractionHand.MAIN_HAND, compass.copy());
        if (NexusSpaceUnitAuthority.establishInterfaceContext(
                viewer, InteractionHand.MAIN_HAND, NexusSpaceUnitAuthority.SOURCE_TYPE_LODESTONE, sourceId).isEmpty()) {
            helper.fail("Allowed player could not establish the expected pre-revocation context");
            return;
        }
        units.put(units.get(sourceId).orElseThrow().withAllowedPlayer(viewer.getUUID(), false, level.getGameTime()));
        if (NexusSpaceUnitAuthority.currentInterfaceContext(viewer).isPresent()
                || NexusSpaceUnitAuthority.validateBoundInterfaceSource(viewer, sourceId, false)) {
            helper.fail("Revoked permission left a durable interface context authorized");
            return;
        }
        owner.discard();
        viewer.discard();
        target.discard();
        helper.succeed();
    }

    @GameTest(maxTicks = 20)
    public void nexusMapCreationScaleLockAndCloneKeepExactNonGridAnchor(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos anchor = new BlockPos(24, 70, -40);
        level.getChunkAt(anchor); // Test setup only; production validation never loads this chunk.
        var previousBlock = level.getBlockState(anchor);
        var units = level.getServer().overworld().getDataStorage().computeIfAbsent(NexusSpaceUnitSavedData.TYPE);
        var previousUnit = units.getLodestone(level.dimension(), anchor);
        level.setBlockAndUpdate(anchor, Blocks.LODESTONE.defaultBlockState());
        var player = helper.makeMockServerPlayerInLevel();
        UUID unitId = UUID.randomUUID();
        putLodestone(level, unitId, player.getUUID(), anchor, SpaceUnitVisibility.PRIVATE, Set.of());
        try {
            ItemStack emptyMap = new ItemStack(Items.MAP);
            emptyMap.set(DataComponents.CUSTOM_NAME, Component.literal("Preserved Map Name"));
            ItemStack nexusMap = NexusMapLifecycleAuthority.createExactCenteredMap(level, anchor, unitId, emptyMap)
                    .orElseThrow(() -> helper.assertionException("Could not create Nexus map"));
            MapId originalId = nexusMap.get(DataComponents.MAP_ID);
            MapItemSavedData originalData = MapItem.getSavedData(originalId, level);
            if (originalId == null || originalData == null
                    || originalData.centerX != 24 || originalData.centerZ != -40 || originalData.scale != 0
                    || NexusInterfaceBinding.read(nexusMap) != null
                    || !"Preserved Map Name".equals(nexusMap.getHoverName().getString())) {
                helper.fail("Created Nexus map did not preserve exact center/components or retained item identity");
                return;
            }

            ItemStack clone = nexusMap.copy();
            player.setItemInHand(InteractionHand.MAIN_HAND, clone);
            if (!originalId.equals(clone.get(DataComponents.MAP_ID))
                    || TeleportInterfaceItemResolver.resolve(player, InteractionHand.MAIN_HAND)
                    .filter(value -> value.mapId().equals(originalId) && value.boundUnitId() == null).isEmpty()) {
                helper.fail("A same-MapId clone stopped being a valid Nexus map");
                return;
            }

            ItemStack scaled = nexusMap.copy();
            scaled.set(DataComponents.MAP_POST_PROCESSING, MapPostProcessing.SCALE);
            if (NexusMapLifecycleAuthority.postProcess(scaled, level, MapPostProcessing.SCALE)
                    != NexusMapLifecycleAuthority.PostProcessResult.PROCESSED) {
                helper.fail("Nexus SCALE was not processed");
                return;
            }
            MapId scaledId = scaled.get(DataComponents.MAP_ID);
            MapItemSavedData scaledData = MapItem.getSavedData(scaledId, level);
            if (scaledId == null || scaledId.equals(originalId) || scaledData == null
                    || scaledData.centerX != 24 || scaledData.centerZ != -40 || scaledData.scale != 1
                    || level.getServer().overworld().getDataStorage().computeIfAbsent(NexusMapRecordSavedData.TYPE)
                    .resolve(scaledId, scaledData).isEmpty()) {
                helper.fail("Scaled Nexus map lost its exact center or MapId record");
                return;
            }

            ItemStack lockSource = NexusMapLifecycleAuthority.createExactCenteredMap(
                    level, anchor, unitId, emptyMap).orElseThrow();
            MapItem.getSavedData(lockSource, level).colors[0] = 42;
            ItemStack locked = lockSource.copy();
            locked.set(DataComponents.MAP_POST_PROCESSING, MapPostProcessing.LOCK);
            var lockEligibility = NexusMapLifecycleAuthority.postProcessEligibility(
                    locked, level, MapPostProcessing.LOCK);
            var lockResult = NexusMapLifecycleAuthority.postProcess(locked, level, MapPostProcessing.LOCK);
            if (lockResult != NexusMapLifecycleAuthority.PostProcessResult.PROCESSED) {
                helper.fail("Nexus LOCK was not processed: eligibility=" + lockEligibility
                        + ", result=" + lockResult + ", mapId=" + lockSource.get(DataComponents.MAP_ID));
                return;
            }
            MapId lockedId = locked.get(DataComponents.MAP_ID);
            MapItemSavedData lockedData = MapItem.getSavedData(lockedId, level);
            if (lockedId == null || lockedId.equals(originalId) || lockedData == null || !lockedData.locked
                    || lockedData.centerX != 24 || lockedData.centerZ != -40 || lockedData.colors[0] != 42
                    || level.getServer().overworld().getDataStorage().computeIfAbsent(NexusMapRecordSavedData.TYPE)
                    .resolve(lockedId, lockedData).isEmpty()) {
                helper.fail("Locked Nexus map lost pixels, center, or MapId record");
                return;
            }
            helper.succeed();
        } finally {
            player.discard();
            units.disableLodestone(unitId, level.getGameTime());
            previousUnit.ifPresent(units::put);
            level.setBlockAndUpdate(anchor, previousBlock);
        }
    }

    @GameTest(maxTicks = 20)
    public void filledMapDoesNotEnterLodestoneRegistration(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos anchor = helper.absolutePos(new BlockPos(4, 2, 4));
        level.setBlockAndUpdate(anchor, Blocks.LODESTONE.defaultBlockState());
        var player = helper.makeMockServerPlayerInLevel();
        player.getAbilities().instabuild = false;
        player.setPos(Vec3.atCenterOf(anchor.above()));

        MapId mapId = unusedMapId(level);
        MapItemSavedData originalData = MapItemSavedData.createFresh(
                anchor.getX() + 320, anchor.getZ() - 192, (byte) 2, false, false, level.dimension());
        originalData.colors[17] = 42;
        level.setMapData(mapId, originalData);
        ItemStack existingMap = new ItemStack(Items.FILLED_MAP);
        existingMap.set(DataComponents.MAP_ID, mapId);
        existingMap.set(DataComponents.CUSTOM_NAME, Component.literal("Existing Survey"));
        player.setItemInHand(InteractionHand.MAIN_HAND, existingMap);

        ItemStack before = existingMap.copy();
        var units = level.getServer().overworld().getDataStorage().computeIfAbsent(NexusSpaceUnitSavedData.TYPE);
        try {
            if (TeleportInterfaceItemResolver.resolveRegistrationInput(
                    player, InteractionHand.MAIN_HAND).isPresent()
                    || activateLodestone(player, level, InteractionHand.MAIN_HAND, anchor)
                    != net.minecraft.world.InteractionResult.PASS
                    || units.getLodestone(level.dimension(), anchor).isPresent()
                    || !ItemStack.isSameItemSameComponents(before, player.getMainHandItem())
                    || player.getMainHandItem().getCount() != 1
                    || level.getMapData(mapId) != originalData
                    || originalData.colors[17] != 42) {
                helper.fail("Filled map entered lodestone registration or was mutated");
                return;
            }
            helper.succeed();
        } finally {
            player.discard();
        }
    }

    @GameTest(maxTicks = 20)
    public void filledMapStackIsNotConsumedByLodestoneUse(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos anchor = helper.absolutePos(new BlockPos(4, 2, 4));
        level.setBlockAndUpdate(anchor, Blocks.LODESTONE.defaultBlockState());
        var player = helper.makeMockServerPlayerInLevel();
        player.getAbilities().instabuild = false;
        player.setPos(Vec3.atCenterOf(anchor.above()));

        MapId mapId = unusedMapId(level);
        MapItemSavedData mapData = MapItemSavedData.createFresh(
                anchor.getX() + 256, anchor.getZ() - 128, (byte) 1, false, false, level.dimension());
        level.setMapData(mapId, mapData);
        ItemStack stacked = new ItemStack(Items.FILLED_MAP, 3);
        stacked.set(DataComponents.MAP_ID, mapId);
        player.setItemInHand(InteractionHand.MAIN_HAND, stacked);

        ItemStack before = stacked.copy();
        var units = level.getServer().overworld().getDataStorage().computeIfAbsent(NexusSpaceUnitSavedData.TYPE);
        try {
            if (activateLodestone(player, level, InteractionHand.MAIN_HAND, anchor)
                    != net.minecraft.world.InteractionResult.PASS
                    || units.getLodestone(level.dimension(), anchor).isPresent()
                    || !ItemStack.isSameItemSameComponents(before, player.getMainHandItem())
                    || player.getMainHandItem().getCount() != 3
                    || level.getMapData(mapId) != mapData) {
                helper.fail("Lodestone use consumed or registered a filled-map stack");
                return;
            }
            helper.succeed();
        } finally {
            player.discard();
        }
    }

    @GameTest(maxTicks = 20)
    public void nexusScaleRefusesMissingOrUnloadedAnchorWithoutChangingMapId(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos anchor = helper.absolutePos(new BlockPos(3, 2, 3));
        level.setBlockAndUpdate(anchor, Blocks.LODESTONE.defaultBlockState());
        var player = helper.makeMockServerPlayerInLevel();
        UUID unitId = UUID.randomUUID();
        putLodestone(level, unitId, player.getUUID(), anchor, SpaceUnitVisibility.PRIVATE, Set.of());
        ItemStack nexusMap = NexusMapLifecycleAuthority.createExactCenteredMap(
                level, anchor, unitId, new ItemStack(Items.MAP)).orElseThrow();
        MapId originalId = nexusMap.get(DataComponents.MAP_ID);
        level.setBlockAndUpdate(anchor, Blocks.AIR.defaultBlockState());
        ItemStack missingResult = nexusMap.copy();
        missingResult.set(DataComponents.MAP_POST_PROCESSING, MapPostProcessing.SCALE);
        if (NexusMapLifecycleAuthority.expansionAnchorEligibility(missingResult, level)
                != NexusMapLifecycleAuthority.ScaleEligibility.ALLOWED
                || NexusMapLifecycleAuthority.postProcess(missingResult, level, MapPostProcessing.SCALE)
                != NexusMapLifecycleAuthority.PostProcessResult.PROCESSED
                || originalId.equals(missingResult.get(DataComponents.MAP_ID))) {
            helper.fail("Origin-independent SCALE did not derive a new MapId");
            return;
        }

        BlockPos remote = new BlockPos(20_000_024, 70, -20_000_040);
        if (level.isLoaded(remote)) {
            helper.fail("Unloaded-anchor fixture was unexpectedly loaded");
            return;
        }
        UUID remoteUnitId = UUID.randomUUID();
        putLodestone(level, remoteUnitId, player.getUUID(), remote, SpaceUnitVisibility.PRIVATE, Set.of());
        MapItemSavedData remoteData = MapItemSavedData.createFresh(
                remote.getX(), remote.getZ(), (byte) 0, false, false, level.dimension());
        MapId remoteMapId = unusedMapId(level);
        level.setMapData(remoteMapId, remoteData);
        ItemStack remoteMap = new ItemStack(Items.FILLED_MAP);
        remoteMap.set(DataComponents.MAP_ID, remoteMapId);
        level.getServer().overworld().getDataStorage().computeIfAbsent(NexusMapRecordSavedData.TYPE)
                .bootstrap(remoteMapId, remoteData);
        if (NexusMapLifecycleAuthority.expansionAnchorEligibility(remoteMap, level)
                != NexusMapLifecycleAuthority.ScaleEligibility.ALLOWED || level.isLoaded(remote)) {
            helper.fail("MapId expansion force-loaded or rejected an unrelated remote origin");
            return;
        }

        var units = level.getServer().overworld().getDataStorage().computeIfAbsent(NexusSpaceUnitSavedData.TYPE);
        units.put(units.get(remoteUnitId).orElseThrow().withStatus(SpaceUnitStatus.DISABLED, level.getGameTime()));
        if (NexusMapLifecycleAuthority.expansionAnchorEligibility(remoteMap, level)
                != NexusMapLifecycleAuthority.ScaleEligibility.ALLOWED) {
            helper.fail("Disabled former origin invalidated MapId expansion");
            return;
        }

        UUID missingUnitId = UUID.randomUUID();
        MapId missingUnitMapId = unusedMapId(level);
        MapItemSavedData missingUnitData = MapItemSavedData.createFresh(24, -40, (byte) 0, false, false, level.dimension());
        level.setMapData(missingUnitMapId, missingUnitData);
        ItemStack missingUnitMap = new ItemStack(Items.FILLED_MAP);
        missingUnitMap.set(DataComponents.MAP_ID, missingUnitMapId);
        level.getServer().overworld().getDataStorage().computeIfAbsent(NexusMapRecordSavedData.TYPE)
                .bootstrap(missingUnitMapId, missingUnitData);
        if (NexusMapLifecycleAuthority.expansionAnchorEligibility(missingUnitMap, level)
                != NexusMapLifecycleAuthority.ScaleEligibility.ALLOWED) {
            helper.fail("Missing former origin invalidated MapId expansion");
            return;
        }

        ItemStack strippedBinding = nexusMap.copy();
        strippedBinding.remove(DataComponents.CUSTOM_DATA);
        if (NexusMapLifecycleAuthority.expansionAnchorEligibility(strippedBinding, level)
                != NexusMapLifecycleAuthority.ScaleEligibility.ALLOWED) {
            helper.fail("Item metadata changed MapId-owned expansion eligibility");
            return;
        }
        player.discard();
        helper.succeed();
    }

    @GameTest(maxTicks = 20)
    public void ordinaryOrItemForgedFilledMapUsesOnlyItsServerMapId(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var player = helper.makeMockServerPlayerInLevel();
        MapId mapId = unusedMapId(level);
        MapItemSavedData data = MapItemSavedData.createFresh(24, -40, (byte) 0, false, false, level.dimension());
        level.setMapData(mapId, data);
        ItemStack forged = new ItemStack(Items.FILLED_MAP);
        forged.set(DataComponents.MAP_ID, mapId);
        NexusInterfaceBinding.writeIdentity(forged, UUID.randomUUID());
        player.setItemInHand(InteractionHand.MAIN_HAND, forged);
        var resolved = TeleportInterfaceItemResolver.resolve(player, InteractionHand.MAIN_HAND).orElse(null);
        var context = NexusSpaceUnitAuthority.establishInterfaceContext(
                player, InteractionHand.MAIN_HAND, NexusSpaceUnitAuthority.SOURCE_TYPE_PLAYER,
                player.getUUID()).orElse(null);
        if (resolved == null || resolved.type() != TeleportInterfaceType.FILLED_MAP
                || !mapId.equals(resolved.mapId()) || resolved.boundUnitId() != null
                || context == null || context.boundUnitId() != null
                || TeleportInterfaceItemResolver.resolveRegistrationInput(player, InteractionHand.MAIN_HAND).isPresent()) {
            helper.fail("Ordinary map did not bootstrap solely from its server MapId");
            return;
        }
        player.discard();
        helper.succeed();
    }

    @GameTest(maxTicks = 20)
    public void unsafeExistingFilledMapsCannotEnterRegistration(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var player = helper.makeMockServerPlayerInLevel();
        BlockPos originalAnchor = helper.absolutePos(new BlockPos(2, 2, 2));
        BlockPos targetAnchor = helper.absolutePos(new BlockPos(6, 2, 6));
        level.setBlockAndUpdate(originalAnchor, Blocks.LODESTONE.defaultBlockState());
        level.setBlockAndUpdate(targetAnchor, Blocks.LODESTONE.defaultBlockState());
        player.setPos(Vec3.atCenterOf(targetAnchor.above()));

        UUID originalUnitId = UUID.randomUUID();
        putLodestone(level, originalUnitId, player.getUUID(), originalAnchor, SpaceUnitVisibility.PRIVATE, Set.of());
        ItemStack conflicting = NexusMapLifecycleAuthority.createBoundMap(
                level, originalAnchor, originalUnitId, new ItemStack(Items.MAP)).orElseThrow();
        conflicting.remove(DataComponents.CUSTOM_DATA);

        MapId crossDimensionId = unusedMapId(level);
        level.setMapData(crossDimensionId, MapItemSavedData.createFresh(
                targetAnchor.getX(), targetAnchor.getZ(), (byte) 0, false, false, Level.NETHER));
        ItemStack crossDimension = new ItemStack(Items.FILLED_MAP);
        crossDimension.set(DataComponents.MAP_ID, crossDimensionId);

        ItemStack missing = new ItemStack(Items.FILLED_MAP);
        missing.set(DataComponents.MAP_ID, unusedMapId(level));

        MapId malformedId = unusedMapId(level);
        level.setMapData(malformedId, MapItemSavedData.createFresh(
                targetAnchor.getX(), targetAnchor.getZ(), (byte) 0, false, false, level.dimension()));
        ItemStack malformed = new ItemStack(Items.FILLED_MAP);
        malformed.set(DataComponents.MAP_ID, malformedId);
        var malformedTag = net.minecraft.world.item.component.CustomData.EMPTY.copyTag();
        malformedTag.putInt(NexusInterfaceBinding.DATA_VERSION_KEY, Integer.MAX_VALUE);
        malformed.set(DataComponents.CUSTOM_DATA,
                net.minecraft.world.item.component.CustomData.of(malformedTag));

        var units = level.getServer().overworld().getDataStorage().computeIfAbsent(NexusSpaceUnitSavedData.TYPE);
        try {
            for (ItemStack rejected : List.of(conflicting, crossDimension, missing)) {
                player.setItemInHand(InteractionHand.MAIN_HAND, rejected);
                if (TeleportInterfaceItemResolver.resolveRegistrationInput(
                        player, InteractionHand.MAIN_HAND).isPresent()
                        || activateLodestone(player, level, InteractionHand.MAIN_HAND, targetAnchor)
                        != net.minecraft.world.InteractionResult.PASS
                        || units.getLodestone(level.dimension(), targetAnchor).isPresent()
                        || NexusInterfaceBinding.read(rejected) != null) {
                    helper.fail("Unsafe existing map entered or mutated Nexus registration");
                    return;
                }
            }
            player.setItemInHand(InteractionHand.MAIN_HAND, malformed);
            if (TeleportInterfaceItemResolver.resolveRegistrationInput(player, InteractionHand.MAIN_HAND).isPresent()
                    || activateLodestone(player, level, InteractionHand.MAIN_HAND, targetAnchor)
                    != net.minecraft.world.InteractionResult.PASS
                    || !NexusInterfaceBinding.hasIdentityMetadata(malformed)) {
                helper.fail("Malformed existing-map identity was accepted or rewritten");
                return;
            }
            helper.succeed();
        } finally {
            player.discard();
        }
    }

    @GameTest(maxTicks = 20)
    public void transferredMapKeepsTerrainAndPublicNodesWithoutPersonalDiscovery(GameTestHelper helper) {
        var level=helper.getLevel();
        var owner=helper.makeMockServerPlayerInLevel();
        var recipient=helper.makeMockServerPlayerInLevel();
        recipient.setUUID(UUID.randomUUID());
        BlockPos anchor=helper.absolutePos(new BlockPos(3,2,4));
        buildFunctionalArray(level,anchor);
        UUID sourceId=UUID.randomUUID(), publicId=UUID.randomUUID(), privateId=UUID.randomUUID();
        putLodestone(level,sourceId,owner.getUUID(),anchor,SpaceUnitVisibility.PUBLIC,Set.of());
        putLodestone(level,publicId,owner.getUUID(),anchor.offset(20,0,0),SpaceUnitVisibility.PUBLIC,Set.of());
        putLodestone(level,privateId,owner.getUUID(),anchor.offset(22,0,0),SpaceUnitVisibility.PRIVATE,Set.of());
        var map=NexusMapLifecycleAuthority.createExactCenteredMap(
                level,anchor,sourceId,new ItemStack(Items.MAP)).orElseThrow();
        MapId id=map.get(DataComponents.MAP_ID);
        var terrain=level.getMapData(id);
        java.util.Arrays.fill(terrain.colors,(byte)22);
        NexusMapDetailSavedData.get(level).record(level,id.id(),anchor.getX()+20,anchor.getZ(),(byte)30);
        owner.setItemInHand(InteractionHand.MAIN_HAND,map.copy());
        recipient.setItemInHand(InteractionHand.MAIN_HAND,map);
        var discovery=NexusSpaceDiscoverySavedData.loadCanonical(level.getServer().overworld().getDataStorage());
        if(discovery.hasDiscovered(recipient.getUUID(),publicId)) helper.fail("Recipient must start without personal discovery");
        var context=NexusSpaceUnitAuthority.establishInterfaceContext(recipient,InteractionHand.MAIN_HAND,
                NexusSpaceUnitAuthority.SOURCE_TYPE_PLAYER,recipient.getUUID()).orElseThrow();
        var source=NexusPortableSource.playerRecord(recipient,context);
        final SpaceUnitMapPayload[] captured={null};
        new NexusMapPayloadAuthority((player,payload)->captured[0]=payload,
                (player,node)->NexusMapQuote.unavailable(TeleportInterfaceType.FILLED_MAP,"test"))
                .sendCalculated(recipient,context,source,new NexusMapQuoteAuthority());
        if(captured[0]==null || captured[0].entries().stream().noneMatch(e->e.id().equals(publicId))
                || captured[0].entries().stream().anyMatch(e->e.id().equals(privateId))
                || NexusMapDetailSavedData.get(level).pages(id.id()).isEmpty()
                || level.getMapData(owner.getMainHandItem().get(DataComponents.MAP_ID))!=terrain)
            helper.fail("Map handoff lost map-owned data or leaked private endpoint");
        owner.discard();recipient.discard();helper.succeed();
    }

    @GameTest(maxTicks = 20)
    public void nexusMapPayloadFiltersNamedMarkersWithoutSharedMapDataLeakage(GameTestHelper helper) {
        UUID viewer = UUID.fromString("00000000-0000-0000-0000-000000000501");
        UUID otherOwner = UUID.fromString("00000000-0000-0000-0000-000000000502");
        BlockPos center = new BlockPos(0, 70, 0);
        NexusSpaceUnitRecord source = unit(
                UUID.fromString("00000000-0000-0000-0000-000000000510"), viewer,
                "Home Nexus", Level.OVERWORLD, center, SpaceUnitVisibility.PRIVATE, SpaceUnitStatus.ACTIVE);
        NexusSpaceUnitRecord inBounds = unit(
                UUID.fromString("00000000-0000-0000-0000-000000000511"), otherOwner,
                "East Archive", Level.OVERWORLD, center.offset(63, 0, 0),
                SpaceUnitVisibility.PUBLIC, SpaceUnitStatus.ACTIVE);
        NexusSpaceUnitRecord atExcludedEdge = unit(
                UUID.fromString("00000000-0000-0000-0000-000000000512"), otherOwner,
                "Known Edge", Level.OVERWORLD, center.offset(64, 0, 0),
                SpaceUnitVisibility.PUBLIC, SpaceUnitStatus.ACTIVE);
        NexusSpaceUnitRecord otherDimension = unit(
                UUID.fromString("00000000-0000-0000-0000-000000000513"), otherOwner,
                "Known Nether", Level.NETHER, center, SpaceUnitVisibility.PUBLIC, SpaceUnitStatus.ACTIVE);
        NexusSpaceUnitRecord unauthorized = unit(
                UUID.fromString("00000000-0000-0000-0000-000000000514"), otherOwner,
                "Private Secret", Level.OVERWORLD, center.offset(8, 0, 0),
                SpaceUnitVisibility.PRIVATE, SpaceUnitStatus.ACTIVE);
        NexusSpaceUnitRecord disabled = unit(
                UUID.fromString("00000000-0000-0000-0000-000000000515"), otherOwner,
                "Disabled Nexus", Level.OVERWORLD, center.offset(4, 0, 0),
                SpaceUnitVisibility.PUBLIC, SpaceUnitStatus.DISABLED);
        NexusSpaceUnitRecord unknown = unit(UUID.randomUUID(), otherOwner, "Unknown outside",
                Level.OVERWORLD, center.offset(1000, 0, 0), SpaceUnitVisibility.PUBLIC, SpaceUnitStatus.ACTIVE);
        List<NexusSpaceUnitRecord> candidates = List.of(
                source, inBounds, atExcludedEdge, otherDimension, unauthorized, disabled, unknown);

        MapItemSavedData mapData = MapItemSavedData.createFresh(
                center.getX(), center.getZ(), (byte) 0, false, false, Level.OVERWORLD);
        java.util.Arrays.fill(mapData.colors, (byte) 4);
        mapData.addClientSideDecorations(List.of(new MapDecoration(
                MapDecorationTypes.BLUE_MARKER, (byte) 2, (byte) -2, (byte) 0,
                Optional.of(Component.literal("Vanilla Marker")))));
        List<MapDecoration> decorationsBefore = StreamSupport.stream(
                mapData.getDecorations().spliterator(), false).toList();
        NexusSpaceDiscoverySavedData discovery = new NexusSpaceDiscoverySavedData();
        candidates.stream().filter(unit -> !unit.id().equals(unknown.id()))
                .forEach(unit -> discovery.markDiscovered(viewer, unit.id()));
        NexusFriendSavedData friends = new NexusFriendSavedData();
        MapId mapId = new MapId(501);

        SpaceUnitMapPayload payload = NexusMapPayloadFactory.build(
                viewer, source, TeleportInterfaceType.FILLED_MAP, mapId, mapData,
                candidates, discovery, friends,
                ignored -> NexusMapQuote.unavailable(TeleportInterfaceType.FILLED_MAP, "pending_authority"));
        List<MapDecoration> decorationsAfter = StreamSupport.stream(
                mapData.getDecorations().spliterator(), false).toList();
        if (payload.mapId() != mapId.id()
                || !payload.entries().stream().map(SpaceUnitMapPayload.Entry::id)
                .toList().equals(List.of(source.id(), inBounds.id(), atExcludedEdge.id(), otherDimension.id()))
                || !payload.entries().stream().map(SpaceUnitMapPayload.Entry::name)
                .toList().equals(List.of("Home Nexus", "East Archive", "Known Edge", "Known Nether"))
                || payload.entries().stream().anyMatch(entry -> entry.id().equals(unknown.id())
                        || entry.id().equals(unauthorized.id()) || entry.id().equals(disabled.id()))
                || !decorationsAfter.equals(decorationsBefore)) {
            helper.fail("Map omitted discovered destinations, leaked unauthorized markers, or changed vanilla decorations");
            return;
        }

        SpaceUnitMapPayload management = NexusMapPayloadFactory.build(
                viewer, source, TeleportInterfaceType.BOOK, null, mapData,
                candidates, discovery, friends,
                ignored -> NexusMapQuote.unavailable(TeleportInterfaceType.BOOK, "pending_authority"));
        if (management.mapId() != SpaceUnitMapPayload.NO_MAP_ID
                || !management.entries().stream().map(SpaceUnitMapPayload.Entry::id)
                .toList().equals(List.of(source.id()))) {
            helper.fail("A management-only interface exposed Nexus map visualization entries");
            return;
        }
        helper.succeed();
    }

    private static net.minecraft.world.InteractionResult activateLodestone(
            net.minecraft.server.level.ServerPlayer player,
            ServerLevel level,
            InteractionHand hand,
            BlockPos pos) {
        return UseBlockCallback.EVENT.invoker().interact(
                player,
                level,
                hand,
                new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
    }

    private static void confirmRegistration(
            net.minecraft.server.level.ServerPlayer player,
            ServerLevel level,
            BlockPos pos) {
        NexusSpaceUnitAuthority.confirmLodestoneRegistration(
                player,
                level.dimension().identifier().toString(),
                pos.getX(),
                pos.getY(),
                pos.getZ());
    }

    private static NexusSpaceUnitRecord unit(
            UUID id,
            UUID owner,
            String name,
            net.minecraft.resources.ResourceKey<Level> dimension,
            BlockPos pos,
            SpaceUnitVisibility visibility,
            SpaceUnitStatus status) {
        return new NexusSpaceUnitRecord(
                id, SpaceUnitType.LODESTONE, dimension, pos, owner, name, visibility, status,
                Set.of(), Set.of(), SpaceStructureSnapshot.EMPTY, 1L, 1L);
    }

    static void putLodestone(
            ServerLevel level,
            UUID unitId,
            UUID owner,
            BlockPos pos,
            SpaceUnitVisibility visibility,
            Set<UUID> allowedPlayers) {
        level.getServer().overworld().getDataStorage().computeIfAbsent(NexusSpaceUnitSavedData.TYPE).put(
                new NexusSpaceUnitRecord(unitId, SpaceUnitType.LODESTONE, level.dimension(), pos.immutable(), owner,
                        "Lifecycle Anchor", visibility, SpaceUnitStatus.ACTIVE, Set.of(), allowedPlayers,
                        SpaceStructureSnapshot.EMPTY, level.getGameTime(), level.getGameTime()));
    }

    @GameTest(maxTicks = 260, environment = "totem-nexus-gametest:recovery_teleport")
    public void recoveryCompassTeleportsToOrdinaryLodestoneWithoutGrace(GameTestHelper helper) {
        verifyBoundInterfaceTeleport(helper, new ItemStack(Items.RECOVERY_COMPASS));
    }

    @GameTest(maxTicks = 260, environment = "totem-nexus-gametest:recovery_death_teleport")
    public void completedOwnDeathRescueGrantsGraceOnlyAfterSafeLanding(GameTestHelper helper) {
        verifyBoundInterfaceTeleport(helper, new ItemStack(Items.RECOVERY_COMPASS), true);
    }

    @GameTest(maxTicks = 100_000, environment = "totem-nexus-gametest:unloaded_teleport")
    public void persistedUnloadedLodestoneLoadsBeforeTeleportValidation(GameTestHelper helper) {
        ServerLevel level=helper.getLevel();
        BlockPos source=helper.absolutePos(new BlockPos(3,2,4));
        BlockPos destination=new BlockPos(source.getX()+8192,source.getY(),source.getZ()+8192);
        buildFunctionalArray(level,source);
        var player=helper.makeMockServerPlayerInLevel();
        player.setNoGravity(true);player.getAbilities().instabuild=false;
        player.setPos(source.getX()+.5,source.getY()+1,source.getZ()+.5);
        UUID sourceId=UUID.randomUUID(), targetId=UUID.randomUUID();
        putLodestone(level,sourceId,player.getUUID(),source,SpaceUnitVisibility.PRIVATE,Set.of());
        var discovery=level.getServer().overworld().getDataStorage().computeIfAbsent(NexusSpaceDiscoverySavedData.TYPE);
        discovery.markDiscovered(player.getUUID(),sourceId);discovery.markDiscovered(player.getUUID(),targetId);
        var bound=bindSingle(helper,player,level,source,sourceId,new ItemStack(Items.COMPASS));
        player.setItemInHand(InteractionHand.MAIN_HAND,bound);
        player.getAbilities().instabuild=true;
        // Fixture generation is synchronous; the behavior under test starts only after actual unload.
        for(int cx=(destination.getX()>>4)-1;cx<=(destination.getX()>>4)+1;cx++)
            for(int cz=(destination.getZ()>>4)-1;cz<=(destination.getZ()>>4)+1;cz++) level.getChunk(cx,cz);
        buildFunctionalArray(level,destination);
        putLodestone(level,targetId,player.getUUID(),destination,SpaceUnitVisibility.PRIVATE,Set.of());
        NexusSpaceUnitSavedData.loadCanonical(level.getServer().overworld().getDataStorage()).rescanLodestone(level,targetId);
        helper.startSequence().thenWaitUntil(()->{
            if(level.getChunkSource().getChunkNow(destination.getX()>>4,destination.getZ()>>4)!=null)
                throw helper.assertionException("Waiting for actual destination unload");
        }).thenExecute(()->{
            NexusSpaceUnitAuthority.establishInterfaceContext(player,InteractionHand.MAIN_HAND,
                    NexusSpaceUnitAuthority.SOURCE_TYPE_PLAYER,player.getUUID()).orElseThrow(()->helper.assertionException("Held fixture could not establish source context"));
            NexusSpaceUnitAuthority.startTeleport(player,NexusSpaceUnitAuthority.SOURCE_TYPE_PLAYER,player.getUUID(),targetId);
            if(!NexusSpaceUnitAuthority.hasActiveTeleportSession(player.getUUID())) helper.fail("Unloaded destination rejected before loading");
        }).thenWaitUntil(()->{
            if(NexusSpaceUnitAuthority.hasActiveTeleportSession(player.getUUID())) {
                // GameTest sprint ticks otherwise exhaust a real async-I/O timeout in milliseconds.
                java.util.concurrent.locks.LockSupport.parkNanos(50_000_000L);
                throw helper.assertionException("Waiting for loaded destination teleport");
            }
        }).thenExecute(()->{
            if(player.blockPosition().distManhattan(destination)>64) helper.fail("Did not arrive at the persisted unloaded destination");
            if(NexusSpaceUnitAuthority.hasEndpointLoad(player.getUUID())) helper.fail("Successful teleport leaked endpoint ticket");
        }).thenExecute(player::discard).thenSucceed();
    }

    @GameTest(maxTicks = 400, environment = "totem-nexus-gametest:map_teleport", structure = "totem-nexus-gametest:map_landing_region")
    public void survivalIndependentMapPaysExactlyOnce(GameTestHelper helper) {
        verifyBoundInterfaceTeleport(helper, new ItemStack(Items.MAP), false, true, false, null, true);
    }

    @GameTest(maxTicks = 400, environment = "totem-nexus-gametest:map_teleport", structure = "totem-nexus-gametest:map_landing_region")
    public void survivalIndependentMapCancellationPreservesPayment(GameTestHelper helper) {
        verifyBoundInterfaceTeleport(helper, new ItemStack(Items.MAP), false, true, false, "erased_coverage", true);
    }

    @GameTest(maxTicks = 400, environment = "totem-nexus-gametest:map_teleport", structure = "totem-nexus-gametest:map_landing_region")
    public void survivalIndependentMapResourceLossDoesNotPartiallyPay(GameTestHelper helper) {
        verifyBoundInterfaceTeleport(helper, new ItemStack(Items.MAP), false, true, false, "resources", true);
    }

    @GameTest(maxTicks = 2000, environment = "totem-nexus-gametest:map_teleport", structure = "totem-nexus-gametest:map_landing_region")
    public void survivalMapCoverageToDiscoveryPaysOnce(GameTestHelper helper) {
        verifyBoundInterfaceTeleport(helper, new ItemStack(Items.MAP), false, true, false, "coverage_to_discovery", true);
    }

    @GameTest(maxTicks = 2000, environment = "totem-nexus-gametest:map_teleport", structure = "totem-nexus-gametest:map_landing_region")
    public void survivalMapDiscoveryToCoveragePaysOnce(GameTestHelper helper) {
        verifyBoundInterfaceTeleport(helper, new ItemStack(Items.MAP), false, true, false, "discovery_to_coverage", true);
    }

    @GameTest(maxTicks = 2000, environment = "totem-nexus-gametest:map_teleport", structure = "totem-nexus-gametest:map_landing_region")
    public void survivalCompassCrossDimensionPaysQuotedAmethyst(GameTestHelper helper) {
        verifyBoundInterfaceTeleport(helper, new ItemStack(Items.COMPASS), false, false, false, "cross_dimension", true);
    }

    @GameTest(maxTicks = 2000, environment = "totem-nexus-gametest:map_teleport", structure = "totem-nexus-gametest:map_landing_region")
    public void survivalCompassCrossDimensionMissingAmethystDoesNotPay(GameTestHelper helper) {
        verifyBoundInterfaceTeleport(helper, new ItemStack(Items.COMPASS), false, false, false, "cross_resources", true);
    }

    private static void verifyBoundInterfaceTeleport(GameTestHelper helper, ItemStack input) {
        verifyBoundInterfaceTeleport(helper, input, false);
    }

    private static void verifyBoundInterfaceTeleport(GameTestHelper helper, ItemStack input, boolean deathTarget) {
        verifyBoundInterfaceTeleport(helper, input, deathTarget, false, false);
    }

    private static void verifyBoundInterfaceTeleport(GameTestHelper helper, ItemStack input, boolean deathTarget,
                                                     boolean destroyBeforeOpen, boolean destroyDuringTeleport) {
        verifyBoundInterfaceTeleport(helper, input, deathTarget, destroyBeforeOpen, destroyDuringTeleport, null);
    }

    private static void verifyBoundInterfaceTeleport(GameTestHelper helper, ItemStack input, boolean deathTarget,
                                                     boolean destroyBeforeOpen, boolean destroyDuringTeleport,
                                                     String cancellation) {
        verifyBoundInterfaceTeleport(helper, input, deathTarget, destroyBeforeOpen, destroyDuringTeleport, cancellation, false);
    }

    private static void verifyBoundInterfaceTeleport(GameTestHelper helper, ItemStack input, boolean deathTarget,
                                                     boolean destroyBeforeOpen, boolean destroyDuringTeleport,
                                                     String cancellation, boolean survival) {
        ServerLevel level = helper.getLevel();
        boolean crossDimension = "cross_dimension".equals(cancellation) || "cross_resources".equals(cancellation);
        ServerLevel destinationLevel = crossDimension
                ? level.getServer().getLevel(net.minecraft.world.level.Level.END) : level;
        if (destinationLevel == null) throw helper.assertionException("Missing cross-dimension fixture level");
        boolean wideMapRegion = input.is(Items.MAP);
        BlockPos source = helper.absolutePos(wideMapRegion ? new BlockPos(54, 2, 64) : new BlockPos(3, 2, 4));
        BlockPos target = helper.absolutePos(wideMapRegion ? new BlockPos(64, 2, 64) : new BlockPos(13, 2, 4));
        if (crossDimension) {
            // Load the isolated destination fixture before testing the live countdown.
            for (int x = (target.getX()-48)>>4; x <= (target.getX()+48)>>4; x++)
                for (int z = (target.getZ()-48)>>4; z <= (target.getZ()+48)>>4; z++)
                    destinationLevel.getChunk(x,z);
        }
        if (wideMapRegion) {
            // Own every permitted landing column; random deviation must never borrow
            // another GameTest's floor, which may disappear when that test finishes.
            for (int x = -NexusSafeLanding.MAX_HORIZONTAL_RADIUS; x <= NexusSafeLanding.MAX_HORIZONTAL_RADIUS; x++) {
                for (int z = -NexusSafeLanding.MAX_HORIZONTAL_RADIUS; z <= NexusSafeLanding.MAX_HORIZONTAL_RADIUS; z++) {
                    BlockPos floor = target.offset(x, 0, z);
                    destinationLevel.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
                    destinationLevel.setBlockAndUpdate(floor.above(), Blocks.AIR.defaultBlockState());
                    destinationLevel.setBlockAndUpdate(floor.above(2), Blocks.AIR.defaultBlockState());
                }
            }
        }
        buildFunctionalArray(level, source);
        buildFunctionalArray(destinationLevel, target);
        var player = helper.makeMockServerPlayerInLevel();
        NexusTeleportTestMessages.watch(player.getUUID());
        player.getAbilities().instabuild = false;
        player.setNoGravity(true);
        player.setPos(source.getX() + 0.5D, source.getY() + 1.0D, source.getZ() + 0.5D);
        UUID sourceId = UUID.randomUUID();
        UUID targetId = UUID.randomUUID();
        putLodestone(level, sourceId, player.getUUID(), source, SpaceUnitVisibility.PRIVATE, Set.of());
        UUID targetOwner = "private_target".equals(cancellation) ? UUID.randomUUID() : player.getUUID();
        putLodestone(destinationLevel, targetId, targetOwner, target,
                "private_target".equals(cancellation) ? SpaceUnitVisibility.PUBLIC : SpaceUnitVisibility.PRIVATE, Set.of());
        final net.minecraft.world.entity.item.ItemEntity[] deathBackpack = {null};
        if (deathTarget) {
            level.getServer().overworld().getDataStorage().computeIfAbsent(NexusSpaceUnitSavedData.TYPE).put(
                    new NexusSpaceUnitRecord(targetId, SpaceUnitType.DEATH, level.dimension(), target.above(), player.getUUID(),
                            "Rescue", SpaceUnitVisibility.PRIVATE, SpaceUnitStatus.ACTIVE, Set.of(), Set.of(),
                            SpaceStructureSnapshot.EMPTY, level.getGameTime(), level.getGameTime()));
            var backpack = new ItemStack(Items.CHEST);
            DeathNodeBackpackBinding.write(backpack, targetId);
            var entity = new net.minecraft.world.entity.item.ItemEntity(level, target.getX() + .5,
                    target.getY() + 1, target.getZ() + .5, backpack);
            entity.setNoGravity(true); entity.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO); entity.setNeverPickUp();
            level.addFreshEntity(entity);
            new NexusDeathNodeAuthority().bind(level, targetId, entity.getUUID());
            deathBackpack[0] = entity;
        }

        var discovery = level.getServer().overworld().getDataStorage()
                .computeIfAbsent(NexusSpaceDiscoverySavedData.TYPE);
        discovery.markDiscovered(player.getUUID(), sourceId);
        discovery.markDiscovered(player.getUUID(), targetId);

        UUID mapAnchorId = input.is(Items.MAP) ? UUID.randomUUID() : sourceId;
        BlockPos mapAnchor = input.is(Items.MAP) ? source.offset(0, 0, 3) : source;
        if (input.is(Items.MAP)) {
            level.setBlockAndUpdate(mapAnchor, Blocks.LODESTONE.defaultBlockState());
            putLodestone(level, mapAnchorId, player.getUUID(), mapAnchor, SpaceUnitVisibility.PRIVATE, Set.of());
            discovery.removeDiscovered(player.getUUID(), sourceId);
            discovery.removeDiscovered(player.getUUID(), targetId);
            // These cases change only destination proof; keep the source array authorized.
            if ("coverage_to_discovery".equals(cancellation) || "discovery_to_coverage".equals(cancellation))
                discovery.markDiscovered(player.getUUID(), sourceId);
        }
        if (crossDimension) {
            discovery.markDiscovered(player.getUUID(), sourceId);
            discovery.markDiscovered(player.getUUID(), targetId);
        }
        if (!level.isLoaded(mapAnchor) || !level.getBlockState(mapAnchor).is(Blocks.LODESTONE))
            throw helper.assertionException("Binding fixture anchor must be a loaded lodestone: " + mapAnchor);
        ItemStack bound = bindSingle(helper, player, level, mapAnchor, mapAnchorId, input);
        if (bound.is(Items.FILLED_MAP)) java.util.Arrays.fill(MapItem.getSavedData(bound, level).colors, (byte) 4);
        ItemStack alternateMap = "held_map".equals(cancellation)
                ? bindSingle(helper, player, level, mapAnchor, mapAnchorId, new ItemStack(Items.MAP)) : ItemStack.EMPTY;
        player.setItemInHand(InteractionHand.MAIN_HAND, bound.copy());
        player.getAbilities().instabuild = !survival;
        if (survival) {
            player.getFoodData().setFoodLevel(1);
            player.getFoodData().setSaturation(0F);
            player.getInventory().setItem(10, new ItemStack(Items.BREAD, 32));
            player.getInventory().setItem(11, new ItemStack(Items.AMETHYST_SHARD, 7));
        }
        if (destroyBeforeOpen) {
            level.setBlockAndUpdate(mapAnchor, Blocks.AIR.defaultBlockState());
            var storage = level.getServer().overworld().getDataStorage();
            NexusSpaceUnitSavedData.loadCanonical(storage).disableLodestone(mapAnchorId, level.getGameTime());
            // Round-trip the existing SavedData format: old registered maps need no rebind or migration.
            var ledger = NexusMapBindingSavedData.loadCanonical(storage);
            var saved = NexusMapBindingSavedData.CODEC.encodeStart(com.mojang.serialization.JsonOps.INSTANCE, ledger).getOrThrow();
            storage.set(NexusMapBindingSavedData.TYPE,
                    NexusMapBindingSavedData.CODEC.parse(com.mojang.serialization.JsonOps.INSTANCE, saved).getOrThrow());
            if (TeleportInterfaceItemResolver.resolve(player, InteractionHand.MAIN_HAND).isEmpty())
                throw helper.assertionException("Registered map became invalid after its origin was destroyed");
            var authority = new NexusTeleportInterfaceAuthority(new TeleportInterfaceSessionStore());
            if (authority.establishPlayerAnchor(player, InteractionHand.MAIN_HAND).isEmpty()
                    || authority.require(player, "player", player.getUUID()).isEmpty())
                throw helper.assertionException("Map interface authority still required live original lodestone");
            NexusSpaceUnitAuthority.clearInterfaceContext(player.getUUID());
            net.fabricmc.fabric.api.event.player.UseItemCallback.EVENT.invoker()
                    .interact(player, level, InteractionHand.MAIN_HAND);
            if (NexusSpaceUnitAuthority.currentMapPayload(player).isEmpty()
                    || NexusSpaceUnitAuthority.currentInterfaceContext(player).isEmpty())
                throw helper.assertionException("Real use-item event did not reopen the independently bound map");
        }
        // Re-establishing after binding models reopening an already issued interface.
        NexusSpaceUnitAuthority.clearInterfaceContext(player.getUUID());
        if (NexusSpaceUnitAuthority.establishInterfaceContext(
                player, InteractionHand.MAIN_HAND, NexusSpaceUnitAuthority.SOURCE_TYPE_PLAYER, player.getUUID()).isEmpty()) {
            player.discard();
            helper.fail("Previously issued interface did not establish a teleport context");
            return;
        }
        if ("discovery_to_coverage".equals(cancellation)) {
            java.util.Arrays.fill(MapItem.getSavedData(player.getMainHandItem(), level).colors, (byte) 0);
            discovery.markDiscovered(player.getUUID(), targetId);
        }
        var survivalQuote = survival ? NexusSpaceUnitAuthority.currentMapPayload(player).orElseThrow().entries()
                .stream().filter(e -> e.id().equals(targetId)).findFirst().orElseThrow() : null;
        if (survival && (survivalQuote.foodPointsNeeded() <= 0 || (crossDimension ? survivalQuote.amethystCost() <= 0 : survivalQuote.amethystCost() != 0)))
            throw helper.assertionException("Survival fixture must require food and the expected dimension-specific amethyst cost");
        NexusSpaceUnitAuthority.startTeleport(
                player, NexusSpaceUnitAuthority.SOURCE_TYPE_PLAYER, player.getUUID(), targetId);
        if (survival && (player.getInventory().getItem(10).getCount() != 32
                || player.getInventory().getItem(11).getCount() != 7 || player.getFoodData().getFoodLevel() != 1))
            throw helper.assertionException("Starting countdown charged resources before completion");
        if (!NexusSpaceUnitAuthority.hasActiveTeleportSession(player.getUUID())) {
            player.discard();
            helper.fail("Valid bound interface did not start a teleport session: " + bound.getItem());
            return;
        }

        if ("coverage_to_discovery".equals(cancellation)) {
            discovery.markDiscovered(player.getUUID(), targetId);
            java.util.Arrays.fill(MapItem.getSavedData(player.getMainHandItem(), level).colors, (byte) 0);
        } else if ("discovery_to_coverage".equals(cancellation)) {
            java.util.Arrays.fill(MapItem.getSavedData(player.getMainHandItem(), level).colors, (byte) 4);
            discovery.removeDiscovered(player.getUUID(), targetId);
        } else if (cancellation != null && !"cross_dimension".equals(cancellation)) {
            if ("held_map".equals(cancellation)) {
                player.setItemInHand(InteractionHand.MAIN_HAND, alternateMap);
                if (TeleportInterfaceItemResolver.resolve(player, InteractionHand.MAIN_HAND).isEmpty())
                    throw helper.assertionException("Replacement map must itself be a registered valid map");
            } else if ("disabled_target".equals(cancellation)) {
                level.setBlockAndUpdate(target, Blocks.AIR.defaultBlockState());
                NexusSpaceUnitSavedData.loadCanonical(level.getServer().overworld().getDataStorage())
                        .disableLodestone(targetId, level.getGameTime());
            } else if ("private_target".equals(cancellation)) {
                NexusSpaceUnitSavedData.loadCanonical(level.getServer().overworld().getDataStorage()).put(
                        unit(targetId, targetOwner, "Now private", level.dimension(), target,
                                SpaceUnitVisibility.PRIVATE, SpaceUnitStatus.ACTIVE));
            } else if ("cross_resources".equals(cancellation)) {
                player.getInventory().setItem(11, ItemStack.EMPTY);
            } else if ("resources".equals(cancellation)) {
                player.getInventory().setItem(10, ItemStack.EMPTY);
            } else if ("erased_coverage".equals(cancellation)) {
                java.util.Arrays.fill(MapItem.getSavedData(player.getMainHandItem(), level).colors, (byte) 0);
            } else throw new IllegalArgumentException("Unknown cancellation fixture");
            helper.startSequence().thenExecuteAfter(2, () -> {
                if (NexusSpaceUnitAuthority.hasActiveTeleportSession(player.getUUID())
                        || player.blockPosition().closerThan(target, 3))
                    throw helper.assertionException("Independent map bypassed teleport cancellation: " + cancellation);
                if (survival && (player.getInventory().getItem(10).getCount() != ("resources".equals(cancellation) ? 0 : 32)
                        || player.getInventory().getItem(11).getCount() != ("cross_resources".equals(cancellation) ? 0 : 7)
                        || player.getFoodData().getFoodLevel() != 1 || player.getFoodData().getSaturationLevel() != 0F))
                    throw helper.assertionException("Cancelled survival teleport changed payment resources");
            }).thenExecute(() -> {
                NexusSpaceUnitAuthority.clearInterfaceContext(player.getUUID());
                NexusTeleportTestMessages.clear(player.getUUID()); player.discard();
            }).thenSucceed();
            return;
        }

        if (destroyDuringTeleport) {
            level.setBlockAndUpdate(mapAnchor, Blocks.AIR.defaultBlockState());
            NexusSpaceUnitSavedData.loadCanonical(level.getServer().overworld().getDataStorage())
                    .disableLodestone(mapAnchorId, level.getGameTime());
        }

        if (deathTarget) helper.runAtTickTime(20, () -> {
            deathBackpack[0].setPos(target.getX() + 2.5, target.getY() + 1, target.getZ() + .5);
            new NexusDeathBackpackNodeAdapter(new NexusDeathNodeAuthority()).moved(level, targetId,
                    deathBackpack[0].getUUID(), player.getUUID(), deathBackpack[0].blockPosition());
        });
        final long[] completedAt = {-1};
        helper.succeedWhen(() -> {
            BlockPos landed = player.blockPosition();
            int horizontalOffset = Math.max(
                    Math.abs(landed.getX() - target.getX()),
                    Math.abs(landed.getZ() - target.getZ()));
            if (NexusSpaceUnitAuthority.hasActiveTeleportSession(player.getUUID())) {
                throw helper.assertionException("Waiting for active bound interface teleport: " + bound.getItem());
            }
            if (!player.getMainHandItem().getOrDefault(DataComponents.CUSTOM_DATA,
                    net.minecraft.world.item.component.CustomData.EMPTY).copyTag().contains("totem_nexus_soulbound_token")
                    || horizontalOffset > TeleportInterfaceQuotePolicy.MAX_DEVIATION + 1
                    || Math.abs(landed.getY() - target.above().getY()) > 8) {
                throw helper.assertionException("Bound interface teleport did not reach its permitted target area: "
                        + bound.getItem() + " at " + landed.toShortString()
                        + "; messages=" + NexusTeleportTestMessages.messages(player.getUUID())
                        + "; target=" + level.getBlockState(target)
                        + "; alive=" + player.isAlive() + "; removed=" + player.isRemoved());
            }
            if (survival) {
                int breadCost = (survivalQuote.foodPointsNeeded() + 4) / 5;
                if (player.getInventory().getItem(10).getCount() != 32 - breadCost
                        || player.getInventory().getItem(11).getCount() != 7 - survivalQuote.amethystCost()
                        || player.getFoodData().getFoodLevel() != 1 || player.getFoodData().getSaturationLevel() != 0F)
                    throw helper.assertionException("Successful survival teleport did not deduct its quoted food exactly once");
                if (completedAt[0] < 0) completedAt[0] = level.getGameTime();
                if (level.getGameTime() - completedAt[0] < 5)
                    throw helper.assertionException("Checking completed teleport cannot charge again on later ticks");
            }
            if (player.level() != destinationLevel)
                throw helper.assertionException("Teleport did not enter the expected destination dimension");
            if (bound.is(Items.FILLED_MAP)) {
                ItemStack heldMap = player.getMainHandItem();
                var data = MapItem.getSavedData(heldMap, level);
                if (NexusInterfaceBinding.read(heldMap) != null
                        || !bound.get(DataComponents.MAP_ID).equals(heldMap.get(DataComponents.MAP_ID))
                        || data.centerX != mapAnchor.getX() || data.centerZ != mapAnchor.getZ())
                    throw helper.assertionException("Map teleport mutated MapId/center or restored item identity");
            }
            if (deathTarget && !NexusRecoveryLanding.reachable(level, landed, deathBackpack[0].blockPosition()))
                throw helper.assertionException("Arrival did not follow moving backpack within short walk");
            if (NexusRecoveryGrace.active(player) != deathTarget) throw helper.assertionException("Completion rescue eligibility mismatch");
            if (!NexusSafeLanding.isSafeLoaded(destinationLevel, landed)) {
                var chunk=level.getChunkSource().getChunkNow(landed.getX()>>4,landed.getZ()>>4);
                throw helper.assertionException("Unsafe arrival: feet="+landed+" chunk="+(chunk!=null)
                        +" blocks="+(chunk==null?"unloaded":chunk.getBlockState(landed.below())+" / "+chunk.getBlockState(landed)+" / "+chunk.getBlockState(landed.above()))
                        +" velocity="+player.getDeltaMovement()+" target="+target+" messages="+NexusTeleportTestMessages.messages(player.getUUID()));
            }
            NexusRecoveryGrace.cancel(player);
            NexusTeleportTestMessages.clear(player.getUUID());
            player.discard();
        });
    }

    static void buildFunctionalArray(ServerLevel level, BlockPos anchor) {
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                BlockPos position = anchor.offset(x, 0, z);
                level.setBlockAndUpdate(position, (x == 0 && z == 0
                        ? Blocks.LODESTONE
                        : Blocks.GOLD_BLOCK).defaultBlockState());
            }
        }
    }

    private static NexusMapBindingSavedData mapBindings(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(NexusMapBindingSavedData.TYPE);
    }

    private static MapId unusedMapId(ServerLevel level) {
        var storage = level.getServer().overworld().getDataStorage();
        var records = storage.get(NexusMapRecordSavedData.TYPE);
        var legacy = NexusMapBindingSavedData.loadCanonical(storage);
        for (int attempt = 0; attempt < 1024; attempt++) {
            MapId candidate = level.getFreeMapId();
            if (level.getMapData(candidate) == null
                    && (records == null || records.get(candidate).isEmpty())
                    && legacy.get(candidate).isEmpty()) return candidate;
        }
        throw new IllegalStateException("Could not allocate an unused GameTest MapId");
    }

    static ItemStack bindSingle(
            GameTestHelper helper,
            net.minecraft.server.level.ServerPlayer player,
            ServerLevel level,
            BlockPos anchor,
            UUID unitId,
            ItemStack stack) {
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Preserved " + stack.getItem()));
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        var input = TeleportInterfaceItemResolver.resolveRegistrationInput(player, InteractionHand.MAIN_HAND)
                .orElseThrow(() -> helper.assertionException("Interface did not resolve for binding"));
        if (!NexusSpaceUnitAuthority.bindInterface(
                player, InteractionHand.MAIN_HAND, stack, input, level, anchor, unitId)) {
            var unit = NexusSpaceUnitSavedData.loadCanonical(level.getServer().overworld().getDataStorage())
                    .get(unitId).orElse(null);
            throw helper.assertionException("Interface binding failed: type=" + input.type()
                    + ", loaded=" + level.isLoaded(anchor)
                    + ", block=" + (level.isLoaded(anchor) ? level.getBlockState(anchor) : "unloaded")
                    + ", unit=" + unit);
        }
        ItemStack result = player.getItemInHand(InteractionHand.MAIN_HAND).copy();
        if (input.type() == TeleportInterfaceItemResolver.RegistrationInputType.EMPTY_MAP
                && !result.is(Items.FILLED_MAP)) {
            result = takeCreatedMap(player);
            if (result.isEmpty()) {
                throw helper.assertionException("Creative map binding did not return its created map");
            }
        }
        if (result.is(Items.FILLED_MAP)) java.util.Arrays.fill(MapItem.getSavedData(result, level).colors, (byte) 4);
        return result;
    }

    private static ItemStack takeCreatedMap(net.minecraft.server.level.ServerPlayer player) {
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            ItemStack candidate = player.getInventory().getItem(slot);
            if (!candidate.is(Items.FILLED_MAP)) continue;
            ItemStack result = candidate.copy();
            player.getInventory().setItem(slot, ItemStack.EMPTY);
            return result;
        }
        return ItemStack.EMPTY;
    }

    private static ItemStack findBound(
            net.minecraft.server.level.ServerPlayer player,
            net.minecraft.world.item.Item item,
            UUID unitId) {
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            ItemStack candidate = player.getInventory().getItem(slot);
            if (candidate.is(item) && unitId.equals(NexusInterfaceBinding.read(candidate))) {
                ItemStack taken = candidate.copy();
                player.getInventory().setItem(slot, ItemStack.EMPTY);
                return taken;
            }
        }
        return null;
    }

    private static int countBound(net.minecraft.server.level.ServerPlayer player, UUID unitId) {
        int count = 0;
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            ItemStack candidate = player.getInventory().getItem(slot);
            if (unitId.equals(NexusInterfaceBinding.read(candidate))) count += candidate.getCount();
        }
        return count;
    }
}
