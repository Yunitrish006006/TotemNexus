package dev.totem.nexus.space;

import com.mojang.serialization.JsonOps;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public final class NexusTeleportRouteProjectionGameTest {
    @GameTest
    public void shortestDurationSelectsDirectOrAuthorizedRelayDeterministically(GameTestHelper helper) {
        NexusTeleportRoute.Node source = node(helper, helper.absolutePos(new BlockPos(0, 2, 2)));
        NexusTeleportRoute.Node relay = node(helper, helper.absolutePos(new BlockPos(50, 2, 2)));
        NexusTeleportRoute.Node target = node(helper, helper.absolutePos(new BlockPos(100, 2, 2)));

        NexusTeleportRoutePlanner.Plan direct = NexusTeleportRoutePlanner.plan(
                source, target, List.of(relay), route -> Optional.of(new NexusTeleportRoutePlanner.RouteScore(
                        route.relayCount() == 0 ? 80 : 100, 0, 0, 0))).orElseThrow();
        NexusTeleportRoutePlanner.Plan relayed = NexusTeleportRoutePlanner.plan(
                source, target, List.of(relay), route -> Optional.of(new NexusTeleportRoutePlanner.RouteScore(
                        route.relayCount() == 0 ? 120 : 90, 0, 0, 0))).orElseThrow();

        if (direct.route().relayCount() != 0
                || !relayed.route().nodes().equals(List.of(source, relay, target))) {
            helper.fail("Shortest-duration routing did not preserve direct travel or select the faster relay");
        }
        helper.succeed();
    }

    @GameTest
    public void relaysRespectOwnerFriendPublicAndPrivateVisibility(GameTestHelper helper) {
        NexusSpaceUnitSavedData units = isolatedRegistry();
        UUID player = UUID.randomUUID();
        UUID friendOwner = UUID.randomUUID();
        UUID publicOwner = UUID.randomUUID();
        UUID privateOwner = UUID.randomUUID();
        NexusSpaceUnitRecord owned = unit(helper, player, SpaceUnitVisibility.PRIVATE, new BlockPos(10, 2, 2));
        NexusSpaceUnitRecord friend = unit(helper, friendOwner, SpaceUnitVisibility.FRIENDS, new BlockPos(20, 2, 2));
        NexusSpaceUnitRecord publicUnit = unit(helper, publicOwner, SpaceUnitVisibility.PUBLIC, new BlockPos(30, 2, 2));
        NexusSpaceUnitRecord privateUnit = unit(helper, privateOwner, SpaceUnitVisibility.PRIVATE, new BlockPos(40, 2, 2));
        units.put(owned);
        units.put(friend);
        units.put(publicUnit);
        units.put(privateUnit);

        List<UUID> candidates = NexusTeleportRouteProjectionService.authorizedRelays(
                        units, player, (viewer, owner) -> viewer.equals(player) && owner.equals(friendOwner))
                .candidates().stream().map(NexusTeleportRoute.Node::id).toList();
        List<UUID> expected = List.of(owned.id(), friend.id(), publicUnit.id()).stream().sorted().toList();
        if (!candidates.equals(expected) || candidates.contains(privateUnit.id())) {
            helper.fail("Relay projection exposed an unauthorized private array or hid an authorized array");
        }
        helper.succeed();
    }

    @GameTest
    public void unauthorizedArrayContributesOnlyAggregateInterference(GameTestHelper helper) {
        NexusSpaceUnitSavedData units = isolatedRegistry();
        UUID player = UUID.randomUUID();
        NexusSpaceUnitRecord privateUnit = unit(
                helper, UUID.randomUUID(), SpaceUnitVisibility.PRIVATE, new BlockPos(50, 2, 4));
        units.put(privateUnit);
        BlockPos sourcePos = helper.absolutePos(new BlockPos(0, 2, 2));
        BlockPos targetPos = helper.absolutePos(new BlockPos(100, 2, 2));
        NexusTeleportRoute.Edge edge = new NexusTeleportRoute.Edge(
                node(helper, sourcePos), node(helper, targetPos));

        var relays = NexusTeleportRouteProjectionService.authorizedRelays(units, player, (viewer, owner) -> false);
        var interference = NexusTeleportRouteProjectionService.aggregateInterference(units, edge, 0, id -> false);
        if (!relays.candidates().isEmpty() || interference.aggregateTicks() <= 0) {
            helper.fail("Unauthorized array became a relay or failed to affect aggregate interference");
        }
        if (NexusTeleportRouteProjectionService.EdgeInterferenceProjection.class.getRecordComponents().length != 1
                || !NexusTeleportRouteProjectionService.EdgeInterferenceProjection.class
                .getRecordComponents()[0].getName().equals("aggregateTicks")) {
            helper.fail("Interference projection exposes private array metadata");
        }
        helper.succeed();
    }

    @GameTest
    public void savedRelayProjectionSurvivesCodecReloadAndRemainsPlannable(GameTestHelper helper) {
        NexusSpaceUnitSavedData units = isolatedRegistry();
        UUID player = UUID.randomUUID();
        NexusSpaceUnitRecord relayRecord = unit(
                helper, player, SpaceUnitVisibility.PRIVATE, new BlockPos(50, 2, 2));
        units.put(relayRecord);

        var encoded = NexusSpaceUnitSavedData.CODEC.encodeStart(JsonOps.INSTANCE, units).getOrThrow();
        NexusSpaceUnitSavedData restored = NexusSpaceUnitSavedData.CODEC
                .parse(JsonOps.INSTANCE, encoded).getOrThrow();
        var projected = NexusTeleportRouteProjectionService.authorizedRelays(
                restored, player, (viewer, owner) -> false).candidates();
        NexusTeleportRoute.Node source = node(helper, helper.absolutePos(new BlockPos(0, 2, 2)));
        NexusTeleportRoute.Node target = node(helper, helper.absolutePos(new BlockPos(100, 2, 2)));
        NexusTeleportRoutePlanner.Plan plan = NexusTeleportRoutePlanner.plan(
                source, target, projected, route -> Optional.of(new NexusTeleportRoutePlanner.RouteScore(
                        route.relayCount() == 0 ? 120 : 90, 0, 0, 0))).orElseThrow();

        if (projected.size() != 1
                || !projected.getFirst().id().equals(relayRecord.id())
                || !restored.get(relayRecord.id()).orElseThrow().structure().equals(relayRecord.structure())
                || plan.route().relayCount() != 1) {
            helper.fail("Saved relay projection or structure changed across codec reload");
        }
        helper.succeed();
    }

    private static NexusSpaceUnitSavedData isolatedRegistry() {
        return new NexusSpaceUnitSavedData();
    }

    private static NexusSpaceUnitRecord unit(
            GameTestHelper helper,
            UUID owner,
            SpaceUnitVisibility visibility,
            BlockPos relativePos) {
        BlockPos position = helper.absolutePos(relativePos);
        SpaceStructureSnapshot.GeometryState geometry = SpaceStructureSnapshot.GeometryState.capture(
                position,
                List.of(position.offset(0, 0, 1)),
                ignored -> 8);
        SpaceStructureSnapshot structure = new SpaceStructureSnapshot(
                1, 1, 1, 0, 1, 0, 1, 0, SpaceStructureSnapshot.MaterialState.EMPTY, geometry);
        return new NexusSpaceUnitRecord(
                UUID.randomUUID(),
                SpaceUnitType.LODESTONE,
                helper.getLevel().dimension(),
                position,
                owner,
                "private-test-name",
                visibility,
                SpaceUnitStatus.ACTIVE,
                Set.of(),
                Set.of(),
                structure,
                0L,
                0L,
                Optional.empty());
    }

    private static NexusTeleportRoute.Node node(GameTestHelper helper, BlockPos position) {
        return new NexusTeleportRoute.Node(
                UUID.randomUUID(), SpaceUnitType.LODESTONE, helper.getLevel().dimension(), position);
    }
}
