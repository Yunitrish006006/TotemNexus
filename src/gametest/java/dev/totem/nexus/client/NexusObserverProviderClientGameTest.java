package dev.totem.nexus.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.totem.core.api.v1.client.observer.ObserverRemoteCursor;
import dev.totem.core.api.v1.client.observer.ObserverScreenContext;
import dev.totem.core.api.v1.client.observer.ObserverScreenHandle;
import dev.totem.core.api.v1.client.observer.ObserverScreenProvider;
import dev.totem.core.api.v1.client.observer.ObserverScreenSnapshot;
import dev.totem.nexus.network.DeathNodeAdminPayload;
import dev.totem.nexus.network.NexusTeleportRouteSummary;
import dev.totem.nexus.network.SpaceUnitFriendsPayload;
import dev.totem.nexus.network.SpaceUnitMapPayload;
import dev.totem.nexus.network.SpaceUnitRegistrationPreviewPayload;
import dev.totem.nexus.space.TeleportInterfaceType;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

/** Owner-local runtime proof for every Nexus production Observer Screen variant. */
@SuppressWarnings("UnstableApiUsage")
public final class NexusObserverProviderClientGameTest implements FabricClientGameTest {
    private static final UUID SOURCE = UUID.fromString("00000000-0000-0000-0000-000000008801");
    private static final UUID TARGET = UUID.fromString("00000000-0000-0000-0000-000000008802");
    private static final UUID RELAY = UUID.fromString("00000000-0000-0000-0000-000000008803");

    @Override public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getConnection().waitForChunksRender();
            context.getInput().resizeWindow(1280, 720);
            List<ObserverScreenProvider> providers = context.computeOnClient(client -> FabricLoader.getInstance()
                    .getEntrypoints(ObserverScreenProvider.ENTRYPOINT, ObserverScreenProvider.class));
            require(providers.stream().anyMatch(NexusObserverScreenProvider.class::isInstance),
                    "Nexus Observer provider entrypoint is missing");
            require(providers.stream().anyMatch(NexusDeathAdminObserverScreenProvider.class::isInstance),
                    "Nexus Death Admin Observer provider entrypoint is missing");
            NexusObserverScreenProvider nexus = new NexusObserverScreenProvider();
            NexusDeathAdminObserverScreenProvider death = new NexusDeathAdminObserverScreenProvider();
            require(nexus.protocolVersion() == 7,
                    "Route-aware Nexus Observer semantics require exact protocol 7");

