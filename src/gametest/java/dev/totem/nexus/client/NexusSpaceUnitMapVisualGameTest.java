package dev.totem.nexus.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.totem.nexus.mixin.NexusMapItemSavedDataInvoker;
import dev.totem.nexus.network.NexusTeleportRouteSummary;
import dev.totem.nexus.network.NexusTeleportRoutePayload;
import dev.totem.nexus.network.SpaceUnitMapPayload;
import dev.totem.nexus.space.TeleportInterfaceType;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

/** Native-scale visual coverage for list-only compass, marker-only map, and management presentations. */
@SuppressWarnings("UnstableApiUsage")
public final class NexusSpaceUnitMapVisualGameTest implements FabricClientGameTest {
    private static final UUID SOURCE_ID = UUID.fromString("00000000-0000-0000-0000-000000000401");
    private static final UUID COMPASS_TARGET_ID = UUID.fromString("00000000-0000-0000-0000-000000000411");
    private static final UUID MAP_TARGET_ID = UUID.fromString("00000000-0000-0000-0000-000000000402");
    private static final UUID MAP_RELAY_ID = UUID.fromString("00000000-0000-0000-0000-000000000403");
    private static final int MAP_ID = 7401;
    private static final int MAP_SCALE_ONE_ID = 7402;
    private static final int MAP_SCALE_ZERO_ID = 7403;

