package dev.totem.nexus.client;

import dev.totem.nexus.network.NexusMapDetailPayload;
import dev.totem.nexus.network.NexusTeleportRoutePayload;
import dev.totem.nexus.network.SpaceUnitFriendsPayload;
import dev.totem.nexus.network.SpaceUnitMapPayload;
import dev.totem.nexus.network.SpaceUnitRegistrationPreviewPayload;
import dev.totem.nexus.network.TeleportArrayVisualizationPayload;
import dev.totem.nexus.network.TeleportArrayVisualizationStatusPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;

/**
 * Owns client registration for the future TotemNexus module.
 */
public final class NexusClientBootstrap {
    private NexusClientBootstrap() {
    }

    public static void registerNetworking() {
        ClientPlayNetworking.registerGlobalReceiver(dev.totem.nexus.network.MapDestinationPagePayload.TYPE,
                (payload, context) -> context.client().execute(() -> {
                    if (context.client().gui.screen() instanceof NexusSpaceUnitMapScreen screen)
                        screen.applyDestinationPage(payload);
                }));
        ClientPlayNetworking.registerGlobalReceiver(SpaceUnitMapPayload.TYPE,
                (payload, context) -> {
                    Minecraft mc = context.client();
                    mc.execute(() -> {
                        NexusSpaceUnitMapScreen screen = NexusSpaceUnitMapScreen.CURRENT;
                        if (screen != null && screen.isFor(payload.sourceType(), payload.sourceUnitId())) {
                            screen.applyPayload(payload);
                        } else {
                            mc.setScreenAndShow(new NexusSpaceUnitMapScreen(payload));
                        }
                    });
                });
        // Legacy responses cannot be correlated and must not mutate a v2 screen.
        ClientPlayNetworking.registerGlobalReceiver(NexusTeleportRoutePayload.TYPE, (payload, context) -> {});
        ClientPlayNetworking.registerGlobalReceiver(dev.totem.nexus.network.NexusTeleportRouteV2Payload.TYPE,
                (payload, context) -> context.client().execute(() -> {
                    if (context.client().gui.screen() instanceof NexusSpaceUnitMapScreen screen) {
                        screen.applyRoutePayloadV2(payload);
                    }
                }));

        ClientPlayNetworking.registerGlobalReceiver(dev.totem.nexus.network.NexusRefreshV2Payload.TYPE,
                (payload, context) -> context.client().execute(() -> {
                    if (context.client().gui.screen() instanceof NexusSpaceUnitMapScreen screen) screen.applyRefreshPayload(payload);
                }));

        ClientPlayNetworking.registerGlobalReceiver(NexusMapDetailPayload.TYPE,
                (payload, context) -> context.client().execute(() -> NexusMapDetailClientState.accept(payload)));

        ClientPlayNetworking.registerGlobalReceiver(SpaceUnitFriendsPayload.TYPE,
                (payload, context) -> {
                    Minecraft mc = context.client();
                    mc.execute(() -> {
                        NexusSpaceUnitFriendsScreen screen = NexusSpaceUnitFriendsScreen.CURRENT;
                        if (screen != null) {
                            screen.applyPayload(payload);
                        } else {
                            mc.setScreenAndShow(new NexusSpaceUnitFriendsScreen(null, payload));
                        }
                    });
                });

        ClientPlayNetworking.registerGlobalReceiver(SpaceUnitRegistrationPreviewPayload.TYPE,
                (payload, context) -> {
                    Minecraft mc = context.client();
                    mc.execute(() -> mc.setScreenAndShow(new NexusSpaceUnitRegistrationPreviewScreen(payload)));
                });

        ClientPlayNetworking.registerGlobalReceiver(TeleportArrayVisualizationPayload.TYPE,
                (payload, context) -> context.client().execute(() ->
                        NexusArrayVisualizationClient.accept(payload)));
        ClientPlayNetworking.registerGlobalReceiver(TeleportArrayVisualizationStatusPayload.TYPE,
                (payload, context) -> context.client().execute(() ->
                        NexusArrayVisualizationClient.acceptStatus(payload)));
    }
}
