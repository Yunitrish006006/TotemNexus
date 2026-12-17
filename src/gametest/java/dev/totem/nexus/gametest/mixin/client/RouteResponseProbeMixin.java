package dev.totem.nexus.gametest.mixin.client;

import dev.totem.nexus.client.ClientPacketProbe;
import dev.totem.nexus.client.NexusSpaceUnitMapScreen;
import dev.totem.nexus.network.NexusTeleportRouteV2Payload;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(NexusSpaceUnitMapScreen.class)
public abstract class RouteResponseProbeMixin {
    @Inject(method = "applyPayload", at = @At("HEAD"))
    private void totem$recordMapUpdate(dev.totem.nexus.network.SpaceUnitMapPayload payload, CallbackInfo ci) {
        ClientPacketProbe.recordMapUpdate();
    }
    @Inject(method = "applyRefreshPayload", at = @At("HEAD"))
    private void totem$recordRefreshResponse(dev.totem.nexus.network.NexusRefreshV2Payload payload, CallbackInfo ci) {
        ClientPacketProbe.recordRefreshResponse(payload);
    }
    @Inject(method = "applyRoutePayloadV2", at = @At("HEAD"))
    private void totem$recordRouteResponse(NexusTeleportRouteV2Payload payload, CallbackInfo ci) {
        ClientPacketProbe.recordRouteResponse(payload);
    }
}