    @Override
    public void runTest(ClientGameTestContext context) {
        selectLanguage(context, "en_us", "Nexus Compass");
        try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
            singleplayer.getConnection().waitForChunksRender();
            context.getInput().resizeWindow(1280, 720);

            context.setScreen(() -> new NexusSpaceUnitMapScreen(managementPayload()));
            context.waitForScreen(NexusSpaceUnitMapScreen.class);
            context.waitFor(client -> ((NexusSpaceUnitMapScreen) client.gui.screen())
                    .managementOnlyPresentationForVisualTest());
            context.waitTicks(2);
            context.takeScreenshot("totem-nexus-management-only-book");
            context.setScreen(() -> null);
            context.waitForScreen(null);

            context.setScreen(() -> new NexusSpaceUnitMapScreen(routePayload(COMPASS_TARGET_ID,
                    new NexusTeleportRouteSummary(true, List.of(), 100, 100, 0, 2, 0, 0, 0, 0.95D, "visual-compass"))));
            context.waitForScreen(NexusSpaceUnitMapScreen.class);
            context.waitFor(client -> ((NexusSpaceUnitMapScreen) client.gui.screen())
                    .compassTeleportPresentationForVisualTest());
            selectRouteFixtureDestination(context);
            context.waitFor(client -> ((NexusSpaceUnitMapScreen) client.gui.screen())
                    .teleportButtonActiveForVisualTest());
            context.waitTicks(2);
            context.takeScreenshot("totem-nexus-compass-teleport-list");
            context.setScreen(() -> null);
            context.waitForScreen(null);

            exerciseRoutePresentations(context);
            exerciseRouteCorrelationScreen(context);

            exerciseRecoveryList(context, "totem-nexus-recovery-teleport-list-en-us");
            exerciseFriendsAndPortablePreview(context, "en_us");

            exerciseLiveDestinationPages(context, singleplayer);
            installMapDetailFixture(context);
            exerciseMapDestinationNavigation(context);
            context.setScreen(() -> new NexusSpaceUnitMapScreen(filledMapPayload()));
            context.waitForScreen(NexusSpaceUnitMapScreen.class);
            context.waitFor(client -> ((NexusSpaceUnitMapScreen) client.gui.screen())
                    .renderedMapLabelsForVisualTest(
                            List.of("Home Nexus", "East Archive", "Unnamed Nexus")));
            context.waitTicks(2);
            context.takeScreenshot("totem-nexus-map-detail-base");
            selectMapDestination(context);
            planDirectMapRoute(context, "map-route-direct-v1");
            context.waitTicks(2);
            context.takeScreenshot("totem-nexus-map-coordinate-teleport");
            applyRelayedMapRoute(context);
            context.waitTicks(2);
            context.takeScreenshot("totem-nexus-map-relayed-path");
            context.setScreen(() -> null);
            context.waitForScreen(null);

            selectLanguage(context, "zh_tw", "Nexus 羅盤");
            context.setScreen(() -> new NexusSpaceUnitMapScreen(routePayload(COMPASS_TARGET_ID,
                    new NexusTeleportRouteSummary(true, List.of(), 100, 100, 0, 2, 0, 0, 0, 0.95D, "visual-compass"))));
            context.waitForScreen(NexusSpaceUnitMapScreen.class);
            context.waitFor(client -> ((NexusSpaceUnitMapScreen) client.gui.screen())
                    .compassTeleportPresentationForVisualTest());
            selectRouteFixtureDestination(context);
            context.waitFor(client -> ((NexusSpaceUnitMapScreen) client.gui.screen())
                    .teleportButtonActiveForVisualTest());
            context.waitTicks(2);
            context.takeScreenshot("totem-nexus-compass-teleport-list-zh-tw");
            context.setScreen(() -> null);
            context.waitForScreen(null);

            exerciseRecoveryList(context, "totem-nexus-recovery-teleport-list-zh-tw");
            exerciseFriendsAndPortablePreview(context, "zh_tw");

            context.setScreen(() -> new NexusSpaceUnitMapScreen(filledMapPayload()));
            context.waitForScreen(NexusSpaceUnitMapScreen.class);
            context.waitFor(client -> ((NexusSpaceUnitMapScreen) client.gui.screen())
                    .renderedMapLabelsForVisualTest(
                            List.of("Home Nexus", "East Archive", "未命名 Nexus")));
            selectMapDestination(context);
            planDirectMapRoute(context, "map-route-direct-zh-v1");
            context.waitTicks(2);
            context.takeScreenshot("totem-nexus-map-coordinate-teleport-zh-tw");
            context.setScreen(() -> null);
            context.waitForScreen(null);

            // A newly surveyed page outside the original 128-block footprint, with no ancestor maps.
            context.runOnClient(client -> {
                var detail = NexusMapItemSavedDataInvoker.totem$createExact(
                        192, 64, (byte)0, false, false, true, Level.OVERWORLD);
                for(int z=0;z<128;z++) for(int x=0;x<128;x++)
                    detail.colors[x+z*128] = ((x/8+z/8)%2==0 ? MapColor.WATER : MapColor.SAND)
                            .getPackedId(MapColor.Brightness.NORMAL);
                client.level.overrideMapData(new MapId(7404), detail);
                NexusMapDetailClientState.setForVisualTest(MAP_ID, List.of(7404));
            });
            context.setScreen(() -> new NexusSpaceUnitMapScreen(filledMapPayload()));
            context.waitForScreen(NexusSpaceUnitMapScreen.class);
            context.runOnClient(client -> {
                var screen = (NexusSpaceUnitMapScreen)client.gui.screen();
                int[] center = screen.mapViewportCenterForVisualTest();
                screen.mouseScrolled(center[0], center[1], 0, 1);
                screen.mouseScrolled(center[0], center[1], 0, 1);
                screen.mouseClicked(new MouseButtonEvent(center[0], center[1], new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false);
                screen.mouseDragged(new MouseButtonEvent(center[0]-192, center[1]-64, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), -192, -64);
                screen.mouseReleased(new MouseButtonEvent(center[0]-192, center[1]-64, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)));
                if(screen.mapViewForVisualTest()[0]!=4) throw new AssertionError("New region without ancestors cannot reach scale zero");
            });
            context.waitTicks(3);
            context.takeScreenshot("totem-nexus-new-outer-region-detail");
            context.setScreen(() -> null);
            context.waitForScreen(null);
            selectLanguage(context, "en_us", "Nexus Compass");
            exerciseMapPointerBounds(context);
            exerciseExpandedDetailAtEveryZoom(context);
        }
    }

    private static void exerciseExpandedDetailAtEveryZoom(ClientGameTestContext context) {
        int originalGuiScale = context.computeOnClient(client -> client.options.guiScale().get());
        try {
            for (int guiScale : new int[]{2, 3}) {
                context.runOnClient(client -> {
                    client.options.guiScale().set(guiScale);
                    var base = NexusMapItemSavedDataInvoker.totem$createExact(
                            0, 0, (byte) 4, false, false, false, Level.OVERWORLD);
                    java.util.Arrays.fill(base.colors, MapColor.GRASS.getPackedId(MapColor.Brightness.NORMAL));
                    client.level.overrideMapData(new MapId(MAP_ID), base);
                    byte[] source=new byte[16384];
                    // A nonuniform nested pattern has a different expected majority at each LOD.
                    for(int z=0;z<128;z++) for(int x=0;x<64;x++) {
                        int a=x&7,b=z&7;
                        MapColor color=a==0&&b==0?MapColor.WATER:a<2&&b<2?MapColor.SAND:a<4&&b<4?MapColor.STONE:MapColor.WOOD;
                        source[x+z*128]=color.getPackedId(MapColor.Brightness.NORMAL);
                    }
                    for(int scale=0;scale<=3;scale++) {
                        int width=128<<scale, left=Math.floorDiv(128,width)*width;
                        var page=NexusMapItemSavedDataInvoker.totem$createExact(left+width/2,width/2,(byte)scale,false,false,true,Level.OVERWORLD);
                        int size=1<<scale;int[] counts=new int[256];
                        for(int z=0;z<128;z+=size) for(int x=0;x<128;x+=size)
                            page.colors[(128+x-left)/size+(z/size)*128]=scale==0?source[x+z*128]:dev.totem.nexus.map.MapResolution.reduce(source,x,z,scale,counts);
                        client.level.overrideMapData(new MapId(7404+scale),page);
                    }
                    NexusMapDetailClientState.setForVisualTest(MAP_ID, List.of(7404,7405,7406,7407));
                });
                for (int zoom : new int[]{1, 2, 4, 8, 16}) {
                    context.setScreen(() -> new NexusSpaceUnitMapScreen(new SpaceUnitMapPayload(
                            SOURCE_ID, "lodestone", "Expanded detail", "minecraft:overworld",
                            0, 64, 0, TeleportInterfaceType.FILLED_MAP, MAP_ID, List.of())));
                    context.waitForScreen(NexusSpaceUnitMapScreen.class);
                    context.runOnClient(client -> {
                        var screen = (NexusSpaceUnitMapScreen) client.gui.screen();
                        int[] center = screen.mapViewportCenterForVisualTest();
                        for (int step = 1; step < zoom; step *= 2)
                            screen.mouseScrolled(center[0], center[1], 0, 1);
                        double pixelsPerBlock = screen.mapViewportForVisualTest()[4] * zoom / 16.0;
                        double dx = -192 * pixelsPerBlock, dy = -64 * pixelsPerBlock;
                        screen.mouseClicked(new MouseButtonEvent(center[0], center[1],
                                new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false);
                        screen.mouseDragged(new MouseButtonEvent(center[0] + dx, center[1] + dy,
                                new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), dx, dy);
                        screen.mouseReleased(new MouseButtonEvent(center[0] + dx, center[1] + dy,
                                new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)));
                        if (screen.mapViewForVisualTest()[0] != zoom)
                            throw new AssertionError("Expanded map zoom mismatch");
                    });
                    assertExpandedDetailPixels(context, "owner", guiScale, zoom);
                    context.setScreen(() -> null);
                }
            }
        } finally {
            context.setScreen(() -> null);
            context.runOnClient(client -> client.options.guiScale().set(originalGuiScale));
        }
    }

    private static void assertExpandedDetailPixels(ClientGameTestContext context, String mode, int guiScale, int zoom) {
        int desired=dev.totem.nexus.map.MapResolution.selectedScale(4,zoom);
        context.waitFor(client -> {
            var rendered=((NexusMapDetailVisualTestAccess)client.gui.screen()).totem$detailLayersRenderedForVisualTest();
            if(zoom==1) return rendered.isEmpty();
            for(int s=0;s<desired;s++) if(rendered.contains(7404+s)) return false;
            return rendered.contains(7404+desired);
        },100);
        context.waitTicks(2);
        int[] pixels = context.computeOnClient(client -> {
            var screen = (NexusSpaceUnitMapScreen) client.gui.screen();
            int[] viewport = screen.mapViewportForVisualTest(), view = screen.mapViewForVisualTest();
            int scale = viewport[4] * view[0], size = 128 * scale;
            double centerX = viewport[0] + (viewport[2] - size) / 2 + view[1] + size / 2.0;
            double centerY = viewport[1] + (viewport[3] - size) / 2 + view[2] + size / 2.0;
            double nativeScale = client.getWindow().getGuiScale();
            // Interior of the known and unknown halves, away from decorations and edges.
            double half=(1<<desired)/2.0;
            return new int[]{(int) ((centerX + (160+half) * scale / 16.0) * nativeScale),
                    (int) ((centerX + (224+half) * scale / 16.0) * nativeScale),
                    (int) ((centerY + (96+half) * scale / 16.0) * nativeScale)};
        });
        var path = context.takeScreenshot("nexus-expanded-detail-" + mode + "-gui-" + guiScale + "-zoom-" + zoom);
        try {
            var image = javax.imageio.ImageIO.read(path.toFile());
            int known = image.getRGB(pixels[0], pixels[2]) & 0xffffff;
            int unknown = image.getRGB(pixels[1], pixels[2]) & 0xffffff;
            MapColor expected=switch(desired) {case 0->MapColor.WATER;case 1->MapColor.SAND;case 2->MapColor.STONE;case 3->MapColor.WOOD;default->MapColor.GRASS;};
            int water = expected.calculateARGBColor(MapColor.Brightness.NORMAL) & 0xffffff;
            int grass = MapColor.GRASS.calculateARGBColor(MapColor.Brightness.NORMAL) & 0xffffff;
            if (known != water || unknown != grass)
                throw new AssertionError("Expanded " + mode + " zoom " + zoom + " pixels: known="
                        + Integer.toHexString(known) + " expected=" + Integer.toHexString(water)
                        + " fallback=" + Integer.toHexString(unknown) + " expected=" + Integer.toHexString(grass));
        } catch (java.io.IOException error) { throw new AssertionError("Cannot inspect native screenshot", error); }
    }

    private static void exerciseLiveDestinationPages(ClientGameTestContext context, TestSingleplayerContext world) {
        world.getServer().runOnServer(server -> {
            var player = server.getPlayerList().getPlayers().getFirst();
            var level = player.level();
            var anchor = new net.minecraft.core.BlockPos(64, 70, 64);
            var units = dev.totem.nexus.space.NexusSpaceUnitSavedData.loadCanonical(server.overworld().getDataStorage());
            var discovery = dev.totem.nexus.space.NexusSpaceDiscoverySavedData.loadCanonical(server.overworld().getDataStorage());
            for (int i = 1; i <= 130; i++) {
                UUID id = new UUID(0, i);
                var pos = anchor.offset((i - 1) % 13, 0, (i - 1) / 13);
                level.setBlockAndUpdate(pos, net.minecraft.world.level.block.Blocks.LODESTONE.defaultBlockState());
                units.put(new dev.totem.nexus.space.NexusSpaceUnitRecord(id, dev.totem.nexus.space.SpaceUnitType.LODESTONE,
                        level.dimension(), pos, player.getUUID(), "Destination " + i,
                        dev.totem.nexus.space.SpaceUnitVisibility.PRIVATE, dev.totem.nexus.space.SpaceUnitStatus.ACTIVE,
                        java.util.Set.of(), java.util.Set.of(), dev.totem.nexus.space.SpaceStructureSnapshot.EMPTY, 1, 1));
                discovery.markDiscovered(player.getUUID(), id);
            }
            var mapId = level.getFreeMapId();
            var data = NexusMapItemSavedDataInvoker.totem$createExact(64, 64, (byte)0, false, false, true, level.dimension());
            level.setMapData(mapId, data);
            dev.totem.nexus.space.NexusMapBindingSavedData.loadCanonical(server.overworld().getDataStorage())
                    .bind(mapId, new UUID(0,1), net.minecraft.core.GlobalPos.of(level.dimension(), anchor), data);
            var map = new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.FILLED_MAP);
            map.set(net.minecraft.core.component.DataComponents.MAP_ID, mapId);
            dev.totem.nexus.space.NexusInterfaceBinding.write(map, level, anchor, new UUID(0,1));
            java.util.Arrays.fill(data.colors, MapColor.GRASS.getPackedId(MapColor.Brightness.NORMAL));
            player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, map);
            player.getAbilities().instabuild = true;
            dev.totem.nexus.space.NexusSpaceUnitAuthority.sendSpaceUnitMap(player);
        });
        context.waitForScreen(NexusSpaceUnitMapScreen.class);
        context.waitFor(client -> ((NexusSpaceUnitMapScreen)client.gui.screen()).destinationPageReadyForTest(), 400);
        var firstMap = context.computeOnClient(client -> ((NexusSpaceUnitMapScreen)client.gui.screen()).observerPayload());
        context.runOnClient(client -> {
            var screen = (NexusSpaceUnitMapScreen)client.gui.screen();
            if (screen.observerPayload().entries().size() != 128) throw new AssertionError("Initial live page not128");
        });
        context.getInput().pressKey(InputConstants.KEY_PAGEDOWN);
        context.waitFor(client -> {
            var screen = (NexusSpaceUnitMapScreen)client.gui.screen();
            return screen.destinationPageReadyForTest() && screen.observerPayload().entries().size() == 2
                    && screen.observerPayload().entries().stream().anyMatch(e -> e.id().equals(new UUID(0,130)));
        }, 400);
        context.runOnClient(client -> ((NexusSpaceUnitMapScreen)client.gui.screen()).setFocused(null));
        context.getInput().pressKey(InputConstants.KEY_DOWN);
        context.runOnClient(client -> {
            var screen = (NexusSpaceUnitMapScreen)client.gui.screen();
            if (!screen.selectedUnitIdForVisualTest().equals(new UUID(0,130)) || !screen.mapOnlyTeleportPresentationForVisualTest())
                throw new AssertionError("Could not select destination130 on map");
            // A response for an unrelated request must not replace this page.
            screen.applyDestinationPage(new dev.totem.nexus.network.MapDestinationPagePayload(UUID.randomUUID(), null, null, firstMap));
            if (!screen.selectedUnitIdForVisualTest().equals(new UUID(0,130))) throw new AssertionError("Stale response changed selection");
        });
        context.takeScreenshot("nexus-live-page-two-en");
        selectLanguage(context, "zh_tw", "Nexus 羅盤");
        context.takeScreenshot("nexus-live-page-two-zh");
        selectLanguage(context, "en_us", "Nexus Compass");
        context.getInput().pressKey(InputConstants.KEY_HOME);
        context.waitFor(client -> ((NexusSpaceUnitMapScreen)client.gui.screen()).destinationPageReadyForTest()
                && ((NexusSpaceUnitMapScreen)client.gui.screen()).observerPayload().entries().size() == 128, 400);
        context.setScreen(() -> null);
        world.getServer().runOnServer(server -> server.getPlayerList().getPlayers().getFirst()
                .setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, net.minecraft.world.item.ItemStack.EMPTY));
    }

    private static void exerciseMapDestinationNavigation(ClientGameTestContext context) {
        UUID bottom = new UUID(0, 900);
        context.setScreen(() -> new NexusSpaceUnitMapScreen(new SpaceUnitMapPayload(SOURCE_ID, "lodestone", "Home Nexus",
                "minecraft:overworld", 0,64,0,TeleportInterfaceType.FILLED_MAP,MAP_ID,
                List.of(entry(bottom,"South Archive",0,10000,"message.totem.space_unit.interface_bonus.filled_map.inactive",true)))));
        context.waitForScreen(NexusSpaceUnitMapScreen.class);
        context.runOnClient(client -> {
            var screen=(NexusSpaceUnitMapScreen)client.gui.screen();
            var point=screen.mapEntryCenterForVisualTest(bottom);
            if (point.length != 2 || point[1]+6 >= screen.navigationHintTop()-2)
                throw new AssertionError("Bottom marker overlaps paging/navigation hints");
        });
        context.takeScreenshot("nexus-map-bottom-page-hint");
        UUID outer = UUID.fromString("00000000-0000-0000-0000-000000000421");
        UUID overlap = UUID.fromString("00000000-0000-0000-0000-000000000422");
        UUID nether = UUID.fromString("00000000-0000-0000-0000-000000000423");
        var entries = new ArrayList<>(filledMapPayload().entries());
        entries.add(entry(outer,"Far Archive",5000,1000,"message.totem.space_unit.interface_bonus.filled_map.inactive",true));
        entries.add(entry(overlap,"Far Quarry",10000,2000,"message.totem.space_unit.interface_bonus.filled_map.inactive",true));
        entries.add(entry(nether,"Nether Archive",-10000,20000,"minecraft:the_nether",
                "message.totem.space_unit.interface_bonus.filled_map.inactive",true));
        var payload = new SpaceUnitMapPayload(SOURCE_ID,"lodestone","Home Nexus","minecraft:overworld",0,64,0,
                TeleportInterfaceType.FILLED_MAP,MAP_ID,entries);
        context.setScreen(() -> new NexusSpaceUnitMapScreen(payload));
        context.waitForScreen(NexusSpaceUnitMapScreen.class);
        context.runOnClient(client -> {
            var screen=(NexusSpaceUnitMapScreen)client.gui.screen();
            ClientPacketProbe.reset();
            var a=screen.mapEntryCenterForVisualTest(outer); var b=screen.mapEntryCenterForVisualTest(overlap);
            if(a.length!=2 || b.length!=2 || Math.abs(a[0]-b[0])>3 || Math.abs(a[1]-b[1])>3)
                throw new AssertionError("Off-map destinations were lost or not clustered at the edge");
            for(UUID expected:List.of(outer,overlap,outer)) {
                var click=new MouseButtonEvent(a[0],a[1],new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT,0));
                screen.mouseClicked(click,false);screen.mouseReleased(click);
                if(!expected.equals(screen.selectedUnitIdForVisualTest())) throw new AssertionError("Overlapping edge click did not cycle destinations");
            }
            screen.setFocused(null);
            var reached=new java.util.HashSet<UUID>();
            for(int i=0;i<entries.size();i++) {
                screen.keyPressed(new KeyEvent(InputConstants.KEY_DOWN, 0, 0, false)); reached.add(screen.selectedUnitIdForVisualTest());
            }
            if(reached.size()!=entries.size() || !screen.mapOnlyTeleportPresentationForVisualTest())
                throw new AssertionError("Map-only keyboard cycle could not reach every authorized destination");
            var point=screen.mapEntryCenterForVisualTest(nether);
            if(screen.children().stream().anyMatch(child -> child instanceof net.minecraft.client.gui.components.AbstractWidget widget
                    && widget.isVisible() && widget.active && widget.isMouseOver(point[0],point[1])))
                throw new AssertionError("Dimension marker overlaps an interactive control");
            var click=new MouseButtonEvent(point[0],point[1],new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT,0));
            screen.mouseClicked(click,false);screen.mouseReleased(click);
            if(!nether.equals(screen.selectedUnitIdForVisualTest()))
                throw new AssertionError("Dimension marker could not select cross-dimension quote");
            screen.applyPayload(payload);
            if(!nether.equals(screen.selectedUnitIdForVisualTest()))
                throw new AssertionError("Server refresh discarded cross-dimension selection");
            screen.applyPayload(new SpaceUnitMapPayload(SOURCE_ID,"lodestone","Home Nexus","minecraft:overworld",0,64,0,
                    TeleportInterfaceType.FILLED_MAP,MAP_ID,entries.stream().filter(value -> !value.id().equals(nether)).toList()));
            if(!SOURCE_ID.equals(screen.selectedUnitIdForVisualTest())) throw new AssertionError("Removed destination did not fall back safely");
            screen.applyPayload(payload);
            screen.mouseClicked(click,false);screen.mouseReleased(click);

        });
        context.waitFor(client -> ((NexusSpaceUnitMapScreen)client.gui.screen()).autoRouteButtonActiveForVisualTest());
        context.getInput().pressKey(InputConstants.KEY_DOWN);
        context.runOnClient(client -> {
            var screen=(NexusSpaceUnitMapScreen)client.gui.screen();
            if(!SOURCE_ID.equals(screen.selectedUnitIdForVisualTest()))
                throw new AssertionError("Real direction-key input did not cycle to source");
        });
        context.getInput().pressKey(InputConstants.KEY_EQUALS);
        context.getInput().pressKey(InputConstants.KEY_EQUALS);
        context.getInput().holdShift();
        // Fabric 6.0.7 pressKey always supplies modifiers=0, even while holdShift is active.
        // Send the native event through KeyboardHandler with the actual Shift modifier.
        context.runOnClient(client -> {
            var keyboard=(net.fabricmc.fabric.mixin.client.gametest.input.KeyboardHandlerAccessor)(Object)client.keyboardHandler;
            var event=new KeyEvent(InputConstants.KEY_DOWN, 0, InputConstants.MOD_SHIFT, false);
            keyboard.invokeKeyPress(client.getWindow().handle(),InputConstants.PRESS,event);
            keyboard.invokeKeyPress(client.getWindow().handle(),InputConstants.RELEASE,event);
        });
        context.getInput().releaseShift();
        context.runOnClient(client -> {
            var view=((NexusSpaceUnitMapScreen)client.gui.screen()).mapViewForVisualTest();
            if(view[0]!=4 || view[2]>=0) throw new AssertionError("Real zoom/Shift-direction input did not pan map: view="+java.util.Arrays.toString(view)
                    +" viewport="+java.util.Arrays.toString(((NexusSpaceUnitMapScreen)client.gui.screen()).mapViewportForVisualTest())
                    +" ancestors="+NexusMapDetailClientState.ancestorMapIds(MAP_ID));
        });
        context.getInput().pressKey(InputConstants.KEY_UP);
        context.runOnClient(client -> {
            if(!nether.equals(((NexusSpaceUnitMapScreen)client.gui.screen()).selectedUnitIdForVisualTest())
                    || ClientPacketProbe.teleportSends()!=0) throw new AssertionError("Navigation sent teleport or lost dimension selection");
        });
        context.waitTicks(3);context.takeScreenshot("nexus-map-edge-and-dimension-navigation");
        context.setScreen(() -> null);context.waitForScreen(null);
    }

    private static void installMapDetailFixture(ClientGameTestContext context) {
        context.runOnClient(client -> {
            MapItemSavedData coarse = NexusMapItemSavedDataInvoker.totem$createExact(
                    0, 0, (byte) 2, false, false, false, Level.OVERWORLD);
            MapItemSavedData middle = NexusMapItemSavedDataInvoker.totem$createExact(
                    0, 0, (byte) 1, false, false, false, Level.OVERWORLD);
            MapItemSavedData finest = NexusMapItemSavedDataInvoker.totem$createExact(
                    0, 0, (byte) 0, false, false, false, Level.OVERWORLD);
            fillVanillaMapColors(coarse, 0);
            fillVanillaMapColors(middle, 1);
            fillVanillaMapColors(finest, 2);
            client.level.overrideMapData(new MapId(MAP_ID), coarse);
            client.level.overrideMapData(new MapId(MAP_SCALE_ONE_ID), middle);
            client.level.overrideMapData(new MapId(MAP_SCALE_ZERO_ID), finest);
            NexusMapDetailClientState.setForVisualTest(
                    MAP_ID, List.of(MAP_SCALE_ZERO_ID, MAP_SCALE_ONE_ID));
        });
    }

    private static void selectCompassDestination(ClientGameTestContext context) {
        context.runOnClient(client -> {
            NexusSpaceUnitMapScreen screen = (NexusSpaceUnitMapScreen) client.gui.screen();
            screen.setFocused(null);
            for (int attempt = 0; attempt < 20
                    && !COMPASS_TARGET_ID.equals(screen.selectedUnitIdForVisualTest()); attempt++) {
                if (!screen.keyPressed(new KeyEvent(InputConstants.KEY_DOWN, 0, 0, false))) {
                    throw new AssertionError("Compass destination keyboard selection was not consumed");
                }
            }
            if (!COMPASS_TARGET_ID.equals(screen.selectedUnitIdForVisualTest())) {
                throw new AssertionError("Compass keyboard navigation did not reach the expected destination");
            }
        });
    }

    private static void selectMapDestination(ClientGameTestContext context) {
        context.runOnClient(client -> {
            NexusSpaceUnitMapScreen screen = (NexusSpaceUnitMapScreen) client.gui.screen();
            if (!screen.mapOnlyTeleportPresentationForVisualTest()) {
                throw new AssertionError("Nexus map rendered a destination list");
            }
            if (!SOURCE_ID.equals(screen.selectedUnitIdForVisualTest())) {
                throw new AssertionError("Nexus map did not begin with its source selected");
            }

            int[] center = screen.mapViewportCenterForVisualTest();
            int[] viewport = screen.mapViewportForVisualTest();
            int firstAnchorX = center[0];
            int limitYAt2x = Math.max(0, (128 * viewport[4] * 2 - (viewport[3] - 2)) / 2);
            int firstAnchorY = center[1] - Math.min(16, limitYAt2x / 2);
            double[] beforeZoom = screen.mapPixelAtForVisualTest(firstAnchorX, firstAnchorY);
            if (!screen.mouseScrolled(firstAnchorX, firstAnchorY, 0.0D, 1.0D)
                    || screen.mapViewForVisualTest()[0] != 2) {
                throw new AssertionError("Nexus map mouse wheel did not reveal scale-1 detail at 2x");
            }
            double[] at2x = screen.mapPixelAtForVisualTest(firstAnchorX, firstAnchorY);
            assertMapAnchorStable(beforeZoom, at2x, viewport[4] * 2);

            int limitAt4x = Math.max(0, (128 * viewport[4] * 4 - (viewport[2] - 2)) / 2);
            int secondAnchorX = center[0] + Math.min(32, limitAt4x / 2);
            int secondAnchorY = center[1] - 16;
            double[] before4x = screen.mapPixelAtForVisualTest(secondAnchorX, secondAnchorY);
            if (!screen.mouseScrolled(secondAnchorX, secondAnchorY, 0.0D, 1.0D)
                    || screen.mapViewForVisualTest()[0] != 4) {
                throw new AssertionError("Nexus map mouse wheel did not reveal scale-0 detail at 4x");
            }
            double[] at4x = screen.mapPixelAtForVisualTest(secondAnchorX, secondAnchorY);
            assertMapAnchorStable(before4x, at4x, viewport[4] * 4);

            if (!screen.mouseScrolled(secondAnchorX, secondAnchorY, 0.0D, 1.0D)
                    || screen.mapViewForVisualTest()[0] != 4) {
                throw new AssertionError("Nexus map zoom exceeded its finest proven scale-0 detail");
            }

            int[] point = screen.mapEntryCenterForVisualTest(MAP_TARGET_ID);
            if (point.length != 2) {
                throw new AssertionError("Nexus map target marker was unavailable after zoom");
            }
            int[] beforeDrag = screen.mapViewForVisualTest();
            if (!screen.mouseClicked(new MouseButtonEvent(
                    point[0], point[1], new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false)
                    || !screen.mouseDragged(new MouseButtonEvent(
                    point[0], point[1] - 28, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), 0.0D, -28.0D)
                    || !screen.mouseReleased(new MouseButtonEvent(
                    point[0], point[1] - 28, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)))) {
                throw new AssertionError("Nexus map left-drag gesture was not consumed");
            }
            int[] afterDrag = screen.mapViewForVisualTest();
            if (afterDrag[0] != 4
                    || (afterDrag[1] == beforeDrag[1] && afterDrag[2] == beforeDrag[2])) {
                throw new AssertionError("Nexus map left-drag did not preserve zoom and update pan");
            }
            if (!SOURCE_ID.equals(screen.selectedUnitIdForVisualTest())) {
                throw new AssertionError("Dragging from an unselected Nexus marker incorrectly selected it");
            }
            if (!screen.keyPressed(new KeyEvent(InputConstants.KEY_DOWN, 0, 0, false))) {
                throw new AssertionError("Nexus map keyboard destination cycling was not consumed");
            }
            if (screen.autoRouteButtonActiveForVisualTest()) {
                throw new AssertionError("Keyboard selection incorrectly became the Auto Route target");
            }

            point = screen.mapEntryCenterForVisualTest(MAP_TARGET_ID);
            if (point.length != 2 || !screen.mouseClicked(new MouseButtonEvent(
                    point[0], point[1], new MouseButtonInfo(InputConstants.MOUSE_BUTTON_RIGHT, 0)), false)) {
                throw new AssertionError("Nexus map right click was not consumed for favorite toggling");
            }
            if (screen.autoRouteButtonActiveForVisualTest()) {
                throw new AssertionError("Right click incorrectly became the Auto Route target");
            }
            if (point.length != 2 || !screen.mouseClicked(new MouseButtonEvent(
                    point[0], point[1], new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false)) {
                throw new AssertionError("Nexus map left click was not consumed for destination selection");
            }
            if (!screen.mouseReleased(new MouseButtonEvent(
                    point[0], point[1], new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)))) {
                throw new AssertionError("Nexus map destination left click was not released");
            }
            if (!MAP_TARGET_ID.equals(screen.selectedUnitIdForVisualTest())) {
                throw new AssertionError("Nexus map left click selected a different destination");
            }
        });
        context.waitFor(client -> {
            var screen = (NexusSpaceUnitMapScreen) client.gui.screen();
            return screen.autoRouteButtonActiveForVisualTest() && !screen.teleportButtonActiveForVisualTest();
        });
        context.runOnClient(client -> {
            var screen = (NexusSpaceUnitMapScreen) client.gui.screen();
            int[] point = screen.teleportButtonCenterForVisualTest();
            ClientPacketProbe.reset();
            var click = new MouseButtonEvent(point[0], point[1], new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
            screen.mouseClicked(click, false);
            screen.mouseReleased(click);
            if (ClientPacketProbe.teleportSends() != 0 || ClientPacketProbe.routeAcceptance() != null)
                throw new AssertionError("Unplanned route sent a teleport or acceptance packet");
        });
    }

    private static void planDirectMapRoute(ClientGameTestContext context, String fingerprint) {
        context.runOnClient(client -> {
            var screen = (NexusSpaceUnitMapScreen) client.gui.screen();
            int[] button = screen.autoRouteButtonCenterForVisualTest();
            if (button.length != 2 || !screen.autoRouteButtonActiveForVisualTest()) {
                throw new AssertionError("Auto Route was not actionable for the last clicked map target");
            }
            ClientPacketProbe.reset();
            var click = new MouseButtonEvent(
                    button[0], button[1], new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
            screen.mouseClicked(click, false);
            screen.mouseReleased(click);
            if (ClientPacketProbe.sends() != 1) {
                throw new AssertionError("Auto Route did not send exactly one route request");
            }
        });
        context.waitFor(client -> ((NexusSpaceUnitMapScreen) client.gui.screen())
                .autoRouteButtonActiveForVisualTest());
        context.runOnClient(client -> {
            var screen = (NexusSpaceUnitMapScreen) client.gui.screen();
            screen.applyRoutePayload(new NexusTeleportRoutePayload(
                    "lodestone", SOURCE_ID, MAP_TARGET_ID,
                    new NexusTeleportRouteSummary(
                            true, List.of(), 100, 100, 0, 2, 0, 0, 0, 0.95D, fingerprint)));
        });
        context.waitFor(client -> {
            var screen = (NexusSpaceUnitMapScreen) client.gui.screen();
            var path = screen.routePathForVisualTest();
            return screen.teleportButtonActiveForVisualTest()
                    && path != null && path.edges().size() == 1 && !path.partial();
        });
    }

    private static void applyRelayedMapRoute(ClientGameTestContext context) {
        context.runOnClient(client -> {
            var screen = (NexusSpaceUnitMapScreen) client.gui.screen();
            screen.applyRoutePayload(new NexusTeleportRoutePayload(
                    "lodestone", SOURCE_ID, MAP_TARGET_ID,
                    new NexusTeleportRouteSummary(
                            true,
                            List.of(new NexusTeleportRouteSummary.Relay(MAP_RELAY_ID, "Canal Relay")),
                            180, 120, 20, 4, 0, 4, 2, 0.90D, "map-route-relayed-v1")));
            var path = screen.routePathForVisualTest();
            if (path == null || path.edges().size() != 2 || path.partial()) {
                throw new AssertionError("Relayed route was not projected in server order");
            }
        });
    }

    private static void assertMapAnchorStable(double[] before, double[] after, int pixelScale) {
        // Integer pan rounding permits at most half a screen pixel, not an
        // arbitrary map-pixel tolerance that gets looser at higher zoom.
        double tolerance = 0.5D / pixelScale + 1.0e-9D;
        if (before.length != 2 || after.length != 2
                || Math.abs(before[0] - after[0]) > tolerance
                || Math.abs(before[1] - after[1]) > tolerance) {
            throw new AssertionError("Nexus map cursor anchor drifted at pixel scale " + pixelScale
                    + ": " + java.util.Arrays.toString(before) + " -> " + java.util.Arrays.toString(after));
        }
    }

    private static void exerciseMapPointerBounds(ClientGameTestContext context) {
        int previousScale = context.computeOnClient(client -> client.options.guiScale().get());
        try {
            for (int guiScale : new int[]{2, 3}) {
                context.runOnClient(client -> client.options.guiScale().set(guiScale));
                context.setScreen(() -> new NexusSpaceUnitMapScreen(filledMapPayload()));
                context.waitForScreen(NexusSpaceUnitMapScreen.class);
                context.runOnClient(client -> {
                    var screen = (NexusSpaceUnitMapScreen) client.gui.screen();
                    int[] viewport = screen.mapViewportForVisualTest();
                    var controls = screen.children().stream().filter(child -> child instanceof Button)
                            .map(child -> (Button) child)
                            .filter(button -> button.isVisible() && button.active
                                    && button.getY() >= viewport[1]
                                    && button.getY() < viewport[1] + viewport[3])
                            .toList();
                    if (controls.size() != 2) throw new AssertionError("Expected favorite and visibility map controls");
                    for (Button button : controls) {
                        int x = button.getX() + button.getWidth() / 2;
                        int y = button.getY() + button.getHeight() / 2;
                        ClientPacketProbe.reset();
                        if (!screen.mouseClicked(new MouseButtonEvent(x, y, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false)
                                || ClientPacketProbe.sends() != 1) {
                            throw new AssertionError("Actionable map button did not receive its click: " + button.getMessage());
                        }
                        int[] before = screen.mapViewForVisualTest();
                        screen.mouseDragged(new MouseButtonEvent(x + 20, y + 20, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), 20, 20);
                        screen.mouseReleased(new MouseButtonEvent(x + 20, y + 20, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)));
                        if (!java.util.Arrays.equals(before, screen.mapViewForVisualTest())) {
                            throw new AssertionError("Button click incorrectly started map panning");
                        }
                    }
                });
                selectMapDestination(context);
                context.waitTicks(2);
                context.takeScreenshot("nexus-pointer-interior-scale-" + guiScale);
                for (int sign : new int[]{-1, 1}) {
                    context.setScreen(() -> new NexusSpaceUnitMapScreen(filledMapPayload()));
                    context.waitForScreen(NexusSpaceUnitMapScreen.class);
                    context.runOnClient(client -> {
                        var screen = (NexusSpaceUnitMapScreen) client.gui.screen();
                        int[] center = screen.mapViewportCenterForVisualTest();
                        int[] v = screen.mapViewportForVisualTest();
                        screen.mouseScrolled(center[0], center[1], 0, 1);
                        screen.mouseScrolled(center[0], center[1], 0, 1);
                        screen.mouseClicked(new MouseButtonEvent(center[0], center[1], new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false);
                        screen.mouseDragged(new MouseButtonEvent(center[0], center[1], new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), sign * 100000, sign * 100000);
                        screen.mouseReleased(new MouseButtonEvent(center[0], center[1], new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)));
                        double x = center[0] + sign * (v[2] / 2 - 5);
                        double y = center[1] + sign * (v[3] / 2 - 5);
                        for (int expectedZoom : new int[]{2, 1}) {
                            screen.mouseScrolled(x, y, 0, -1);
                            int[] view = screen.mapViewForVisualTest();
                            int size = 128 * v[4] * expectedZoom;
                            int limitX = Math.max(0, (size - (v[2] - 2)) / 2);
                            int limitY = Math.max(0, (size - (v[3] - 2)) / 2);
                            if (view[0] != expectedZoom || view[1] != sign * limitX || view[2] != sign * limitY) {
                                throw new AssertionError("Zoom must clamp exactly to pan bounds: " + java.util.Arrays.toString(view));
                            }
                        }
                    });
                }
            }
        } finally {
            context.setScreen(() -> null);
            context.runOnClient(client -> client.options.guiScale().set(previousScale));
        }
    }

    private static void selectLanguage(ClientGameTestContext context, String language, String expectedCompassTitle) {
        AtomicReference<CompletableFuture<Void>> reload = new AtomicReference<>();
        context.runOnClient(client -> {
            client.options.languageCode = language;
            client.getLanguageManager().setSelected(language);
            reload.set(client.reloadResourcePacks());
        });
        context.waitFor(client -> reload.get() != null && reload.get().isDone());
        context.waitFor(client -> client.gui.overlay() == null);
        context.runOnClient(client -> {
            String title = I18n.get("container.totem.space_unit.compass");
            if (!expectedCompassTitle.equals(title)) {
                throw new AssertionError(language + " Nexus compass resources were not loaded: " + title);
            }
        });
    }

    private static void exerciseFriendsAndPortablePreview(ClientGameTestContext context, String language) {
        for (int scale : new int[]{2, 3}) {
            context.runOnClient(client -> client.options.guiScale().set(scale));
            context.setScreen(() -> new NexusSpaceUnitMapScreen(withVisualRoute(friendPayload())));
            context.waitForScreen(NexusSpaceUnitMapScreen.class);
            selectRouteFixtureDestination(context);
            context.waitFor(client -> ((NexusSpaceUnitMapScreen) client.gui.screen()).teleportButtonActiveForVisualTest());
            context.waitTicks(2);
            context.takeScreenshot("nexus-friend-target-" + language + "-scale-" + scale);
            context.setScreen(() -> new NexusSpaceUnitMapScreen(friendPayload()));
            context.runOnClient(client -> {
                var screen = (NexusSpaceUnitMapScreen) client.gui.screen();
                screen.setFocused(null);
                for (int i = 0; i < 4 && !SOURCE_ID.equals(screen.selectedUnitIdForVisualTest()); i++)
                    screen.keyPressed(new KeyEvent(InputConstants.KEY_DOWN, 0, 0, false));
                screen.showMaterialDiagnosticsForVisualTest();
            });
            context.waitFor(client -> ((NexusSpaceUnitMapScreen) client.gui.screen()).arrayPreviewButtonsActiveForVisualTest());
            context.waitTicks(2);
            context.takeScreenshot("nexus-player-source-array-preview-" + language + "-scale-" + scale);
            context.setScreen(() -> null);
        }
    }

    static SpaceUnitMapPayload friendPayload() {
        var friend = new SpaceUnitMapPayload.Entry(
                COMPASS_TARGET_ID, "player", "Online Friend", "friends", true, "minecraft:overworld", 32, 72, 32,
                .6, 0, 64, 2, 2, 2, 0, 0, 20, 0, 0, 40, 40, 4, 4, 0, 0, 0,
                false, "message.totem.space_unit.interface_bonus.compass", false, false, false, 0, 0, true, "");
        return new SpaceUnitMapPayload(UUID.fromString("00000000-0000-0000-0000-000000000488"),
                "player", "Player", "minecraft:overworld", 1, 65, 1,
                TeleportInterfaceType.COMPASS, SpaceUnitMapPayload.NO_MAP_ID,
                List.of(entry(SOURCE_ID, "Home Nexus", 0, 0, "message.totem.space_unit.interface_bonus.compass", true), friend));
    }

    private static SpaceUnitMapPayload managementPayload() {
        return new SpaceUnitMapPayload(
                SOURCE_ID, "lodestone", "Home Nexus", "minecraft:overworld", 0, 64, 0,
                TeleportInterfaceType.BOOK, SpaceUnitMapPayload.NO_MAP_ID,
                List.of(
                        entry(SOURCE_ID, "Home Nexus", 0, 0,
                                "message.totem.space_unit.interface_bonus.book.active", false),
                        entry(UUID.fromString("00000000-0000-0000-0000-000000000499"),
                                "Hidden Remote Nexus", 24, 24,
                                "message.totem.space_unit.interface_bonus.book.active", true)));
    }

    private static void exerciseRecoveryList(ClientGameTestContext context, String screenshot) {
        context.setScreen(() -> new NexusSpaceUnitMapScreen(withVisualRoute(compassPayload(TeleportInterfaceType.RECOVERY_COMPASS))));
        context.waitForScreen(NexusSpaceUnitMapScreen.class);
        context.waitFor(client -> ((NexusSpaceUnitMapScreen) client.gui.screen()).compassTeleportPresentationForVisualTest());
        selectRouteFixtureDestination(context);
        context.waitFor(client -> ((NexusSpaceUnitMapScreen) client.gui.screen()).teleportButtonActiveForVisualTest());
        context.waitTicks(2);
        context.takeScreenshot(screenshot);
        context.setScreen(() -> null);
        context.waitForScreen(null);
    }

    private static void exerciseRouteCorrelationScreen(ClientGameTestContext context) {
        context.setScreen(() -> new NexusSpaceUnitMapScreen(compassPayload()));
        context.waitForScreen(NexusSpaceUnitMapScreen.class);
        context.runOnClient(client -> {
            var screen = (NexusSpaceUnitMapScreen) client.gui.screen();
            if (screen.isPauseScreen()) throw new AssertionError("Compass screen pauses the integrated server");
            try {
                var selection = NexusSpaceUnitMapScreen.class.getDeclaredMethod("setSelectedUnitId", UUID.class);
                var filter = NexusSpaceUnitMapScreen.class.getDeclaredMethod("syncSelectionWithFilters");
                var query = NexusSpaceUnitMapScreen.class.getDeclaredField("searchQuery");
                var pending = NexusSpaceUnitMapScreen.class.getDeclaredField("pendingRouteTarget");
                var guardField = NexusSpaceUnitMapScreen.class.getDeclaredField("routeReplyGuard");
                selection.setAccessible(true); filter.setAccessible(true); query.setAccessible(true);
                pending.setAccessible(true); guardField.setAccessible(true);
                var guard = (dev.totem.nexus.network.NexusRouteReplyGuard) guardField.get(screen);
                UUID old = UUID.randomUUID(), fresh = UUID.randomUUID();
                selection.invoke(screen, COMPASS_TARGET_ID);
                pending.set(screen, COMPASS_TARGET_ID); guard.begin(old, COMPASS_TARGET_ID);
                query.set(screen, "Home Nexus"); filter.invoke(screen);
                if (COMPASS_TARGET_ID.equals(screen.selectedUnitIdForVisualTest())) throw new AssertionError("Filter did not change selection");
                query.set(screen, ""); filter.invoke(screen); selection.invoke(screen, COMPASS_TARGET_ID);
                var available = new NexusTeleportRouteSummary(true, List.of(), 100, 90, 0, 2, 0, 0, 0, 0.9D, "current");
                screen.applyRoutePayloadV2(new dev.totem.nexus.network.NexusTeleportRouteV2Payload(old, "lodestone", SOURCE_ID, COMPASS_TARGET_ID, available));
                if (!screen.observerPayload().routes().isEmpty()) throw new AssertionError("A→B→A accepted an old route");
                pending.set(screen, COMPASS_TARGET_ID); guard.begin(fresh, COMPASS_TARGET_ID);
                screen.applyRoutePayloadV2(new dev.totem.nexus.network.NexusTeleportRouteV2Payload(fresh, "lodestone", UUID.randomUUID(), COMPASS_TARGET_ID, available));
                screen.applyRoutePayloadV2(new dev.totem.nexus.network.NexusTeleportRouteV2Payload(fresh, "lodestone", SOURCE_ID, SOURCE_ID, available));
                if (!screen.observerPayload().routes().isEmpty()) throw new AssertionError("Wrong source or target changed route");
                screen.applyRoutePayloadV2(new dev.totem.nexus.network.NexusTeleportRouteV2Payload(fresh, "lodestone", SOURCE_ID, COMPASS_TARGET_ID, available));
                if (screen.observerPayload().routes().size() != 1) throw new AssertionError("Matching route was rejected");
                screen.applyRoutePayloadV2(new dev.totem.nexus.network.NexusTeleportRouteV2Payload(fresh, "lodestone", SOURCE_ID, COMPASS_TARGET_ID, NexusTeleportRouteSummary.UNAVAILABLE));
                if (screen.observerPayload().routes().size() != 1) throw new AssertionError("Replay changed route");
                var awaiting = NexusSpaceUnitMapScreen.class.getDeclaredField("awaitingRefresh");
                var deadline = NexusSpaceUnitMapScreen.class.getDeclaredField("refreshDeadline");
                var failed = NexusSpaceUnitMapScreen.class.getDeclaredField("refreshFailed");
                awaiting.setAccessible(true); deadline.setAccessible(true); failed.setAccessible(true);
                awaiting.setBoolean(screen, true); deadline.setInt(screen, 0);
                screen.tick();
                if (awaiting.getBoolean(screen) || !failed.getBoolean(screen)
                        || screen.routeAcceptanceForVisualTest() != null)
                    throw new AssertionError("Refresh timeout did not fail closed");
                UUID recovered = UUID.randomUUID(); pending.set(screen, COMPASS_TARGET_ID); guard.begin(recovered, COMPASS_TARGET_ID);
                screen.applyRoutePayloadV2(new dev.totem.nexus.network.NexusTeleportRouteV2Payload(recovered, "lodestone", SOURCE_ID, COMPASS_TARGET_ID, available));
                if (failed.getBoolean(screen)) throw new AssertionError("Successful route retained refresh failure");
                awaiting.setBoolean(screen, true); deadline.setInt(screen, 0); screen.tick();
                screen.applyPayload(compassPayload());
                if (failed.getBoolean(screen)) throw new AssertionError("Updated map retained refresh failure");
                UUID closing = UUID.randomUUID(); pending.set(screen, COMPASS_TARGET_ID); guard.begin(closing, COMPASS_TARGET_ID);
                client.setScreenAndShow(null);
                screen.applyRoutePayloadV2(new dev.totem.nexus.network.NexusTeleportRouteV2Payload(closing, "lodestone", SOURCE_ID, COMPASS_TARGET_ID, NexusTeleportRouteSummary.UNAVAILABLE));
                if (!screen.observerPayload().routes().isEmpty()) throw new AssertionError("Closed screen accepted route");
            } catch (ReflectiveOperationException failure) {
                throw new AssertionError("Could not exercise route correlation", failure);
            }
        });
        context.setScreen(() -> null);
        context.waitForScreen(null);
    }

    private static void exerciseRoutePresentations(ClientGameTestContext context) {
        var direct = new NexusTeleportRouteSummary(
                true, List.of(), 100, 100, 0, 2, 0, 0, 0, 0.95D, "route-direct-v1");
        var relayed = new NexusTeleportRouteSummary(
                true,
                List.of(
                        new NexusTeleportRouteSummary.Relay(
                                UUID.fromString("00000000-0000-0000-0000-000000000451"), "Canal Relay"),
                        new NexusTeleportRouteSummary.Relay(
                                UUID.fromString("00000000-0000-0000-0000-000000000452"), "Hill Relay")),
                240, 140, 30, 6, 2, 8, 3, 0.82D, "route-relayed-v1");
        var costly = new NexusTeleportRouteSummary(
                true,
                List.of(new NexusTeleportRouteSummary.Relay(
                        UUID.fromString("00000000-0000-0000-0000-000000000453"), "Deep Vault Relay")),
                300, 180, 75, 40, 12, 45, 12, 0.38D, "route-costly-v1");

        showRoutePresentation(context, routePayload(COMPASS_TARGET_ID, direct),
                "route-direct-v1", "nexus-route-direct-native");
        showRoutePresentation(context, routePayload(COMPASS_TARGET_ID, relayed),
                "route-relayed-v1", "nexus-route-relayed-native");
        showRoutePresentation(context, routePayload(COMPASS_TARGET_ID, costly),
                "route-costly-v1", "nexus-route-costly-native");

        UUID otherTarget = UUID.fromString("00000000-0000-0000-0000-000000000420");
        context.setScreen(() -> new NexusSpaceUnitMapScreen(routePayload(otherTarget, direct)));
        context.waitForScreen(NexusSpaceUnitMapScreen.class);
        selectRouteFixtureDestination(context);
        context.waitFor(client -> ((NexusSpaceUnitMapScreen) client.gui.screen())
                .staleRoutePresentationForVisualTest());
        context.runOnClient(client -> {
            var screen = (NexusSpaceUnitMapScreen) client.gui.screen();
            int[] point = screen.teleportButtonCenterForVisualTest();
            ClientPacketProbe.reset();
            var click = new MouseButtonEvent(
                    point[0], point[1], new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
            screen.mouseClicked(click, false);
            screen.mouseReleased(click);
            if (client.gui.screen() != screen || ClientPacketProbe.sends() != 0
                    || screen.routeAcceptanceForVisualTest() != null) {
                throw new AssertionError("Stale route input was not suppressed pending refresh");
            }
        });
        context.waitTicks(2);
        context.takeScreenshot("nexus-route-stale-native");
        context.setScreen(() -> null);
        context.waitForScreen(null);
    }

    private static void showRoutePresentation(
            ClientGameTestContext context,
            SpaceUnitMapPayload payload,
            String expectedFingerprint,
            String screenshot) {
        context.setScreen(() -> new NexusSpaceUnitMapScreen(payload));
        context.waitForScreen(NexusSpaceUnitMapScreen.class);
        selectRouteFixtureDestination(context);
        context.waitFor(client -> {
            var screen = (NexusSpaceUnitMapScreen) client.gui.screen();
            return screen.teleportButtonActiveForVisualTest()
                    && screen.routePresentationForVisualTest().size() == 3;
        });
        context.runOnClient(client -> {
            var screen = (NexusSpaceUnitMapScreen) client.gui.screen();
            var acceptance = screen.routeAcceptanceForVisualTest();
            if (acceptance == null
                    || !COMPASS_TARGET_ID.equals(acceptance.targetUnitId())
                    || !expectedFingerprint.equals(acceptance.routeFingerprint())) {
                throw new AssertionError("Route acceptance did not contain only target and server fingerprint");
            }
        });
        context.waitTicks(2);
        context.takeScreenshot(screenshot);
        if ("route-direct-v1".equals(expectedFingerprint)) {
            context.runOnClient(client -> {
                var screen = (NexusSpaceUnitMapScreen) client.gui.screen();
                int[] point = screen.teleportButtonCenterForVisualTest();
                ClientPacketProbe.reset();
                var click = new MouseButtonEvent(point[0], point[1], new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
                screen.mouseClicked(click, false);
                var acceptance = ClientPacketProbe.routeAcceptance();
                if (ClientPacketProbe.teleportSends() != 0 || acceptance == null
                        || !COMPASS_TARGET_ID.equals(acceptance.targetUnitId())
                        || !expectedFingerprint.equals(acceptance.routeFingerprint()))
                    throw new AssertionError("Ready route did not send only the matching fingerprint acceptance");
            });
        }
        context.setScreen(() -> null);
        context.waitForScreen(null);
    }

    /** Static visual fixtures do not possess a server interface context. */
    private static void selectRouteFixtureDestination(ClientGameTestContext context) {
        context.runOnClient(client -> {
            try {
                var field = NexusSpaceUnitMapScreen.class.getDeclaredField("selectedUnitId");
                field.setAccessible(true);
                field.set(client.gui.screen(), COMPASS_TARGET_ID);
            } catch (ReflectiveOperationException failure) {
                throw new AssertionError("Could not select route visual fixture destination", failure);
            }
        });
    }

    private static SpaceUnitMapPayload withVisualRoute(SpaceUnitMapPayload payload) {
        return payload.withRoutes(List.of(new SpaceUnitMapPayload.TargetRoute(COMPASS_TARGET_ID,
                new NexusTeleportRouteSummary(true, List.of(), 100, 100, 0, 2, 0, 0, 0, 0.95D, "visual-compass"))));
    }

    private static SpaceUnitMapPayload routePayload(UUID routeTarget, NexusTeleportRouteSummary summary) {
        SpaceUnitMapPayload base = compassPayload();
        return new SpaceUnitMapPayload(
                base.sourceUnitId(), base.sourceType(), base.sourceName(), base.sourceDimension(),
                base.sourceX(), base.sourceY(), base.sourceZ(), base.interfaceType(), base.mapId(),
                base.entries(), base.sourceMaterial(),
                List.of(new SpaceUnitMapPayload.TargetRoute(routeTarget, summary)));
    }

    private static SpaceUnitMapPayload compassPayload() { return compassPayload(TeleportInterfaceType.COMPASS); }

    private static SpaceUnitMapPayload compassPayload(TeleportInterfaceType type) {
        List<SpaceUnitMapPayload.Entry> entries = new ArrayList<>();
        entries.add(entry(SOURCE_ID, "Home Nexus", 0, 0,
                "message.totem.space_unit.interface_bonus.compass", false));
        entries.add(entry(COMPASS_TARGET_ID, "Archive Relay", 28, -20,
                "message.totem.space_unit.interface_bonus.compass", true));
        for (int index = 0; index < 9; index++) {
            entries.add(entry(UUID.fromString(String.format(
                            "00000000-0000-0000-0000-%012d", 420 + index)),
                    "Relay " + (index + 1), 40 + index * 6, 12 + index * 4,
                    "message.totem.space_unit.interface_bonus.compass", true));
        }
        return new SpaceUnitMapPayload(
                SOURCE_ID, "lodestone", "Home Nexus", "minecraft:overworld", 0, 64, 0,
                type, SpaceUnitMapPayload.NO_MAP_ID, entries);
    }

    private static SpaceUnitMapPayload filledMapPayload() {
        return new SpaceUnitMapPayload(
                SOURCE_ID, "lodestone", "Home Nexus", "minecraft:overworld", 0, 64, 0,
                TeleportInterfaceType.FILLED_MAP, MAP_ID,
                List.of(
                        entry(SOURCE_ID, "Home Nexus", 0, 0,
                                "message.totem.space_unit.interface_bonus.filled_map.active", false),
                        entry(MAP_TARGET_ID,
                                "East Archive", 28, -20,
                                "message.totem.space_unit.interface_bonus.filled_map.active", true),
                        entry(MAP_RELAY_ID,
                                "", -32, 26,
                                "message.totem.space_unit.interface_bonus.filled_map.active", true)));
    }

    private static SpaceUnitMapPayload.Entry entry(
            UUID id, String name, int x, int z, String interfaceBonusMessageKey, boolean canTeleport) {
        return entry(id,name,x,z,"minecraft:overworld",interfaceBonusMessageKey,canTeleport);
    }

    private static SpaceUnitMapPayload.Entry entry(UUID id, String name, int x, int z, String dimension,
            String interfaceBonusMessageKey, boolean canTeleport) {
        return new SpaceUnitMapPayload.Entry(
                id, "lodestone", name, "private", false, dimension, x, 64, z,
                0.92D, 2, Math.max(Math.abs(x), Math.abs(z)),
                0, 0, 0, 0, 0, 20,
                0, 0,
                20, 16,
                4, 3,
                0,
                0, 0,
                true, interfaceBonusMessageKey,
                false, true, true, 1, 2, canTeleport,
                canTeleport ? "" : "message.totem.space_unit.teleport_blocked.same_source");
    }

    private static void fillVanillaMapColors(MapItemSavedData data, int detailLevel) {
        for (int z = 0; z < 128; z++) {
            for (int x = 0; x < 128; x++) {
                int shiftedX = (x + detailLevel * 13) & 127;
                int shiftedZ = (z + detailLevel * 9) & 127;
                MapColor color;
                if (shiftedX < 24 || (shiftedX < 46 && shiftedZ > 76)) {
                    color = MapColor.WATER;
                } else if (shiftedZ > 92) {
                    color = MapColor.SAND;
                } else if ((shiftedX - 82) * (shiftedX - 82) + (shiftedZ - 42) * (shiftedZ - 42) < 380) {
                    color = MapColor.STONE;
                } else {
                    color = MapColor.GRASS;
                }
                MapColor.Brightness brightness = ((x / 9) + (z / 13) + detailLevel) % 3 == 0
                        ? MapColor.Brightness.HIGH
                        : ((x / 11) + (z / 7) + detailLevel) % 3 == 0
                        ? MapColor.Brightness.LOW
                        : MapColor.Brightness.NORMAL;
                data.colors[x + z * 128] = color.getPackedId(brightness);
            }
        }
    }
}
