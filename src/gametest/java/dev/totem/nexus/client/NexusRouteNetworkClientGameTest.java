package dev.totem.nexus.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.totem.nexus.space.NexusRouteNetworkFixture;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import java.util.UUID;

/** Real v2 packets, server route authority, and the production screen. */
@SuppressWarnings("UnstableApiUsage")
public final class NexusRouteNetworkClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            world.getServer().runOnServer(NexusRouteNetworkFixture::protectPlayer);
            world.getConnection().waitForChunksRender();
            UUID target = world.getServer().computeOnServer(NexusRouteNetworkFixture::open);
            context.waitForScreen(NexusSpaceUnitMapScreen.class);
            context.waitFor(client -> client.player != null && client.player.distanceToSqr(64.5, 81, 64.5) < 1.0, 200);
            var openedScreen = context.computeOnClient(client -> {
                var screen = (NexusSpaceUnitMapScreen) client.gui.screen();
                if (screen.isPauseScreen()) throw new AssertionError("Route screen pauses the integrated server");
                return screen;
            });
            context.waitTicks(20);
            long before = world.getServer().computeOnServer(server -> server.overworld().getGameTime());
            world.getServer().waitFor(server -> server.overworld().getGameTime() > before);
            context.runOnClient(client -> {
                if (client.gui.screen() != openedScreen)
                    throw new AssertionError("Route screen closed while checking server tick progress");
            });
            try {
                requestTarget(context, target);
                waitForResponse(context, target, true);
                context.runOnClient(client -> assertMatching(target, true));
                refreshThenRequest(context, target);
                waitForResponse(context, target, true);
                context.runOnClient(client -> assertMatching(target, true));
                world.getServer().runOnServer(NexusRouteNetworkFixture::revoke);
                rejectedRefresh(context);
                requestTarget(context, target);
                waitForResponse(context, target, false);
                context.runOnClient(client -> {
                    assertMatching(target, false);
                    var screen = (NexusSpaceUnitMapScreen) client.gui.screen();
                    if (screen.routeAcceptanceForVisualTest() != null)
                        throw new AssertionError("Revoked route retained an acceptance");
                });
                world.getServer().runOnServer(NexusRouteNetworkFixture::assertNoCommit);
                context.runOnClient(client -> ClientPacketProbe.resetRefresh());
                world.getServer().runOnServer(NexusRouteNetworkFixture::reopen);
                context.waitForScreen(NexusSpaceUnitMapScreen.class);
                context.waitFor(client -> ClientPacketProbe.mapUpdates() > 0, 400);
                requestTarget(context, target);
                waitForResponse(context, target, true);
                refreshThenRequest(context, target);
                waitForResponse(context, target, true);
                context.waitFor(client -> ((NexusSpaceUnitMapScreen) client.gui.screen()).teleportButtonActiveForVisualTest(), 200);
                context.runOnClient(client -> {
                    var screen = (NexusSpaceUnitMapScreen) client.gui.screen();
                    var request = ClientPacketProbe.routeRequest();
                    var response = ClientPacketProbe.routeResponse();
                    int[] point = screen.teleportButtonCenterForVisualTest();
                    ClientPacketProbe.reset();
                    screen.mouseClicked(new MouseButtonEvent(point[0], point[1], new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false);
                    var accept = ClientPacketProbe.routeAcceptance();
                    if (request == null || response == null || accept == null || ClientPacketProbe.teleportSends() != 0
                            || !target.equals(accept.targetUnitId()) || !response.summary().fingerprint().equals(accept.routeFingerprint()))
                        throw new AssertionError("Mouse acceptance did not send the server fingerprint");
                });
            } finally {
                context.setScreen(() -> null);
                world.getServer().runOnServer(NexusRouteNetworkFixture::revoke);
            }
        }
    }

    private static void waitForResponse(ClientGameTestContext context, UUID target, boolean available) {
        try {
            context.waitFor(client -> {
                var request = ClientPacketProbe.routeRequest(); var response = ClientPacketProbe.routeResponse();
                if (request == null || response == null || !response.requestId().equals(request.requestId())
                        || response.summary().available() != available) return false;
                if (!available) return true;
                if (!(client.gui.screen() instanceof NexusSpaceUnitMapScreen screen)) return false;
                var acceptance = screen.routeAcceptanceForVisualTest();
                return acceptance != null && acceptance.targetUnitId().equals(target)
                        && acceptance.routeFingerprint().equals(response.summary().fingerprint());
            }, 600);
        } catch (AssertionError timeout) {
            String state = context.computeOnClient(client -> {
                var request = ClientPacketProbe.routeRequest(); var response = ClientPacketProbe.routeResponse();
                var screen = client.gui.screen();
                return "request=" + (request != null) + ", response=" + (response != null)
                        + ", tokenMatches=" + (request != null && response != null && request.requestId().equals(response.requestId()))
                        + ", available=" + (response == null ? "none" : response.summary().available())
                        + ", screen=" + (screen == null ? "none" : screen.getClass().getSimpleName())
                        + ", playerAlive=" + (client.player != null && client.player.isAlive());
            });
            throw new AssertionError("Timed out awaiting route response (expected available=" + available + "): " + state, timeout);
        }
    }

    private static void requestTarget(ClientGameTestContext context, UUID target) {
        context.runOnClient(client -> {
            var screen = (NexusSpaceUnitMapScreen) client.gui.screen();
            ClientPacketProbe.resetRoute();
            ClientPacketProbe.resetRefresh();
            clickTarget(screen, target);
            var request = ClientPacketProbe.routeRequest();
            if (ClientPacketProbe.refreshSends() != 0 || request == null || !target.equals(request.targetUnitId()))
                throw new AssertionError("Mouse selection did not send only a v2 route request");
        });
    }

    private static void clickTarget(NexusSpaceUnitMapScreen screen, UUID target) {
        try {
            var listX = NexusSpaceUnitMapScreen.class.getDeclaredMethod("listX");
            var listY = NexusSpaceUnitMapScreen.class.getDeclaredMethod("listY");
            var listHeight = NexusSpaceUnitMapScreen.class.getDeclaredMethod("listHeight");
            var entryAt = NexusSpaceUnitMapScreen.class.getDeclaredMethod("listEntryAt", double.class, double.class);
            listX.setAccessible(true); listY.setAccessible(true); listHeight.setAccessible(true); entryAt.setAccessible(true);
            int x = (int) listX.invoke(screen) + 8, y = (int) listY.invoke(screen);
            int end = y + (int) listHeight.invoke(screen);
            for (int row = y + 25; row < end; row += 30) {
                if (target.equals(entryAt.invoke(screen, (double) x, (double) row))) {
                    boolean clicked = screen.mouseClicked(new MouseButtonEvent(x, row,
                            new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false);
                    if (!clicked || !target.equals(screen.selectedUnitIdForVisualTest()))
                        throw new AssertionError("Mouse route selection failed");
                    return;
                }
            }
            throw new AssertionError("Route target row not visible");
        } catch (ReflectiveOperationException failure) { throw new AssertionError("Cannot locate route target", failure); }
    }

    private static void rejectedRefresh(ClientGameTestContext context) {
        context.runOnClient(client -> {
            var screen = (NexusSpaceUnitMapScreen) client.gui.screen();
            try {
                var field = NexusSpaceUnitMapScreen.class.getDeclaredField("refreshButton"); field.setAccessible(true);
                var button = (net.minecraft.client.gui.components.Button) field.get(screen);
                ClientPacketProbe.resetRefresh();
                int x = button.getX() + button.getWidth() / 2, y = button.getY() + button.getHeight() / 2;
                screen.mouseClicked(new MouseButtonEvent(x, y, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false);
                screen.mouseReleased(new MouseButtonEvent(x, y, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)));
                if (ClientPacketProbe.refreshRequest() == null) throw new AssertionError("Rejected refresh request was not sent");
            } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
        });
        context.waitFor(client -> ClientPacketProbe.refreshResponse() != null, 400);
        context.runOnClient(client -> {
            var request = ClientPacketProbe.refreshRequest(); var response = ClientPacketProbe.refreshResponse();
            var screen = (NexusSpaceUnitMapScreen) client.gui.screen();
            if (response.map().isPresent() || !response.requestId().equals(request.requestId())
                    || screen.routeAcceptanceForVisualTest() != null)
                throw new AssertionError("Revoked context did not fail refresh closed");
        });
    }

    private static void refreshThenRequest(ClientGameTestContext context, UUID target) {
        context.runOnClient(client -> {
            var screen = (NexusSpaceUnitMapScreen) client.gui.screen();
            try {
                var field = NexusSpaceUnitMapScreen.class.getDeclaredField("refreshButton"); field.setAccessible(true);
                var button = (net.minecraft.client.gui.components.Button) field.get(screen);
                ClientPacketProbe.resetRefresh();
                ClientPacketProbe.resetRoute();
                int x = button.getX() + button.getWidth() / 2, y = button.getY() + button.getHeight() / 2;
                screen.mouseClicked(new MouseButtonEvent(x, y, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false);
                screen.mouseReleased(new MouseButtonEvent(x, y, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)));
                if (ClientPacketProbe.refreshSends() != 1) throw new AssertionError("Refresh was not sent once");
                clickTarget(screen, target);
                if (ClientPacketProbe.routeRequest() != null || screen.routeAcceptanceForVisualTest() != null)
                    throw new AssertionError("Route was not deferred while refresh was pending");
                // An unrelated legacy map must not release the refresh barrier.
                screen.applyPayload(screen.observerPayload());
                if (ClientPacketProbe.routeRequest() != null)
                    throw new AssertionError("Uncorrelated map released pending refresh");
            } catch (ReflectiveOperationException failure) { throw new AssertionError("Cannot access refresh button", failure); }
        });
        context.waitFor(client -> ClientPacketProbe.refreshRequest() != null && ClientPacketProbe.refreshResponse() != null
                && ClientPacketProbe.refreshResponse().requestId().equals(ClientPacketProbe.refreshRequest().requestId())
                && ClientPacketProbe.refreshResponse().map().isPresent() && ClientPacketProbe.routeRequest() != null, 400);
    }

    private static void assertMatching(UUID target, boolean available) {
        var request = ClientPacketProbe.routeRequest(); var response = ClientPacketProbe.routeResponse();
        if (request == null || response == null || !request.requestId().equals(response.requestId())
                || !request.sourceType().equals(response.sourceType()) || !request.sourceUnitId().equals(response.sourceUnitId())
                || !target.equals(response.targetUnitId()) || response.summary().available() != available)
            throw new AssertionError("V2 request and server response do not match");
    }
}
