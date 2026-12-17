package dev.totem.nexus.space;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import java.util.Set;
import java.util.UUID;

/** Server-thread-only setup for the real client route network test. */
public final class NexusRouteNetworkFixture {
    private NexusRouteNetworkFixture() {}
    public static void protectPlayer(MinecraftServer server) {
        var player = server.getPlayerList().getPlayers().getFirst();
        if (!player.isAlive()) throw new AssertionError("Route network player died before protection");
        player.setNoGravity(true);
        player.getAbilities().invulnerable = true;
        player.onUpdateAbilities();
        player.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        player.resetFallDistance();
    }
    public static UUID open(MinecraftServer server) {
        var player = server.getPlayerList().getPlayers().getFirst();
        if (!player.isAlive()) throw new AssertionError("Route network player died before fixture setup");
        var level = player.level();
        var source = new BlockPos(64, 80, 64);
        var target = source.offset(256, 0, 0);
        var chunk = ChunkPos.containing(target);
        for (int x = chunk.x() - 1; x <= chunk.x() + 1; x++)
            for (int z = chunk.z() - 1; z <= chunk.z() + 1; z++) level.getChunk(x, z);
        NexusInterfaceLifecycleGameTest.buildFunctionalArray(level, source);
        NexusInterfaceLifecycleGameTest.buildFunctionalArray(level, target);
        player.setNoGravity(true);

        player.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        player.resetFallDistance();
        player.setGameMode(GameType.SURVIVAL);
        player.teleportTo(source.getX() + .5, source.getY() + 1, source.getZ() + .5);
        UUID sourceId = UUID.randomUUID(), targetId = UUID.randomUUID();
        NexusInterfaceLifecycleGameTest.putLodestone(level, sourceId, player.getUUID(), source, SpaceUnitVisibility.PRIVATE, Set.of());
        NexusInterfaceLifecycleGameTest.putLodestone(level, targetId, player.getUUID(), target, SpaceUnitVisibility.PRIVATE, Set.of());
        var units = NexusSpaceUnitSavedData.loadCanonical(server.overworld().getDataStorage());
        units.rescanLodestone(level, sourceId); units.rescanLodestone(level, targetId);
        var discovered = server.overworld().getDataStorage().computeIfAbsent(NexusSpaceDiscoverySavedData.TYPE);
        discovered.markDiscovered(player.getUUID(), sourceId); discovered.markDiscovered(player.getUUID(), targetId);
        ItemStack compass = new ItemStack(Items.RECOVERY_COMPASS);
        if (!NexusInterfaceBinding.write(compass, level, source, sourceId)) throw new AssertionError("Cannot bind compass");
        player.setItemInHand(InteractionHand.MAIN_HAND, compass);
        player.getInventory().setItem(10, new ItemStack(Items.BREAD, 32));
        NexusSpaceUnitAuthority.clearInterfaceContext(player.getUUID());
        NexusSpaceUnitAuthority.establishInterfaceContext(player, InteractionHand.MAIN_HAND,
                NexusSpaceUnitAuthority.SOURCE_TYPE_PLAYER, player.getUUID()).orElseThrow();
        NexusSpaceUnitAuthority.sendSpaceUnitMap(player);
        return targetId;
    }
    public static void reopen(MinecraftServer server) {
        NexusSpaceUnitAuthority.sendSpaceUnitMap(server.getPlayerList().getPlayers().getFirst());
    }
    public static void revoke(MinecraftServer server) {
        NexusSpaceUnitAuthority.clearInterfaceContext(server.getPlayerList().getPlayers().getFirst().getUUID());
    }
    public static void assertNoCommit(MinecraftServer server) {
        var player = server.getPlayerList().getPlayers().getFirst();
        if (NexusSpaceUnitAuthority.hasActiveTeleportSession(player.getUUID())
                || NexusSpaceUnitAuthority.hasActiveRoutedEndpointLoadOrSession(player.getUUID())
                || NexusSpaceUnitAuthority.hasRouteReservation(player.getUUID())
                || player.getInventory().getItem(10).getCount() != 32)
            throw new AssertionError("Rejected route changed server authority or resources");
    }
}