            exercise(context, nexus,
                    clientScreen(context, () -> new NexusSpaceUnitMapScreen(NexusSpaceUnitMapVisualGameTest.friendPayload())),
                    clientScreen(context, () -> {
                        var screen = new NexusSpaceUnitMapScreen(NexusSpaceUnitMapVisualGameTest.friendPayload());
                        screen.keyPressed(new KeyEvent(InputConstants.KEY_DOWN, 0, 0));
                        screen.showMaterialDiagnosticsForVisualTest();
                        return screen;
                    }), "nexus-observer-friend-and-portable-preview", screen -> {
                        var map = (NexusSpaceUnitMapScreen) screen;
                        return map.observerPayload().entries().stream().anyMatch(e -> e.type().equals("player"))
                                && map.arrayPreviewButtonDisabledForVisualTest();
                    });
            exercise(context, nexus,
                    clientScreen(context, () -> compassScreen("Home", false)),
                    clientScreen(context, () -> compassScreen("Remote Home", true)),
                    "nexus-observer-owner-compass", screen -> {
                        NexusSpaceUnitMapScreen compass = (NexusSpaceUnitMapScreen) screen;
                        return "player".equals(compass.observerPayload().sourceType())
                                && "Remote Home".equals(compass.observerPayload().sourceName())
                                && TARGET.equals(compass.selectedUnitIdForVisualTest())
                                && routeSemanticsMatch(compass, "observer-route-relayed-v1");
                    });
            exercise(context, nexus,
                    clientScreen(context, () -> recoveryScreen("Rescue Home", false)),
                    clientScreen(context, () -> recoveryScreen("Updated Rescue Home", true)),
                    "nexus-observer-owner-recovery-compass", screen -> {
                        NexusSpaceUnitMapScreen recovery = (NexusSpaceUnitMapScreen) screen;
                        return recovery.observerPayload().interfaceType().hasDestinationList()
                                && !recovery.observerPayload().interfaceType().hasMapVisualization()
                                && "Updated Rescue Home".equals(recovery.observerPayload().sourceName())
                                && TARGET.equals(recovery.selectedUnitIdForVisualTest())
                                && routeSemanticsMatch(recovery, "observer-route-relayed-v1");
                    });
            exercise(context, nexus,
                    clientScreen(context, () -> mapScreen("Map Home", 8801, false)),
                    clientScreen(context, () -> mapScreen("Remote Map Home", 8801, true)),
                    "nexus-observer-owner-map-data-unavailable", screen -> {
                        NexusSpaceUnitMapScreen map = (NexusSpaceUnitMapScreen) screen;
                        int[] view = map.mapViewForVisualTest();
                        return "Remote Map Home".equals(map.observerPayload().sourceName())
                                && TARGET.equals(map.selectedUnitIdForVisualTest())
                                && view[0] == 1 && view[1] == 0 && view[2] == 0
                                && map.mapDataUnavailableForVisualTest()
                                && routeSemanticsMatch(map, "observer-route-relayed-v1");
                    });
            exercise(context, nexus,
                    clientScreen(context, () -> new NexusSpaceUnitMapScreen(management("Home"))),
                    clientScreen(context, () -> new NexusSpaceUnitMapScreen(management("Remote Home"))),
                    "nexus-observer-owner-management", screen ->
                            "Remote Home".equals(((NexusSpaceUnitMapScreen) screen).observerPayload().sourceName()));
            exercise(context, nexus,
                    clientScreen(context, () -> new NexusMapScreen(compass("Home"))),
                    clientScreen(context, () -> new NexusMapScreen(compass("Remote Home"))),
                    "nexus-observer-owner-map-legacy", screen ->
                            "Remote Home".equals(((NexusMapScreen) screen).observerPayload().sourceName()));
            exercise(context, nexus,
                    clientScreen(context, () -> new NexusSpaceUnitFriendsScreen(null, friends(1))),
                    clientScreen(context, () -> new NexusSpaceUnitFriendsScreen(null, friends(2))),
                    "nexus-observer-owner-friends", screen ->
                            ((NexusSpaceUnitFriendsScreen) screen).observerPayload().entries().size() == 2);
            exercise(context, nexus,
                    clientScreen(context, () -> new NexusFriendsScreen(friends(1))),
                    clientScreen(context, () -> new NexusFriendsScreen(friends(2))),
                    "nexus-observer-owner-friends-legacy", screen ->
                            ((NexusFriendsScreen) screen).observerPayload().entries().size() == 2);
            exercise(context, nexus,
                    clientScreen(context, () -> new NexusSpaceUnitRegistrationPreviewScreen(registration(3))),
                    clientScreen(context, () -> new NexusSpaceUnitRegistrationPreviewScreen(registration(4))),
                    "nexus-observer-owner-registration", screen ->
                            ((NexusSpaceUnitRegistrationPreviewScreen) screen).observerPayload().tier() == 4);
            exercise(context, nexus,
                    clientScreen(context, () -> new NexusRegistrationPreviewScreen(registration(3))),
                    clientScreen(context, () -> new NexusRegistrationPreviewScreen(registration(4))),
                    "nexus-observer-owner-registration-legacy", screen ->
                            ((NexusRegistrationPreviewScreen) screen).observerPayload().tier() == 4);
            var access = providers.stream().filter(p -> p.familyId().equals("nexus_access")).findFirst().orElseThrow();
            for (String role : List.of("administrator", "allowed")) {
                exercise(context, access,
                        clientScreen(context, () -> accessScreen(role, false)),
                        clientScreen(context, () -> accessScreen(role, true)),
                        "nexus-observer-access-" + role, screen -> {
                            var picker = (NexusAccessScreen) screen;
                            picker.select(SOURCE); picker.submit(true); picker.submit(false);
                            return picker.observerPayload().players().getFirst().member()
                                    && TARGET.equals(picker.observerSelection());
                        });
            }
            context.getInput().resizeWindow(854, 480);
            exercise(context, death,
                    clientScreen(context, () -> new NexusDeathNodeAdminScreen(death(1))),
                    clientScreen(context, () -> new NexusDeathNodeAdminScreen(death(2))),
                    "nexus-observer-owner-death-admin", screen ->
                            ((NexusDeathNodeAdminScreen) screen).observerPayload().entries().size() == 2);
        }
    }

    private static NexusAccessScreen accessScreen(String role, boolean update) {
        var payload = new dev.totem.nexus.network.AccessPlayersPayload("player",SOURCE,SOURCE,role,0,1,1,
                List.of(new dev.totem.nexus.network.AccessPlayersPayload.Entry(TARGET,"OfflineAlice",false,update),
                        new dev.totem.nexus.network.AccessPlayersPayload.Entry(UUID.fromString("00000000-0000-0000-0000-000000008803"),"OnlineBob",true,false)));
        var screen = new NexusAccessScreen(null,payload,false,() -> { });
        if (update) screen.applyObserverSelection(TARGET);
        return screen;
    }

    private static void exercise(ClientGameTestContext context, ObserverScreenProvider provider,
                                 Screen source, Screen updateSource, String screenshot,
                                 Predicate<Screen> updated) {
        ObserverScreenSnapshot initial = context.computeOnClient(client ->
                provider.capture(source, 1).orElseThrow());
        ObserverScreenSnapshot update = context.computeOnClient(client ->
                provider.capture(updateSource, 2).orElseThrow());

        if (provider instanceof NexusObserverScreenProvider) {
            require(initial.protocolVersion() == 7 && update.protocolVersion() == 7,
                    "Nexus route snapshots were not captured under protocol 7");
            ObserverScreenSnapshot protocolSix = foreign(initial, initial.familyId(), initial.variant(), 6, 3);
            require(!provider.supports(protocolSix),
                    "Protocol 6 snapshot did not fall back as incompatible after the route schema change");
            boolean rejected = context.computeOnClient(client -> {
                try {
                    provider.create(new ObserverScreenContext(
                            UUID.randomUUID(), "Target", () -> { }), protocolSix);
                    return false;
                } catch (IllegalArgumentException expected) {
                    return true;
                }
            });
            require(rejected, "Protocol 6 Nexus snapshot created a protocol 7 Screen");
            require(initial.metadata().keySet().stream().noneMatch(key ->
                            key.contains("interferer") || key.contains("private") || key.contains("fingerprint")),
                    "Private route internals escaped through Observer metadata");
        }

        if ("map".equals(initial.variant())) {
            var semanticMetadata = new java.util.LinkedHashMap<>(initial.metadata());
            semanticMetadata.put("map_zoom", "2");
            ObserverScreenSnapshot semanticZoom = new ObserverScreenSnapshot(
                    initial.familyId(), initial.variant(), initial.protocolVersion(), 3,
                    initial.title(), initial.slots(), initial.data(), semanticMetadata, initial.ownerPayload());
            ObserverScreenHandle semanticHandle = context.computeOnClient(client -> provider.create(
                    new ObserverScreenContext(UUID.randomUUID(), "Target", () -> { }), semanticZoom));
            context.runOnClient(client -> require(
                    ((NexusSpaceUnitMapScreen) semanticHandle.screen()).observerMapZoom() == 2,
                    "Protocol 7 map snapshot did not accept power-of-two detail zoom"));
        }

        AtomicInteger stops = new AtomicInteger();
        ObserverScreenHandle handle = context.computeOnClient(client -> provider.create(
                new ObserverScreenContext(UUID.randomUUID(), "Target", stops::incrementAndGet), initial));
        context.runOnClient(client -> client.setScreenAndShow(handle.screen()));
        context.waitFor(client -> client.gui.screen() == handle.screen(), 100);
        context.runOnClient(client -> {
            require(handle.screen() instanceof NexusOwnedScreen owned && owned.totem$isObserverReadOnly(),
                    "Nexus production Screen did not enter Observer mode: " + handle.screen().getClass().getName());
            String otherSupportedVariant = update.variant().equals("friends") ? "map" : "friends";
            handle.applySnapshot(foreign(update, update.familyId(), otherSupportedVariant,
                    update.protocolVersion(), 90));
            handle.applySnapshot(foreign(update, update.familyId(), update.variant(),
                    update.protocolVersion() + 1, 91));
            handle.applySnapshot(foreign(update, "foreign", update.variant(), update.protocolVersion(), 92));
            if (handle.screen() instanceof NexusSpaceUnitMapScreen map) {
                var before = map.observerPayload();
                var selectedBefore = map.observerSelectedUnitId();
                boolean materialsBefore = map.observerShowsMaterials();
                var malformed = new java.util.LinkedHashMap<>(update.metadata());
                malformed.put("show_materials", "2");
                try {
                    handle.applySnapshot(new ObserverScreenSnapshot(update.familyId(), update.variant(),
                            update.protocolVersion(), 99, update.title(), update.slots(), update.data(),
                            malformed, update.ownerPayload()));
                    throw new AssertionError("Invalid material-view metadata was accepted");
                } catch (IllegalArgumentException expected) {
                    require(before.equals(map.observerPayload())
                                    && java.util.Objects.equals(selectedBefore, map.observerSelectedUnitId())
                                    && materialsBefore == map.observerShowsMaterials(),
                            "Rejected material-view snapshot partially mutated the screen");
                }

                if ("map".equals(update.variant())) {
                    var malformedZoom = new java.util.LinkedHashMap<>(update.metadata());
                    malformedZoom.put("map_zoom", "3");
                    int zoomBefore = map.observerMapZoom();
                    try {
                        handle.applySnapshot(new ObserverScreenSnapshot(update.familyId(), update.variant(),
                                update.protocolVersion(), 98, update.title(), update.slots(), update.data(),
                                malformedZoom, update.ownerPayload()));
                        throw new AssertionError("Non-power-of-two Observer map zoom was accepted");
                    } catch (IllegalArgumentException expected) {
                        require(zoomBefore == map.observerMapZoom()
                                        && before.equals(map.observerPayload())
                                        && java.util.Objects.equals(selectedBefore, map.observerSelectedUnitId()),
                                "Rejected map-zoom snapshot partially mutated the screen");
                    }
                }
            }
            handle.applySnapshot(update);
            handle.applySnapshot(initial);
            require(updated.test(handle.screen()), "Exact monotonic Nexus snapshot policy failed for "
                    + handle.screen().getClass().getName());
            handle.applyCursor(new ObserverRemoteCursor(2, 100, 80,
                    Math.max(1, handle.screen().width), Math.max(1, handle.screen().height), ItemStack.EMPTY));
            handle.applyCursor(new ObserverRemoteCursor(1, 0, 0,
                    Math.max(1, handle.screen().width), Math.max(1, handle.screen().height), ItemStack.EMPTY));
            ObserverPacketProbe.reset();
            require(handle.screen().mouseClicked(new MouseButtonEvent(1, 1,
                            new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false), "Observer mouse input was not consumed");
            require(handle.screen().keyPressed(new KeyEvent(65, 0, 0)),
                    "Observer keyboard input was not consumed");
            if (handle.screen() instanceof NexusSpaceUnitMapScreen map) {
                int[] before = map.mapViewForVisualTest();
                var selection = map.observerSelectedUnitId();
                int[] center = map.mapViewportCenterForVisualTest();
                require(map.mouseClicked(new MouseButtonEvent(center[0], center[1],
                        new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false), "Observer map press was not consumed");
                require(map.mouseDragged(new MouseButtonEvent(center[0] + 20, center[1] + 20,
                        new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), 20, 20), "Observer map drag was not consumed");
                require(map.mouseReleased(new MouseButtonEvent(center[0] + 20, center[1] + 20,
                        new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0))), "Observer map release was not consumed");
                require(map.mouseScrolled(center[0], center[1], 0, 1), "Observer map scroll was not consumed");
                int[] teleport = map.teleportButtonCenterForVisualTest();
                require(teleport.length == 2 && map.mouseClicked(new MouseButtonEvent(
                                teleport[0], teleport[1],
                                new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false),
                        "Observer route acceptance input was not consumed");
                require(map.mouseReleased(new MouseButtonEvent(
                                teleport[0], teleport[1],
                                new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0))),
                        "Observer route acceptance release was not consumed");
                int[] autoRoute = map.autoRouteButtonCenterForVisualTest();
                require(autoRoute.length == 2 && map.mouseClicked(new MouseButtonEvent(
                                autoRoute[0], autoRoute[1],
                                new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false),
                        "Observer automatic route input was not consumed");
                require(map.mouseReleased(new MouseButtonEvent(
                                autoRoute[0], autoRoute[1],
                                new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0))),
                        "Observer automatic route release was not consumed");
                require(java.util.Arrays.equals(before, map.mapViewForVisualTest())
                                && java.util.Objects.equals(selection, map.observerSelectedUnitId()),
                        "Observer input mutated map viewport or selection");
            }
            require(ObserverPacketProbe.sends() == 0, "Nexus Observer input attempted a packet");
        });
        context.waitTicks(2);
        context.takeScreenshot(screenshot);
        context.runOnClient(client -> {
            ObserverPacketProbe.reset();
            require(handle.screen().keyPressed(new KeyEvent(
                    com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE, 0, 0)), "Escape was not consumed");
            require(stops.get() == 1, "Escape did not request stop-observing exactly once");
            require(ObserverPacketProbe.sends() == 0, "Closing Observer mode attempted a packet");
            client.setScreenAndShow(null);
        });
        context.waitForScreen(null);
    }

    private static Screen clientScreen(ClientGameTestContext context,
                                       java.util.function.Supplier<Screen> factory) {
        return context.computeOnClient(client -> factory.get());
    }

    private static NexusSpaceUnitMapScreen compassScreen(String name, boolean selectTarget) {
        NexusSpaceUnitMapScreen screen = new NexusSpaceUnitMapScreen(compass(name));
        if (selectTarget && !screen.keyPressed(new KeyEvent(InputConstants.KEY_DOWN, 0, 0))) {
            throw new AssertionError("Compass Observer fixture could not select a destination");
        }
        return screen;
    }

    private static NexusSpaceUnitMapScreen mapScreen(String name, int mapId, boolean selectTarget) {
        NexusSpaceUnitMapScreen screen = new NexusSpaceUnitMapScreen(filledMap(name, mapId));
        if (selectTarget && !screen.keyPressed(new KeyEvent(InputConstants.KEY_RIGHT, 0, 0))) {
            throw new AssertionError("Map Observer fixture could not select a destination");
        }
        return screen;
    }

    private static NexusSpaceUnitMapScreen recoveryScreen(String name, boolean select) {
        NexusSpaceUnitMapScreen screen = new NexusSpaceUnitMapScreen(new SpaceUnitMapPayload(
                SOURCE, "player", name, "minecraft:overworld", 1, 64, 1,
                TeleportInterfaceType.RECOVERY_COMPASS, SpaceUnitMapPayload.NO_MAP_ID,
                List.of(entry(SOURCE, name, false), entry(TARGET, "Rescue Target", true),
                        entry(RELAY, "Authorized Relay", true)),
                SpaceUnitMapPayload.MaterialSummary.EMPTY,
                List.of(new SpaceUnitMapPayload.TargetRoute(TARGET, routeSummary(select)))));
        if (select && !screen.keyPressed(new KeyEvent(InputConstants.KEY_DOWN, 0, 0))) throw new AssertionError("Recovery selection failed");
        return screen;
    }

    private static SpaceUnitMapPayload compass(String name) {
        boolean relayed = name.startsWith("Remote");
        return new SpaceUnitMapPayload(SOURCE, "player", name, "minecraft:overworld",
                1, 64, 1, TeleportInterfaceType.COMPASS, SpaceUnitMapPayload.NO_MAP_ID,
                List.of(entry(SOURCE, name, false), entry(TARGET, "Remote Target", true),
                        entry(RELAY, "Authorized Relay", true)),
                SpaceUnitMapPayload.MaterialSummary.EMPTY,
                List.of(new SpaceUnitMapPayload.TargetRoute(TARGET, routeSummary(relayed))));
    }

    private static SpaceUnitMapPayload filledMap(String name, int mapId) {
        boolean relayed = name.startsWith("Remote");
        return new SpaceUnitMapPayload(SOURCE, "player", name, "minecraft:overworld",
                1, 64, 1, TeleportInterfaceType.FILLED_MAP, mapId,
                List.of(entry(SOURCE, name, false), entry(TARGET, "Remote Target", true),
                        entry(RELAY, "Authorized Relay", true)),
                SpaceUnitMapPayload.MaterialSummary.EMPTY,
                List.of(new SpaceUnitMapPayload.TargetRoute(TARGET, routeSummary(relayed))));
    }

    private static SpaceUnitMapPayload management(String name) {
        return new SpaceUnitMapPayload(SOURCE, "lodestone", name, "minecraft:overworld",
                1, 64, 1, TeleportInterfaceType.BOOK, SpaceUnitMapPayload.NO_MAP_ID,
                List.of(entry(SOURCE, name, false)));
    }

    private static SpaceUnitMapPayload.Entry entry(UUID id, String name, boolean canTeleport) {
        int coordinate = id.equals(SOURCE) ? 1 : id.equals(RELAY) ? 48 : 24;
        return new SpaceUnitMapPayload.Entry(id, "lodestone", name, "private", false,
                "minecraft:overworld", coordinate, 64, coordinate,
                0.9D, 2, id.equals(SOURCE) ? 0 : id.equals(RELAY) ? 66 : 32, 0, 0, 0, 0, 0, 20,
                0, 0, 20, 20, 4, 4, 0, 0, 0,
                false, "message.totem.space_unit.interface_bonus.compass",
                false, true, true, 0, 0, canTeleport,
                canTeleport ? "" : "message.totem.space_unit.teleport_blocked.same_source");
    }

    private static NexusTeleportRouteSummary routeSummary(boolean relayed) {
        return new NexusTeleportRouteSummary(
                true,
                relayed
                        ? List.of(new NexusTeleportRouteSummary.Relay(RELAY, "Authorized Relay"))
                        : List.of(),
                relayed ? 220 : 180,
                relayed ? 120 : 180,
                relayed ? 24 : 0,
                relayed ? 8 : 3,
                relayed ? 2 : 0,
                relayed ? 12 : 0,
                relayed ? 4 : 0,
                relayed ? 0.78D : 0.94D,
                relayed ? "observer-route-relayed-v1" : "observer-route-direct-v1");
    }

    private static boolean routeSemanticsMatch(NexusSpaceUnitMapScreen screen, String fingerprint) {
        var acceptance = screen.routeAcceptanceForVisualTest();
        List<String> presentation = screen.routePresentationForVisualTest();
        boolean matches = screen.observerPayload().routes().size() == 1
                && screen.observerPayload().routes().getFirst().summary().relays().size() == 1
                && presentation.size() == 3
                && presentation.getFirst().contains("Authorized Relay")
                && acceptance != null
                && TARGET.equals(acceptance.targetUnitId())
                && fingerprint.equals(acceptance.routeFingerprint());
        if (!matches) {
            throw new AssertionError("Observer route semantics mismatch: selected="
                    + screen.selectedUnitIdForVisualTest()
                    + ", routes=" + screen.observerPayload().routes()
                    + ", presentation=" + presentation
                    + ", acceptance=" + acceptance);
        }
        return true;
    }

    private static SpaceUnitFriendsPayload friends(int count) {
        java.util.ArrayList<SpaceUnitFriendsPayload.Entry> entries = new java.util.ArrayList<>();
        for (int index = 0; index < count; index++) entries.add(new SpaceUnitFriendsPayload.Entry(
                UUID.randomUUID(), "Friend " + index, index == 0, "friend"));
        return new SpaceUnitFriendsPayload(entries);
    }

    private static SpaceUnitRegistrationPreviewPayload registration(int tier) {
        return new SpaceUnitRegistrationPreviewPayload("minecraft:overworld", 2, 70, 2,
                tier, 84, 92, 7, 20);
    }

    private static DeathNodeAdminPayload death(int count) {
        java.util.ArrayList<DeathNodeAdminPayload.Entry> entries = new java.util.ArrayList<>();
        UUID owner = UUID.randomUUID();
        for (int index = 0; index < count; index++) entries.add(new DeathNodeAdminPayload.Entry(
                UUID.randomUUID(), owner, "Owner", "Node " + index, "active",
                "minecraft:overworld", 1, 64, 1, 1, 2,
                index == 0 ? List.of("duplicate_active_location") : List.of()));
        return new DeathNodeAdminPayload(entries, true, 1, 20, 43, 20L, true,
                null, null, "", 0L);
    }

    private static ObserverScreenSnapshot foreign(ObserverScreenSnapshot source, String family,
                                                   String variant, int protocol, long sequence) {
        return new ObserverScreenSnapshot(family, variant, protocol, sequence, source.title(), source.slots(),
                source.data(), source.metadata(), source.ownerPayload());
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
