package dev.totem.nexus.gametest.mixin.client;

import dev.totem.nexus.client.ClientPacketProbe;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientCommonPacketListenerImpl.class)
public abstract class ClientPacketProbeMixin {
    @Inject(method = "send(Lnet/minecraft/network/protocol/Packet;)V", at = @At("HEAD"))
    private void totem$recordClientPacket(Packet<?> packet, CallbackInfo ci) {
        ClientPacketProbe.record();
        if (packet instanceof net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket custom
                && custom.payload() instanceof dev.totem.nexus.network.RequestNexusRefreshV2Payload refresh) {
            ClientPacketProbe.recordRefresh();
            ClientPacketProbe.recordRefreshRequest(refresh);
        }
        if (packet instanceof net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket custom
                && custom.payload() instanceof dev.totem.nexus.network.AcceptNexusTeleportRoutePayload acceptance)
            ClientPacketProbe.recordRouteAcceptance(acceptance);
        if (packet instanceof net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket custom
                && custom.payload() instanceof dev.totem.nexus.network.RequestNexusTeleportRouteV2Payload route)
            ClientPacketProbe.recordRouteRequest(route);
        if (packet instanceof net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket custom
                && custom.payload() instanceof dev.totem.nexus.network.StartSpaceUnitTeleportPayload)
            ClientPacketProbe.recordTeleport();
        if (packet instanceof net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket custom
                && custom.payload() instanceof dev.totem.nexus.network.RequestMapDestinationPagePayload)
            ClientPacketProbe.recordPage();
    }
}
