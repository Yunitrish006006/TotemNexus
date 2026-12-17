package dev.totem.nexus.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.totem.nexus.map.MapPointerTransform;
import dev.totem.nexus.map.MapDestinationProjection;
import dev.totem.nexus.map.NexusMapRoutePath;
import dev.totem.nexus.mixin.client.NexusMapRendererInvoker;
import net.minecraft.client.gui.GuiPipeline;
import dev.totem.nexus.network.CalibrateSpaceUnitPayload;
import dev.totem.nexus.network.AcceptNexusTeleportRoutePayload;
import dev.totem.nexus.network.NexusTeleportRoutePayload;
import dev.totem.nexus.network.NexusTeleportRouteSummary;
import dev.totem.nexus.network.RequestNexusTeleportRoutePayload;
import dev.totem.nexus.network.RenameSpaceUnitPayload;
import dev.totem.nexus.network.RequestTeleportArrayVisualizationPayload;
import dev.totem.nexus.network.RepairSpaceUnitPayload;
import dev.totem.nexus.network.SpaceUnitMapPayload;
import dev.totem.nexus.network.ToggleSpaceUnitFavoritePayload;
import dev.totem.nexus.network.UpdateSpaceUnitAccessPayload;
import dev.totem.nexus.network.UpdateSpaceUnitVisibilityPayload;
import dev.totem.nexus.space.TeleportInterfaceType;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.state.MapRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.saveddata.maps.MapDecoration;
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

public class NexusSpaceUnitMapScreen extends NexusOwnedScreen {
    public static NexusSpaceUnitMapScreen CURRENT = null;

    private static final int PANEL_WIDTH = 640;
    private static final int PANEL_HEIGHT = 360;
    private static final int PANEL_PADDING = 12;
    private static final int HEADER_HEIGHT = 34;
    private static final int CONTROL_HEIGHT = 24;
    private static final int FOOTER_HEIGHT = 46;
    private static final int LIST_HEADER_HEIGHT = 24;
    private static final int LIST_ROW_BOTTOM_GAP = 4;
    private static final int ROW_HEIGHT = 30;
    private static final int FOOTER_BUTTON_WIDTH = 62;
    private static final int CALIBRATION_RADIUS_BLOCKS = 8;
    private static final int MAX_RENAME_LENGTH = 48;
    private static final int MAX_ACCESS_PLAYER_NAME_LENGTH = 64;
    private static final int VISIBILITY_BUTTON_WIDTH = 56;
    private static final String ACCESS_ROLE_ADMINISTRATOR = "administrator";
    private static final String ACCESS_ROLE_ALLOWED = "allowed";
    private static final int MIN_MAP_SIZE = 32;
    private static final int VANILLA_MAP_SIZE = 128;
    private static final int MIN_MAP_ZOOM = 1;
    private static final int MAX_MAP_ZOOM = 4;
    private static final double MAP_CLICK_DRAG_THRESHOLD = 3.0D;

    private SpaceUnitMapPayload payload;
    private List<String> dimensions;
    private String activeDimension;
    private UUID selectedUnitId;
    private UUID lastClickedRouteTarget;
    private UUID pendingRouteTarget;
    private boolean awaitingRefresh;
    private boolean refreshFailed;
    private UUID refreshRequestId;
    private int refreshDeadline;
    private static final int REFRESH_TIMEOUT_TICKS = 200;
    private UUID deferredRouteTarget;
    private final dev.totem.nexus.network.NexusRouteReplyGuard routeReplyGuard = new dev.totem.nexus.network.NexusRouteReplyGuard();
    private UUID unavailableRouteTarget;
    private int listScrollIndex = 0;
    private final MapRenderState mapRenderState = new MapRenderState();
    private List<MapLabelLayout> renderedMapLabels = List.of();
    private int observedEffectiveScale = -1;
    private int mapZoom = MIN_MAP_ZOOM;
    private int mapPanX;
    private int mapPanY;
    private boolean mapDragging;
    private double mapDragDistance;
    private UUID pendingMapClickId;
    private String searchQuery = "";
    private TypeFilter typeFilter = TypeFilter.ALL;
    private FriendFilter friendFilter = FriendFilter.ALL;
    private SortMode sortMode = SortMode.DISTANCE;
    private EditBox searchField;
    private Button typeFilterButton;
    private Button friendFilterButton;
    private Button sortButton;
    private Button favoriteButton;
    private Button visibilityButton;
    private Button adminButton;
    private Button accessButton;
    private Button renameButton;
    private Button calibrateButton;
    private Button autoRouteButton;
    private Button teleportButton;
    private Button friendsButton;
    private Button materialButton;
    private Button arrayPreviewButton;
    private Button buildSitesPreviewButton;
    private Button repairButton;
    private Button refreshButton;
    private Button doneButton;
    private boolean showMaterials;
    private int selectedMaintenanceIndex;
    private int maintenanceScrollIndex;
    private String expandedMaterialFamily;

    public NexusSpaceUnitMapScreen(SpaceUnitMapPayload payload) {
        this(payload, false, () -> { });
    }

    NexusSpaceUnitMapScreen(SpaceUnitMapPayload payload, boolean observer, Runnable stop) {
        super(screenTitle(payload), observer, stop);
        this.payload = payload;
        this.dimensions = collectDimensions(payload);
        this.activeDimension = dimensions.contains(payload.sourceDimension())
                ? payload.sourceDimension()
                : dimensions.isEmpty() ? payload.sourceDimension() : dimensions.get(0);
        this.selectedUnitId = payload.sourceUnitId();
        if (observer) {
            NexusArrayVisualizationClient.clear();
        }
        CURRENT = this;
    }

    @Override
    public void removed() {
        pendingRouteTarget = null;
        routeReplyGuard.clear();
        awaitingRefresh = false;
        refreshRequestId = null;
        deferredRouteTarget = null;
        pendingPage = null;
        super.removed();
        if (CURRENT == this) {
            CURRENT = null;
        }
    }

    public boolean isFor(String sourceType, UUID sourceUnitId) {
        return this.payload.sourceType().equals(sourceType) && this.payload.sourceUnitId().equals(sourceUnitId);
    }

    @Override
    public boolean isPauseScreen() {
        // Route quotes, refreshes and map detail delivery require integrated-server ticks.
        return false;
    }

    private dev.totem.nexus.network.RequestMapDestinationPagePayload pendingPage;
    private UUID pageAfter;
    private UUID nextPageAfter;
    private boolean pageReady;
    private int pageTicks;
    private int pageDeadline;

    @Override
    public void tick() {
        super.tick();
        pageTicks++;
        if (awaitingRefresh && pageTicks >= refreshDeadline) failRefresh();
        if (observerReadOnly() || !hasMapVisualization()) return;
        if (pendingPage != null && pageTicks >= pageDeadline) {
            UUID retryAfter = pendingPage.after();
            pendingPage = null;
            requestDestinationPage(retryAfter);
            return;
        }
        if (!pageReady && pendingPage == null) requestDestinationPage(pageAfter);
    }

    private boolean holdsPageMap() {
        if (minecraft == null || minecraft.player == null) return false;
        for (var hand : net.minecraft.world.InteractionHand.values()) {
            var id = minecraft.player.getItemInHand(hand).get(net.minecraft.core.component.DataComponents.MAP_ID);
            if (id != null && id.id() == payload.mapId()) return true;
        }
        return false;
    }

    private void requestDestinationPage(UUID after) {
        if (observerReadOnly() || !hasMapVisualization() || pendingPage != null || !holdsPageMap()
                || !ClientPlayNetworking.canSend(dev.totem.nexus.network.RequestMapDestinationPagePayload.TYPE)) return;
        pendingPage = new dev.totem.nexus.network.RequestMapDestinationPagePayload(UUID.randomUUID(),
                payload.sourceType(), payload.sourceUnitId(), payload.mapId(), after);
        pageDeadline = pageTicks + 40;
        ClientPlayNetworking.send(pendingPage);
    }

    public void applyDestinationPage(dev.totem.nexus.network.MapDestinationPagePayload page) {
        if (observerReadOnly() || minecraft == null || minecraft.gui.screen() != this
                || !holdsPageMap() || !page.matches(pendingPage)) return;
        pageAfter = page.after();
        nextPageAfter = page.nextAfter();
        pendingPage = null;
        pageReady = true;
        applyMapContents(page.map());
    }

    boolean destinationPageReadyForTest() { return pageReady && pendingPage == null; }

    public void applyPayload(SpaceUnitMapPayload payload) {
        // Legacy/unsolicited maps have no correlation and cannot complete an in-flight refresh.
        if (awaitingRefresh) return;
        UUID retry = isFor(payload.sourceType(), payload.sourceUnitId()) ? pendingRouteTarget : null;
        applyRefreshedMap(payload);
        if (retry != null && retry.equals(selectedUnitId)) requestRoute(retry);
    }

    public void applyRefreshPayload(dev.totem.nexus.network.NexusRefreshV2Payload response) {
        if (!awaitingRefresh || response == null || !response.requestId().equals(refreshRequestId)) return;
        if (response.map().isEmpty() || !isFor(response.map().orElseThrow().sourceType(), response.map().orElseThrow().sourceUnitId())) {
            failRefresh();
            return;
        }
        UUID deferred = deferredRouteTarget;
        awaitingRefresh = false;
        refreshFailed = false;
        refreshRequestId = null;
        deferredRouteTarget = null;
        applyRefreshedMap(response.map().orElseThrow());
        if (deferred != null && deferred.equals(selectedUnitId)) requestRoute(deferred);
    }

    private void failRefresh() {
        awaitingRefresh = false;
        refreshFailed = true;
        refreshRequestId = null;
        deferredRouteTarget = null;
        pendingRouteTarget = null;
        routeReplyGuard.clear();
        unavailableRouteTarget = selectedUnitId;
        this.payload = this.payload.withRoutes(List.of());
    }

    private void applyRefreshedMap(SpaceUnitMapPayload payload) {
        refreshFailed = false;
        if (payload.mapId() != this.payload.mapId() || !isFor(payload.sourceType(), payload.sourceUnitId())) {
            pageAfter = null;
            nextPageAfter = null;
        }
        pendingPage = null;
        pendingRouteTarget = null;
        routeReplyGuard.clear();
        unavailableRouteTarget = null;
        pageReady = false;
        applyMapContents(payload);
    }

    public void applyRoutePayload(NexusTeleportRoutePayload route) {
        if (route == null || !isFor(route.sourceType(), route.sourceUnitId())
                || entryById(route.targetUnitId()) == null) {
            return;
        }
        this.payload = route.summary().available()
                ? this.payload.withRoutes(List.of(
                        new SpaceUnitMapPayload.TargetRoute(route.targetUnitId(), route.summary())))
                : this.payload.withRoutes(List.of());
        this.unavailableRouteTarget = route.summary().available() ? null : route.targetUnitId();
        if (route.targetUnitId().equals(this.pendingRouteTarget)) {
            this.pendingRouteTarget = null;
        }
    }

    public void applyRoutePayloadV2(dev.totem.nexus.network.NexusTeleportRouteV2Payload route) {
        if (route == null || !route.targetUnitId().equals(pendingRouteTarget)
                || !route.targetUnitId().equals(selectedUnitId)
                || !isFor(route.sourceType(), route.sourceUnitId()) || entryById(route.targetUnitId()) == null
                || !routeReplyGuard.consume(route.requestId(), route.targetUnitId())) return;
        if (route.summary().available()) refreshFailed = false;
        applyRoutePayload(new NexusTeleportRoutePayload(route.sourceType(), route.sourceUnitId(), route.targetUnitId(), route.summary()));
    }

    private void applyMapContents(SpaceUnitMapPayload payload) {
        UUID previousSelection = this.selectedUnitId;
        String previousDimension = this.activeDimension;
        this.payload = payload;
        this.dimensions = collectDimensions(payload);
        this.activeDimension = this.dimensions.contains(previousDimension)
                ? previousDimension
                : this.dimensions.contains(payload.sourceDimension())
                ? payload.sourceDimension()
                : this.dimensions.isEmpty() ? payload.sourceDimension() : this.dimensions.get(0);
        setSelectedUnitId(containsEntry(previousSelection) || payload.sourceUnitId().equals(previousSelection)
                ? previousSelection
                : payload.sourceUnitId());
        if (!canSelectTeleportDestination()) {
            this.activeDimension = payload.sourceDimension();
            setSelectedUnitId(payload.sourceUnitId());
        }
        this.listScrollIndex = Math.min(this.listScrollIndex, getMaxListScrollIndex());
        clampMapPan();
        syncSelectionWithFilters();
    }

    SpaceUnitMapPayload observerPayload() { return payload; }

    String observerVariant() {
        return switch (this.payload.interfaceType()) {
            case COMPASS -> "compass";
            case FILLED_MAP -> "map";
            case RECOVERY_COMPASS -> "recovery_compass";
            case BOOK -> "management";
        };
    }

    UUID observerSelectedUnitId() {
        return this.selectedUnitId;
    }

    boolean observerShowsMaterials() { return this.showMaterials; }

    void applyObserverMaterialView(boolean showMaterials) {
        if (!observerReadOnly()) return;
        this.showMaterials = showMaterials;
        updateButtonLayout();
    }

    public int effectiveMapScale() {
        var data=cachedMapData(); int nativeScale=data==null?0:data.scale;
        return observerReadOnly() && observedEffectiveScale>=0 ? Math.max(nativeScale,observedEffectiveScale)
                : NexusMapDetailClientState.effectiveScale(this.payload.mapId(),nativeScale);
    }
    void applyObserverMapExtent(int scale) {
        if (!observerReadOnly() || scale < -1 || scale > dev.totem.nexus.space.NexusMapExtent.MAX_SCALE)
            throw new IllegalArgumentException("Invalid observed extent");
        observedEffectiveScale=scale;
    }
    int observerMapZoom() { return this.mapZoom; }
    int observerMapPanX() { return this.mapPanX; }
    int observerMapPanY() { return this.mapPanY; }

    void applyObserverMapView(int zoom, int panX, int panY) {
        if (!observerReadOnly() || !hasMapVisualization()) {
            return;
        }
        this.mapZoom = Math.max(MIN_MAP_ZOOM, Math.min(MAX_MAP_ZOOM, zoom));
        this.mapPanX = panX;
        this.mapPanY = panY;
        clampMapPan();
    }

    void applyObserverSelection(UUID unitId) {
        if (!observerReadOnly() || unitId == null || !canSelectTeleportDestination()
                || !containsEntry(unitId)) {
            return;
        }
        setSelectedUnitId(unitId);
        if (hasDestinationList()) {
            ensureSelectedVisible();
        }
    }

    private static Component screenTitle(SpaceUnitMapPayload payload) {
        return Component.translatable(switch (payload.interfaceType()) {
            case COMPASS -> "container.totem.space_unit.compass";
            case FILLED_MAP -> "container.totem.space_unit.map";
            case RECOVERY_COMPASS -> "container.totem.space_unit.recovery_compass";
            case BOOK -> "container.totem.space_unit.management";
        });
    }

    private boolean hasMapVisualization() {
        return this.payload.interfaceType().hasMapVisualization();
    }

    private boolean canSelectTeleportDestination() {
        return this.payload.interfaceType().canSelectTeleportDestination();
    }

    private boolean hasDestinationList() {
        return this.payload.interfaceType().hasDestinationList();
    }

    @Override
    protected void init() {
        CURRENT = this;
        this.searchField = new EditBox(this.font, searchX(), controlsY(), searchWidth(), 18,
                Component.translatable("message.totem.space_unit.map_search"));
        this.searchField.setMaxLength(64);
        this.searchField.setValue(this.searchQuery);
        this.searchField.setHint(Component.translatable("message.totem.space_unit.map_search"));
        this.searchField.setResponder(value -> {
            this.searchQuery = value == null ? "" : value;
            this.listScrollIndex = 0;
            syncSelectionWithFilters();
        });
        this.addRenderableWidget(this.searchField);

        this.typeFilterButton = Button.builder(typeFilterText(), button -> cycleTypeFilter())
                .bounds(typeFilterX(), controlsY(), typeFilterWidth(), 18)
                .build();
        this.addRenderableWidget(this.typeFilterButton);

        this.friendFilterButton = Button.builder(friendFilterText(), button -> cycleFriendFilter())
                .bounds(friendFilterX(), controlsY(), friendFilterWidth(), 18)
                .build();
        this.addRenderableWidget(this.friendFilterButton);

        this.sortButton = Button.builder(sortModeText(), button -> cycleSortMode())
                .bounds(sortX(), controlsY(), sortWidth(), 18)
                .build();
        this.addRenderableWidget(this.sortButton);

        this.friendsButton = Button.builder(
                        Component.translatable("message.totem.space_unit.map_friends"),
                        button -> openFriendManagement())
                .bounds(friendsButtonX(), friendsButtonY(), friendsButtonWidth(), 18)
                .build();
        this.addRenderableWidget(this.friendsButton);

        this.materialButton = Button.builder(materialButtonText(), button -> toggleMaterialView())
                .bounds(materialButtonX(), friendsButtonY(), materialButtonWidth(), 18)
                .build();
        this.addRenderableWidget(this.materialButton);

        this.repairButton = Button.builder(Component.translatable("message.totem.space_unit.maintenance_repair"),
                        button -> requestSelectedMaintenance())
                .bounds(maintenanceButtonX(), maintenanceButtonY(), 78, 18)
                .build();
        this.addRenderableWidget(this.repairButton);

        this.arrayPreviewButton = Button.builder(arrayPreviewButtonText(), button -> toggleArrayPreview())
                .bounds(arrayPreviewButtonX(), maintenanceButtonY(), arrayPreviewButtonWidth(), 18)
                .tooltip(Tooltip.create(arrayPreviewTooltip()))
                .build();
        this.addRenderableWidget(this.arrayPreviewButton);

        this.buildSitesPreviewButton = Button.builder(buildSitesPreviewButtonText(), button -> toggleBuildSitesPreview())
                .bounds(buildSitesPreviewButtonX(), maintenanceButtonY(), buildSitesPreviewButtonWidth(), 18)
                .tooltip(Tooltip.create(buildSitesPreviewTooltip()))
                .build();
        this.addRenderableWidget(this.buildSitesPreviewButton);

        this.favoriteButton = Button.builder(favoriteButtonText(), button -> toggleSelectedFavorite())
                .bounds(favoriteButtonX(), favoriteButtonY(), favoriteButtonWidth(), 18)
                .build();
        this.addRenderableWidget(this.favoriteButton);

        this.visibilityButton = Button.builder(visibilityButtonText(), button -> toggleSelectedVisibility())
                .bounds(visibilityButtonX(), visibilityButtonY(), visibilityButtonWidth(), 18)
                .build();
        this.addRenderableWidget(this.visibilityButton);

        this.adminButton = Button.builder(
                        Component.translatable("message.totem.space_unit.map_admins"),
                        button -> requestAccessUpdate(ACCESS_ROLE_ADMINISTRATOR))
                .bounds(adminButtonX(), footerButtonY(), FOOTER_BUTTON_WIDTH, 18)
                .build();
        this.addRenderableWidget(this.adminButton);

        this.accessButton = Button.builder(
                        Component.translatable("message.totem.space_unit.map_allowed"),
                        button -> requestAccessUpdate(ACCESS_ROLE_ALLOWED))
                .bounds(accessButtonX(), footerButtonY(), FOOTER_BUTTON_WIDTH, 18)
                .build();
        this.addRenderableWidget(this.accessButton);

        this.renameButton = Button.builder(Component.translatable("message.totem.space_unit.map_rename"), button -> requestRename())
                .bounds(renameButtonX(), footerButtonY(), FOOTER_BUTTON_WIDTH, 18)
                .build();
        this.addRenderableWidget(this.renameButton);

        this.calibrateButton = Button.builder(Component.translatable("message.totem.space_unit.map_calibrate"), button -> requestCalibration())
                .bounds(calibrateButtonX(), footerButtonY(), FOOTER_BUTTON_WIDTH, 18)
                .build();
        this.addRenderableWidget(this.calibrateButton);

        this.teleportButton = Button.builder(Component.translatable("message.totem.space_unit.teleport_start"), button -> requestTeleport())
                .bounds(teleportButtonX(), footerButtonY(), FOOTER_BUTTON_WIDTH, 18)
                .build();
        this.addRenderableWidget(this.teleportButton);

        this.autoRouteButton = Button.builder(autoRouteButtonText(), button -> requestAutoRoute())
                .bounds(autoRouteButtonX(), footerButtonY(), FOOTER_BUTTON_WIDTH, 18)
                .tooltip(Tooltip.create(Component.translatable("message.totem.space_unit.route_auto_tooltip")))
                .build();
        this.addRenderableWidget(this.autoRouteButton);

        this.refreshButton = Button.builder(Component.translatable("message.totem.space_unit.map_refresh"), button -> requestRefresh())
                .bounds(refreshButtonX(), footerButtonY(), FOOTER_BUTTON_WIDTH, 18)
                .build();
        this.addRenderableWidget(this.refreshButton);

        this.doneButton = Button.builder(Component.translatable("gui.done"), button -> this.onClose())
                .bounds(doneButtonX(), footerButtonY(), FOOTER_BUTTON_WIDTH, 18)
                .build();
        this.addRenderableWidget(this.doneButton);
        updateButtonLayout();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor extractor) { int mouseX = extractor.mouseX(), mouseY = extractor.mouseY();
        extractor.fill(0, 0, this.width, this.height, 0xA0000000);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor extractor) { int mouseX = extractor.mouseX(), mouseY = extractor.mouseY();
        updateButtonLayout();
        int panelX = panelX();
        int panelY = panelY();
        int panelWidth = panelWidth();
        int panelHeight = panelHeight();

        extractor.fill(panelX, panelY, panelX + panelWidth, panelY + panelHeight, 0xEA16191D);
        extractor.outline(panelX, panelY, panelWidth, panelHeight, 0xFF657383);
        extractor.text(this.font, this.title, panelX + PANEL_PADDING, panelY + 9, 0xFFFFFFFF);
        int summaryX = panelX + PANEL_PADDING + 150;
        int summaryWidth = Math.max(0, materialButtonX() - summaryX - 8);
        if (summaryWidth > 26) {
            extractor.item(interfaceIcon(), summaryX, panelY + 1);
            if (isInside(mouseX, mouseY, summaryX, panelY + 1, 16, 16)) {
                extractor.setTooltipForNextFrame(interfaceTooltip(), mouseX, mouseY);
            }
            extractor.text(
                    this.font,
                    trimToWidth(sourceSummary(), summaryWidth - 18),
                    summaryX + 18,
                    panelY + 9,
                    0xFFB8C0C8
            );
        }

        if (this.showMaterials) {
            this.renderedMapLabels = List.of();
            drawMaterialPanel(extractor, mouseX, mouseY);
        } else if (!canSelectTeleportDestination()) {
            this.renderedMapLabels = List.of();
            drawManagementOnly(extractor, mouseX, mouseY);
        } else if (hasMapVisualization()) {
            drawMap(extractor, mouseX, mouseY);
            drawFooter(extractor, mouseX, mouseY);
        } else {
            this.renderedMapLabels = List.of();
            drawNodeList(extractor, mouseX, mouseY);
            drawFooter(extractor, mouseX, mouseY);
        }

        super.extractRenderState(extractor);
        if (refreshFailed) extractor.centeredText(this.font,
                Component.translatable("message.totem.space_unit.route_refresh_required"),
                panelX + panelWidth / 2, panelY + HEADER_HEIGHT, 0xFFFFA0A0);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (observerReadOnly()) return true;
        if (this.showMaterials) {
            if (selectMaterialFamilyAt(event.x(), event.y())) {
                return true;
            }
            if (selectMaintenanceTargetAt(event.x(), event.y())) {
                return true;
            }
            return super.mouseClicked(event, doubleClick);
        }
        if (!canSelectTeleportDestination()) {
            return super.mouseClicked(event, doubleClick);
        }

        if (hasMapVisualization()) {
            // Only an actionable widget under the pointer gets first refusal. An
            // unrelated focused child must not consume a map click/drag gesture.
            boolean overControl = children().stream().anyMatch(child ->
                    child instanceof AbstractWidget widget && widget.isVisible() && widget.active
                            && widget.isMouseOver(event.x(), event.y()));
            if (overControl && super.mouseClicked(event, doubleClick)) {
                return true;
            }
            boolean insideMap = isInside(event.x(), event.y(), mapX(), mapY(), mapWidth(), mapHeight());
            UUID mapHit = insideMap ? mapEntryAt(event.x(), event.y()) : null;

            // Outside actionable controls, commit selection only on release if
            // the drag threshold was not crossed.
            if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && insideMap) {
                this.mapDragging = true;
                this.mapDragDistance = 0.0D;
                this.pendingMapClickId = mapHit;
                return true;
            }
            // Keep favorite toggling on the secondary button only.
            if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT && mapHit != null) {
                selectMapDestination(mapHit, true);
                toggleFavorite(mapHit);
                return true;
            }
            return super.mouseClicked(event, doubleClick);
        }

        if (hasDestinationList()) {
            UUID rowHit = listEntryAt(event.x(), event.y());
            if (rowHit != null) {
                selectDestination(rowHit, true);
                if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT) {
                    toggleFavorite(rowHit);
                }
                return true;
            }
        }

        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (observerReadOnly()) return true;
        if (this.mapDragging && event.button() == InputConstants.MOUSE_BUTTON_LEFT && hasMapVisualization()) {
            this.mapDragDistance += Math.hypot(dragX, dragY);
            this.mapPanX += (int) Math.round(dragX);
            this.mapPanY += (int) Math.round(dragY);
            clampMapPan();
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (observerReadOnly()) return true;
        if (this.mapDragging && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            UUID clickId = this.pendingMapClickId;
            boolean select = this.mapDragDistance < MAP_CLICK_DRAG_THRESHOLD && clickId != null;
            this.mapDragging = false;
            this.mapDragDistance = 0.0D;
            this.pendingMapClickId = null;
            if (select) {
                selectMapRouteTarget(clickId, true);
            }
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (observerReadOnly()) return true;
        if (this.showMaterials) {
            List<SpaceUnitMapPayload.MaintenanceTarget> targets = selectedMaterial().maintenanceTargets();
            if (isInside(mouseX, mouseY, panelX() + PANEL_PADDING + 8, maintenanceListY(),
                    panelWidth() - PANEL_PADDING * 2 - 100, 80) && targets.size() > 5) {
                int maxStart = targets.size() - 5;
                this.maintenanceScrollIndex = verticalAmount < 0
                        ? Math.min(maxStart, this.maintenanceScrollIndex + 1)
                        : Math.max(0, this.maintenanceScrollIndex - 1);
                return true;
            }
            return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
        }
        if (hasMapVisualization()
                && isInside(mouseX, mouseY, mapX(), mapY(), mapWidth(), mapHeight())) {
            if (verticalAmount != 0.0D) {
                setMapZoomAt(this.mapZoom + (verticalAmount > 0.0D ? 1 : -1), mouseX, mouseY);
            }
            return true;
        }
        if (!hasDestinationList()) {
            return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
        }

        if (isInside(mouseX, mouseY, listX(), listY(), listWidth(), listHeight())) {
            if (verticalAmount < 0) {
                this.listScrollIndex = Math.min(getMaxListScrollIndex(), this.listScrollIndex + 1);
                return true;
            }
            if (verticalAmount > 0) {
                this.listScrollIndex = Math.max(0, this.listScrollIndex - 1);
                return true;
            }
        }

        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (observerReadOnly()) {
            return super.keyPressed(event);
        }
        if (!this.showMaterials && hasMapVisualization()) {
            if (event.key() == InputConstants.KEY_PAGEDOWN || event.key() == InputConstants.KEY_HOME) {
                requestDestinationPage(event.key() == InputConstants.KEY_HOME ? null : nextPageAfter);
                return true;
            }
            if (event.key() == InputConstants.KEY_EQUALS || event.key() == InputConstants.KEY_ADD) {
                setMapZoom(this.mapZoom + 1);
                return true;
            }
            if (event.key() == InputConstants.KEY_MINUS) {
                setMapZoom(this.mapZoom - 1);
                return true;
            }
            if ((event.modifiers() & InputConstants.MOD_SHIFT) != 0) {
                int step = 16;
                switch (event.key()) {
                    case InputConstants.KEY_LEFT -> this.mapPanX += step;
                    case InputConstants.KEY_RIGHT -> this.mapPanX -= step;
                    case InputConstants.KEY_UP -> this.mapPanY += step;
                    case InputConstants.KEY_DOWN -> this.mapPanY -= step;
                    default -> step = 0;
                }
                if (step != 0) {
                    clampMapPan();
                    return true;
                }
            }
        }
        if (!this.showMaterials && canSelectTeleportDestination()
                && (this.searchField == null || !this.searchField.isFocused())) {
            int direction = switch (event.key()) {
                case InputConstants.KEY_LEFT, InputConstants.KEY_UP -> -1;
                case InputConstants.KEY_RIGHT, InputConstants.KEY_DOWN -> 1;
                default -> 0;
            };
            if (direction != 0 && cycleSelectedDestination(direction)) {
                return true;
            }
        }
        return super.keyPressed(event);
    }

    private boolean cycleSelectedDestination(int direction) {
        List<SpaceUnitMapPayload.Entry> entries = selectionEntries();
        if (entries.isEmpty()) {
            return false;
        }
        int selectedIndex = -1;
        for (int index = 0; index < entries.size(); index++) {
            if (entries.get(index).id().equals(this.selectedUnitId)) {
                selectedIndex = index;
                break;
            }
        }
        int nextIndex = Math.floorMod(selectedIndex + direction, entries.size());
        if (hasMapVisualization()) {
            selectMapDestination(entries.get(nextIndex).id(), true);
        } else {
            selectDestination(entries.get(nextIndex).id(), true);
        }
        if (hasDestinationList()) {
            ensureSelectedVisible();
        }
        return true;
    }

    private void setSelectedUnitId(UUID unitId) {
        if (!java.util.Objects.equals(this.selectedUnitId, unitId)) {
            this.pendingRouteTarget = null;
            this.routeReplyGuard.clear();
            this.deferredRouteTarget = null;
        }
        this.selectedUnitId = unitId;
    }

    private void selectDestination(UUID unitId, boolean narrate) {
        setSelectedUnitId(unitId);
        requestRoute(unitId);
        narrateSelection(unitId, narrate);
    }

    private void selectMapDestination(UUID unitId, boolean narrate) {
        setSelectedUnitId(unitId);
        NexusTeleportRouteSummary route = selectedRouteSummary();
        if (route == null) {
            this.payload = this.payload.withRoutes(List.of());
        }
        if (!unitId.equals(this.unavailableRouteTarget)) {
            this.unavailableRouteTarget = null;
        }
        narrateSelection(unitId, narrate);
    }

    private void selectMapRouteTarget(UUID unitId, boolean narrate) {
        this.lastClickedRouteTarget = unitId;
        selectMapDestination(unitId, narrate);
    }

    private void narrateSelection(UUID unitId, boolean narrate) {
        if (!narrate || this.minecraft == null) {
            return;
        }
        SpaceUnitMapPayload.Entry entry = entryById(unitId);
        if (entry != null) {
            this.minecraft.getNarrator().saySystemNow(Component.translatable(
                    "message.totem.space_unit.destination_selected",
                    nexusName(entry.name())));
        }
    }

    private void requestAutoRoute() {
        if (!autoRouteActionable()) {
            return;
        }
        requestRoute(this.lastClickedRouteTarget);
    }

    private void requestRoute(UUID unitId) {
        this.pendingRouteTarget = null;
        this.routeReplyGuard.clear();
        if (observerReadOnly() || unitId == null || unitId.equals(this.payload.sourceUnitId())) return;
        SpaceUnitMapPayload.Entry entry = entryById(unitId);
        if (entry == null || !entry.canTeleport()) return;
        if (awaitingRefresh) {
            this.deferredRouteTarget = unitId;
            this.pendingRouteTarget = unitId;
            return;
        }
        if (!ClientPlayNetworking.canSend(dev.totem.nexus.network.RequestNexusTeleportRouteV2Payload.TYPE)) {
            this.payload = this.payload.withRoutes(List.of());
            this.unavailableRouteTarget = unitId;
            return;
        }
        this.pendingRouteTarget = unitId;
        UUID requestId = UUID.randomUUID();
        this.routeReplyGuard.begin(requestId, unitId);
        this.unavailableRouteTarget = null;
        ClientPlayNetworking.send(new dev.totem.nexus.network.RequestNexusTeleportRouteV2Payload(
                requestId, this.payload.sourceType(), this.payload.sourceUnitId(), unitId));
    }

    private void setMapZoom(int zoom) {
        this.mapZoom = Math.max(MIN_MAP_ZOOM, Math.min(MAX_MAP_ZOOM, zoom));
        clampMapPan();
        if (this.minecraft != null) {
            this.minecraft.getNarrator().saySystemNow(Component.translatable(
                    "message.totem.space_unit.map_zoom_narration", this.mapZoom * 100));
        }
    }

    private void setMapZoomAt(int zoom, double anchorX, double anchorY) {
        MapRenderArea before = mapRenderArea();
        int previousZoom = this.mapZoom;

        setMapZoom(zoom);
        if (this.mapZoom == previousZoom) {
            return;
        }

        int scale = baseMapScale() * this.mapZoom;
        int renderedSize = VANILLA_MAP_SIZE * scale;
        int centeredX = mapX() + (mapWidth() - renderedSize) / 2;
        int centeredY = mapY() + (mapHeight() - renderedSize) / 2;
        this.mapPanX = MapPointerTransform.anchoredPan(anchorX, before.x(), before.scale(), centeredX, scale);
        this.mapPanY = MapPointerTransform.anchoredPan(anchorY, before.y(), before.scale(), centeredY, scale);
        clampMapPan();
    }

    private void clampMapPan() {
        if (!hasMapVisualization()) {
            this.mapZoom = MIN_MAP_ZOOM;
            this.mapPanX = 0;
            this.mapPanY = 0;
            return;
        }
        int baseScale = baseMapScale();
        int renderedSize = VANILLA_MAP_SIZE * baseScale * this.mapZoom;
        var data=cachedMapData();
        if(data!=null && effectiveMapScale()>data.scale) {
            this.mapPanX=MapPointerTransform.clampExtendedPan(this.mapPanX,renderedSize,mapWidth(),data.centerX,data.scale,effectiveMapScale());
            this.mapPanY=MapPointerTransform.clampExtendedPan(this.mapPanY,renderedSize,mapHeight(),data.centerZ,data.scale,effectiveMapScale());
        } else if(data==null && observerReadOnly() && observedEffectiveScale>=0) {
            this.mapPanX=Math.clamp(this.mapPanX,-MapPointerTransform.MAX_EXTENDED_PAN,MapPointerTransform.MAX_EXTENDED_PAN);
            this.mapPanY=Math.clamp(this.mapPanY,-MapPointerTransform.MAX_EXTENDED_PAN,MapPointerTransform.MAX_EXTENDED_PAN);
        } else {
            this.mapPanX = MapPointerTransform.clampPan(this.mapPanX, renderedSize, mapWidth());
            this.mapPanY = MapPointerTransform.clampPan(this.mapPanY, renderedSize, mapHeight());
        }
    }

    private List<SpaceUnitMapPayload.Entry> selectionEntries() {
        return hasMapVisualization() ? mapPresentationEntries() : entriesForActiveDimension();
    }

    private void requestRefresh() {
        if (observerReadOnly() || awaitingRefresh) return;
        pendingRouteTarget = null;
        routeReplyGuard.clear();
        deferredRouteTarget = null;
        this.payload = this.payload.withRoutes(List.of());
        if (!ClientPlayNetworking.canSend(dev.totem.nexus.network.RequestNexusRefreshV2Payload.TYPE)) {
            failRefresh();
            return;
        }
        awaitingRefresh = true;
        refreshFailed = false;
        refreshRequestId = UUID.randomUUID();
        refreshDeadline = pageTicks + REFRESH_TIMEOUT_TICKS;
        unavailableRouteTarget = null;
        UUID target = selectedUnitId == null ? this.payload.sourceUnitId() : selectedUnitId;
        ClientPlayNetworking.send(new dev.totem.nexus.network.RequestNexusRefreshV2Payload(
                refreshRequestId, this.payload.sourceType(), this.payload.sourceUnitId(), target));
    }

    private void requestTeleport() {
        SpaceUnitMapPayload.Entry selected = selectedEntry();
        if (selected == null || !selected.canTeleport() || !routeReadyForTeleport()) {
            return;
        }

        NexusTeleportRouteSummary route = selectedRouteSummary();
        if (route != null && ClientPlayNetworking.canSend(AcceptNexusTeleportRoutePayload.TYPE)) {
            ClientPlayNetworking.send(new AcceptNexusTeleportRoutePayload(selected.id(), route.fingerprint()));
            this.onClose();
        }
    }

    private void requestCalibration() {
        SpaceUnitMapPayload.Entry selected = selectedEntry();
        if (selected == null || !canCalibrate(selected)) {
            return;
        }

        if (ClientPlayNetworking.canSend(CalibrateSpaceUnitPayload.TYPE)) {
            ClientPlayNetworking.send(new CalibrateSpaceUnitPayload(
                    this.payload.sourceType(),
                    this.payload.sourceUnitId(),
                    selected.id()
            ));
        }
    }

    private void requestRename() {
        SpaceUnitMapPayload.Entry selected = selectedEntry();
        if (selected == null || !canRename(selected) || this.minecraft == null) {
            return;
        }

        this.minecraft.setScreenAndShow(new RenameSpaceUnitScreen(selected));
    }

    private void sendRename(UUID targetUnitId, String name) {
        if (ClientPlayNetworking.canSend(RenameSpaceUnitPayload.TYPE)) {
            ClientPlayNetworking.send(new RenameSpaceUnitPayload(
                    this.payload.sourceType(),
                    this.payload.sourceUnitId(),
                    targetUnitId,
                    name
            ));
        }
    }

    private void requestAccessUpdate(String role) {
        SpaceUnitMapPayload.Entry selected = selectedEntry();
        if (selected == null || !canManageAccess(selected, role) || this.minecraft == null) {
            return;
        }

        this.minecraft.setScreenAndShow(new NexusAccessScreen(this, this.payload.sourceType(), this.payload.sourceUnitId(), selected.id(), role));
    }

    private void openFriendManagement() {
        if (this.minecraft != null) {
            this.minecraft.setScreenAndShow(new NexusSpaceUnitFriendsScreen(this, null));
        }
    }

    private void sendAccessUpdate(UUID targetUnitId, String role, String playerName, boolean enabled) {
        if (ClientPlayNetworking.canSend(UpdateSpaceUnitAccessPayload.TYPE)) {
            ClientPlayNetworking.send(new UpdateSpaceUnitAccessPayload(
                    this.payload.sourceType(),
                    this.payload.sourceUnitId(),
                    targetUnitId,
                    role,
                    playerName,
                    enabled
            ));
        }
    }

    private void toggleSelectedFavorite() {
        SpaceUnitMapPayload.Entry selected = selectedEntry();
        if (selected != null && canFavorite(selected)) {
            requestFavorite(selected, !selected.favorite());
        }
    }

    private void toggleFavorite(UUID unitId) {
        SpaceUnitMapPayload.Entry entry = entryById(unitId);
        if (entry != null && canFavorite(entry)) {
            requestFavorite(entry, !entry.favorite());
        }
    }

    private void requestFavorite(SpaceUnitMapPayload.Entry entry, boolean favorite) {
        if (ClientPlayNetworking.canSend(ToggleSpaceUnitFavoritePayload.TYPE)) {
            ClientPlayNetworking.send(new ToggleSpaceUnitFavoritePayload(
                    this.payload.sourceType(),
                    this.payload.sourceUnitId(),
                    entry.id(),
                    favorite
            ));
        }
    }

    private void toggleSelectedVisibility() {
        SpaceUnitMapPayload.Entry selected = selectedEntry();
        if (selected == null || !canChangeVisibility(selected)) {
            return;
        }

        String nextVisibility = switch (selected.visibility()) {
            case "private" -> "friends";
            case "friends" -> "public";
            default -> "private";
        };
        if (ClientPlayNetworking.canSend(UpdateSpaceUnitVisibilityPayload.TYPE)) {
            ClientPlayNetworking.send(new UpdateSpaceUnitVisibilityPayload(
                    this.payload.sourceType(),
                    this.payload.sourceUnitId(),
                    selected.id(),
                    nextVisibility
            ));
        }
    }

    private void cycleTypeFilter() {
        this.typeFilter = this.typeFilter.next();
        this.listScrollIndex = 0;
        syncSelectionWithFilters();
        updateControlMessages();
    }

    private void cycleFriendFilter() {
        this.friendFilter = this.friendFilter.next();
        this.listScrollIndex = 0;
        syncSelectionWithFilters();
        updateControlMessages();
    }

    private void cycleSortMode() {
        this.sortMode = this.sortMode.next();
        this.listScrollIndex = 0;
        ensureSelectedVisible();
        updateControlMessages();
    }

    private void toggleMaterialView() {
        this.showMaterials = !this.showMaterials;
        updateButtonLayout();
    }

    private boolean canPreviewSelectedArray() {
        SpaceUnitMapPayload.Entry entry = selectedEntry();
        if (entry == null || !"lodestone".equals(entry.type())
                || !entry.dimension().equals(this.payload.sourceDimension())) return false;
        if (!"player".equals(this.payload.sourceType())) return entry.id().equals(this.payload.sourceUnitId());
        // Conservative UI hint from the server snapshot; the server checks the live position again.
        long dx = (long) entry.x() - this.payload.sourceX();
        long dy = (long) entry.y() - this.payload.sourceY();
        long dz = (long) entry.z() - this.payload.sourceZ();
        return dx * dx + dy * dy + dz * dz <= 64;
    }

    private void toggleArrayPreview() {
        if (observerReadOnly() || !canPreviewSelectedArray()) return;
        if (ClientPlayNetworking.canSend(RequestTeleportArrayVisualizationPayload.TYPE)) {
            NexusArrayVisualizationClient.toggleArray("lodestone", this.selectedUnitId);
        }
    }

    private void toggleBuildSitesPreview() {
        if (observerReadOnly() || !canPreviewSelectedArray()) return;
        if (ClientPlayNetworking.canSend(RequestTeleportArrayVisualizationPayload.TYPE)) {
            NexusArrayVisualizationClient.toggleBuildSites("lodestone", this.selectedUnitId);
        }
    }

    private Component arrayPreviewButtonText() {
        boolean enabled = NexusArrayVisualizationClient.isArrayEnabledFor(this.selectedUnitId);
        return Component.translatable(compactOverlayButtons()
                ? enabled
                ? "message.totem.space_unit.array_preview_hide_compact"
                : "message.totem.space_unit.array_preview_show_compact"
                : enabled
                ? "message.totem.space_unit.array_preview_hide"
                : "message.totem.space_unit.array_preview_show");
    }

    private Component buildSitesPreviewButtonText() {
        boolean enabled = NexusArrayVisualizationClient.isBuildSitesEnabledFor(this.selectedUnitId);
        return Component.translatable(compactOverlayButtons()
                ? enabled
                ? "message.totem.space_unit.build_sites_hide_compact"
                : "message.totem.space_unit.build_sites_show_compact"
                : enabled
                ? "message.totem.space_unit.build_sites_hide"
                : "message.totem.space_unit.build_sites_show");
    }

    private Component arrayPreviewTooltip() {
        Component unavailable = visualizationUnavailableTooltip();
        return unavailable == null ? Component.translatable("message.totem.space_unit.array_preview_hint") : unavailable;
    }

    private Component buildSitesPreviewTooltip() {
        Component unavailable = visualizationUnavailableTooltip();
        return unavailable == null
                ? Component.translatable("message.totem.space_unit.build_sites_hint")
                : unavailable;
    }

    private Component visualizationUnavailableTooltip() {
        if (observerReadOnly()) {
            return Component.translatable("message.totem.space_unit.array_preview_observer");
        }
        if (selectedEntry() == null || !"lodestone".equals(selectedEntry().type())) {
            return Component.translatable("message.totem.space_unit.array_preview_lodestone_only");
        }
        if (!canPreviewSelectedArray()) {
            return Component.translatable("message.totem.space_unit.array_preview_source_only");
        }
        if (!ClientPlayNetworking.canSend(RequestTeleportArrayVisualizationPayload.TYPE)) {
            return Component.translatable("message.totem.space_unit.array_preview_unavailable");
        }
        return null;
    }

    /** Package-visible visual-test hook; production input still uses the Material button. */
    void showMaterialDiagnosticsForVisualTest() {
        this.showMaterials = true;
    }

    /** Package-visible proof that Observer relays cannot activate the visualization request. */
    boolean arrayPreviewButtonsActiveForVisualTest() {
        return arrayPreviewButton != null && arrayPreviewButton.isVisible() && arrayPreviewButton.active
                && buildSitesPreviewButton != null && buildSitesPreviewButton.isVisible() && buildSitesPreviewButton.active;
    }

    boolean arrayPreviewButtonDisabledForVisualTest() {
        return this.arrayPreviewButton != null
                && this.arrayPreviewButton.isVisible()
                && !this.arrayPreviewButton.active
                && this.buildSitesPreviewButton != null
                && this.buildSitesPreviewButton.isVisible()
                && !this.buildSitesPreviewButton.active;
    }

    /** Package-visible layout proof for native buttons at reduced GUI width. */
    boolean overlayButtonsDoNotOverlapForVisualTest() {
        int panelLeft = panelX() + PANEL_PADDING;
        int reservedRight = panelX() + panelWidth() - PANEL_PADDING - 94;
        int materialTitleRight = panelLeft + 10 + this.font.width(trimToWidth(
                Component.translatable("message.totem.space_unit.material_title",
                        selectedEntry() == null ? this.payload.sourceName() : selectedEntry().name()).getString(),
                materialTitleAvailableWidth()));
        return maintenanceButtonX() >= panelLeft
                && materialTitleAvailableWidth() > 0
                && materialTitleRight <= maintenanceButtonX() - 6
                && maintenanceButtonX() + maintenanceButtonWidth() + 4 <= arrayPreviewButtonX()
                && arrayPreviewButtonX() + arrayPreviewButtonWidth() + 4 <= buildSitesPreviewButtonX()
                && buildSitesPreviewButtonX() + buildSitesPreviewButtonWidth() + 4 <= reservedRight;
    }

    /** Package-visible semantic proof that a non-map interface exposes only its bound source. */
    boolean managementOnlyPresentationForVisualTest() {
        return !canSelectTeleportDestination()
                && this.selectedUnitId.equals(this.payload.sourceUnitId())
                && entriesForActiveDimension().size() <= 1
                && this.searchField != null && !this.searchField.isVisible()
                && this.typeFilterButton != null && !this.typeFilterButton.isVisible()
                && this.teleportButton != null && !this.teleportButton.isVisible();
    }

    /** Package-visible proof that the compass uses the list without entering the map path. */
    boolean compassTeleportPresentationForVisualTest() {
        return hasDestinationList()
                && !hasMapVisualization()
                && this.searchField != null && this.searchField.isVisible()
                && this.typeFilterButton != null && this.typeFilterButton.isVisible()
                && this.teleportButton != null && this.teleportButton.isVisible();
    }

    /** Package-visible proof that a Nexus map has no destination-list presentation. */
    boolean mapOnlyTeleportPresentationForVisualTest() {
        return hasMapVisualization()
                && !hasDestinationList()
                && this.searchField != null && !this.searchField.isVisible()
                && this.typeFilterButton != null && !this.typeFilterButton.isVisible()
                && this.teleportButton != null && this.teleportButton.isVisible()
                && mapWidth() == panelWidth() - PANEL_PADDING * 2;
    }

    UUID selectedUnitIdForVisualTest() {
        return this.selectedUnitId;
    }

    boolean teleportButtonActiveForVisualTest() {
        return this.teleportButton != null
                && this.teleportButton.isVisible()
                && this.teleportButton.active;
    }

    boolean autoRouteButtonActiveForVisualTest() {
        return this.autoRouteButton != null
                && this.autoRouteButton.isVisible()
                && this.autoRouteButton.active;
    }

    int[] autoRouteButtonCenterForVisualTest() {
        return this.autoRouteButton == null
                ? new int[0]
                : new int[]{
                        this.autoRouteButton.getX() + this.autoRouteButton.getWidth() / 2,
                        this.autoRouteButton.getY() + this.autoRouteButton.getHeight() / 2};
    }

    NexusMapRoutePath.Resolution routePathForVisualTest() {
        return selectedRoutePath();
    }

    List<String> routePresentationForVisualTest() {
        NexusTeleportRouteSummary route = selectedRouteSummary();
        return route == null ? List.of() : routePresentation(route);
    }

    boolean staleRoutePresentationForVisualTest() {
        return selectedRouteIsStale()
                && this.teleportButton != null
                && this.teleportButton.isVisible()
                && !this.teleportButton.active;
    }

    AcceptNexusTeleportRoutePayload routeAcceptanceForVisualTest() {
        SpaceUnitMapPayload.Entry selected = selectedEntry();
        NexusTeleportRouteSummary route = selectedRouteSummary();
        return selected == null || route == null
                ? null
                : new AcceptNexusTeleportRoutePayload(selected.id(), route.fingerprint());
    }

    int[] teleportButtonCenterForVisualTest() {
        return this.teleportButton == null
                ? new int[0]
                : new int[]{
                        this.teleportButton.getX() + this.teleportButton.getWidth() / 2,
                        this.teleportButton.getY() + this.teleportButton.getHeight() / 2};
    }

    int[] mapEntryCenterForVisualTest(UUID unitId) {
        MapItemSavedData mapData = cachedMapData();
        SpaceUnitMapPayload.Entry entry = entryById(unitId);
        if (mapData == null || entry == null) {
            return new int[0];
        }
        var position = destinationPoint(entry);
        return position == null ? new int[0] : new int[]{position.x(), position.y()};
    }

    /** Package-visible interaction proof for native map zoom and pan state. */
    int[] mapViewForVisualTest() {
        return new int[]{this.mapZoom, this.mapPanX, this.mapPanY};
    }

    /** Package-visible interaction point guaranteed to remain inside the map viewport. */
    int[] mapViewportCenterForVisualTest() {
        return new int[]{mapX() + mapWidth() / 2, mapY() + mapHeight() / 2};
    }

    int[] mapViewportForVisualTest() {
        return new int[]{mapX(), mapY(), mapWidth(), mapHeight(), baseMapScale()};
    }

    /** Package-visible transform probe for cursor-anchored zoom regression coverage. */
    double[] mapPixelAtForVisualTest(double screenX, double screenY) {
        MapRenderArea area = mapRenderArea();
        return new double[]{
                (screenX - area.x()) / area.scale(),
                (screenY - area.y()) / area.scale()
        };
    }

    /** Package-visible semantic proof for the explicit Observer/client cache-miss presentation. */
    boolean mapDataUnavailableForVisualTest() {
        return hasMapVisualization() && cachedMapData() == null;
    }

    /** Package-visible proof that the production draw path emitted visible, non-overlapping map labels. */
    boolean renderedMapLabelsForVisualTest(List<String> expectedNames) {
        if (!this.renderedMapLabels.stream().map(MapLabelLayout::text).toList().equals(expectedNames)) {
            return false;
        }
        for (int index = 0; index < this.renderedMapLabels.size(); index++) {
            MapLabelLayout label = this.renderedMapLabels.get(index);
            if (!label.inside(mapLabelBounds())) {
                return false;
            }
            for (int other = index + 1; other < this.renderedMapLabels.size(); other++) {
                if (label.overlaps(this.renderedMapLabels.get(other))) {
                    return false;
                }
            }
        }
        return !this.renderedMapLabels.isEmpty();
    }

    private Component materialButtonText() {
        if (!this.showMaterials) {
            return Component.translatable("message.totem.space_unit.map_materials");
        }
        return Component.translatable(hasMapVisualization()
                ? "message.totem.space_unit.map_view"
                : hasDestinationList()
                ? "message.totem.space_unit.compass_view"
                : "message.totem.space_unit.management_view");
    }

    private void drawMaterialPanel(GuiGraphicsExtractor extractor, int mouseX, int mouseY) {
        SpaceUnitMapPayload.MaterialSummary material = selectedMaterial();
        int x = panelX() + PANEL_PADDING;
        int y = panelY() + HEADER_HEIGHT + 6;
        int width = panelWidth() - PANEL_PADDING * 2;
        int height = panelHeight() - HEADER_HEIGHT - FOOTER_HEIGHT + 2;
        extractor.fill(x, y, x + width, y + height, 0xC0101419);
        extractor.outline(x, y, width, height, 0xFF3F4A56);

        String selectedName = selectedEntry() == null ? this.payload.sourceName() : selectedEntry().name();
        String materialTitle = Component.translatable(
                "message.totem.space_unit.material_title", selectedName).getString();
        extractor.text(this.font, trimToWidth(materialTitle, materialTitleAvailableWidth()),
                x + 10, y + 9, 0xFFFFFFFF);
        extractor.text(this.font, Component.translatable(
                "message.totem.space_unit.material_subtitle", material.profileRevision()),
                x + 10, y + 22, 0xFF9EAFBE);

        SpaceUnitMapPayload.Entry selected = selectedEntry();
        if (selected != null) {
            extractor.text(this.font, trimToWidth(Component.translatable(
                    "message.totem.space_unit.material_route_summary",
                    selected.finalFoodCost(), selected.amethystCost(), seconds(selected.prepareTicks()),
                    selected.maxHorizontalDeviation(), selected.structureWearChancePercent()).getString(), width - 20),
                    x + 10, y + 35, 0xFFB8D9F3);
        }
        List<MaterialMetric> metrics = List.of(
                new MaterialMetric(Component.translatable("message.totem.space_unit.material_capacity",
                        material.effectiveCapacity(), material.rawStructuralBlocks()), 0),
                new MaterialMetric(Component.translatable("message.totem.space_unit.material_reach", material.maximumReachedDistance()), 0),
                new MaterialMetric(Component.translatable("message.totem.space_unit.material_stability", signed(material.stability())), material.stability()),
                new MaterialMetric(Component.translatable("message.totem.space_unit.material_accuracy", signed(material.arrivalAccuracy())), material.arrivalAccuracy()),
                new MaterialMetric(Component.translatable("message.totem.space_unit.material_lock", signed(material.targetLock())), material.targetLock()),
                new MaterialMetric(Component.translatable("message.totem.space_unit.material_safety", signed(material.arrivalSafety())), material.arrivalSafety()),
                new MaterialMetric(Component.translatable("message.totem.space_unit.material_wear", signed(material.wearResistance())), material.wearResistance()),
                new MaterialMetric(Component.translatable("message.totem.space_unit.material_maintenance", signed(material.maintenanceEfficiency())), material.maintenanceEfficiency()),
                new MaterialMetric(Component.translatable("message.totem.space_unit.material_interference", signed(material.interferenceResistance())), material.interferenceResistance()),
                new MaterialMetric(Component.translatable("message.totem.space_unit.material_food", signed(material.foodEfficiency())), material.foodEfficiency()),
                new MaterialMetric(Component.translatable("message.totem.space_unit.material_phase", signed(material.phaseSpeed())), material.phaseSpeed()),
                new MaterialMetric(Component.translatable("message.totem.space_unit.material_cooldown", signed(material.cooldownRecovery())), material.cooldownRecovery()),
                new MaterialMetric(Component.translatable("message.totem.space_unit.material_load", signed(material.routeLoadCapacity())), material.routeLoadCapacity()),
                new MaterialMetric(Component.translatable("message.totem.space_unit.material_catalyst", signed(material.crossDimensionCatalystUnits())), material.crossDimensionCatalystUnits())
        );
        int columnWidth = Math.max(100, (width - 24) / 2);
        for (int index = 0; index < metrics.size(); index++) {
            int column = index % 2;
            int row = index / 2;
            int metricX = x + 10 + column * columnWidth;
            int metricY = y + 52 + row * 15;
            MaterialMetric metric = metrics.get(index);
            extractor.text(this.font, trimToWidth(metric.label().getString(), columnWidth - 8), metricX, metricY,
                    material.rawStructuralBlocks() == 0 ? 0xFF8D98A4 : signedColor(metric.value()));
        }

        int mapsY = y + 166;
        SpaceUnitMapPayload.FamilyContribution expandedFamily = expandedMaterialFamily(material);
        String familyLabel = expandedFamily == null
                ? materialMapText(material.familyCounts(), false)
                : expandedFamily.family() + " ×" + expandedFamily.blockCount();
        extractor.text(this.font, trimToWidth(Component.translatable(
                "message.totem.space_unit.material_families", familyLabel).getString(), width - 20),
                x + 10, mapsY, expandedFamily == null ? 0xFFB8D9F3 : 0xFFFFD166);
        if (!material.familyContributions().isEmpty()
                && isInside(mouseX, mouseY, x + 8, mapsY - 2, width - 16, 14)) {
            extractor.setTooltipForNextFrame(
                    Component.translatable("message.totem.space_unit.material_families_hint"), mouseX, mouseY);
        }
        int detailOffset = expandedFamily == null ? 0 : 16;
        if (expandedFamily != null) {
            extractor.text(this.font, trimToWidth(materialContributionText(expandedFamily), width - 20),
                    x + 10, mapsY + 16, contributionColor(expandedFamily));
        }
        String affinityText = selected == null
                ? Component.translatable("message.totem.space_unit.material_affinity",
                materialMapText(material.dimensionAffinity(), true)).getString()
                : Component.translatable("message.totem.space_unit.material_route_affinity",
                materialMapText(this.payload.sourceMaterial().dimensionAffinity(), true),
                materialMapText(material.dimensionAffinity(), true)).getString();
        extractor.text(this.font, trimToWidth(affinityText, width - 20),
                x + 10, mapsY + 16 + detailOffset, 0xFFD9C394);
        if (material.rawStructuralBlocks() == 0) {
            extractor.text(this.font, Component.translatable("message.totem.space_unit.material_empty"),
                    x + 10, mapsY + 42 + detailOffset, 0xFFFFD166);
        }
        drawMaintenanceTargets(extractor, material, x, mapsY + 42 + detailOffset, width, mouseX, mouseY);
    }

    private void drawMaintenanceTargets(
            GuiGraphicsExtractor extractor,
            SpaceUnitMapPayload.MaterialSummary material,
            int x,
            int y,
            int width,
            int mouseX,
            int mouseY) {
        List<SpaceUnitMapPayload.MaintenanceTarget> targets = material.maintenanceTargets();
        if (targets.isEmpty()) {
            return;
        }
        extractor.text(this.font, Component.translatable(
                "message.totem.space_unit.maintenance_targets", material.maintenanceItemCost()),
                x + 10, y, 0xFFFFD166);
        int rowY = y + 14;
        int visible = Math.min(5, targets.size());
        int start = Math.min(this.maintenanceScrollIndex, Math.max(0, targets.size() - visible));
        for (int row = 0; row < visible; row++) {
            int index = start + row;
            SpaceUnitMapPayload.MaintenanceTarget target = targets.get(index);
            boolean selected = index == selectedMaintenanceIndex();
            boolean hovered = isInside(mouseX, mouseY, x + 8, rowY, width - 100, 14);
            extractor.fill(x + 8, rowY, x + width - 92, rowY + 14,
                    selected ? 0xFF4B3D24 : hovered ? 0xFF343029 : 0x8020252B);
            extractor.outline(x + 8, rowY, width - 100, 14, selected ? 0xFFFFD166 : 0xFF4B5663);
            String line = Component.translatable("message.totem.space_unit.maintenance_target_row",
                    target.x(), target.y(), target.z(), target.family()).getString();
            extractor.text(this.font, trimToWidth(line, width - 112), x + 12, rowY + 3, 0xFFE8EDF2);
            rowY += 16;
        }
    }

    private SpaceUnitMapPayload.MaterialSummary selectedMaterial() {
        SpaceUnitMapPayload.Entry selected = selectedEntry();
        return selected == null ? this.payload.sourceMaterial() : selected.material();
    }

    private SpaceUnitMapPayload.FamilyContribution expandedMaterialFamily(SpaceUnitMapPayload.MaterialSummary material) {
        if (this.expandedMaterialFamily == null) {
            return null;
        }
        return material.familyContributions().stream()
                .filter(contribution -> this.expandedMaterialFamily.equals(contribution.family()))
                .findFirst()
                .orElse(null);
    }

    private boolean selectMaterialFamilyAt(double mouseX, double mouseY) {
        SpaceUnitMapPayload.MaterialSummary material = selectedMaterial();
        if (material.familyContributions().isEmpty()) {
            return false;
        }
        int x = panelX() + PANEL_PADDING;
        int y = panelY() + HEADER_HEIGHT + 6 + 166;
        int width = panelWidth() - PANEL_PADDING * 2;
        if (!isInside(mouseX, mouseY, x + 8, y - 2, width - 16, 14)) {
            return false;
        }
        List<SpaceUnitMapPayload.FamilyContribution> families = material.familyContributions();
        int current = -1;
        for (int index = 0; index < families.size(); index++) {
            if (families.get(index).family().equals(this.expandedMaterialFamily)) {
                current = index;
                break;
            }
        }
        this.expandedMaterialFamily = families.get((current + 1) % families.size()).family();
        return true;
    }

    private String materialContributionText(SpaceUnitMapPayload.FamilyContribution contribution) {
        if (contribution.attributes().isEmpty()) {
            return Component.translatable("message.totem.space_unit.material_empty").getString();
        }
        return contribution.attributes().entrySet().stream()
                .sorted(java.util.Map.Entry.comparingByKey())
                .map(entry -> shortMaterialAttribute(entry.getKey()) + " " + signed(entry.getValue()))
                .reduce((left, right) -> left + " · " + right)
                .orElse("--");
    }

    private static String shortMaterialAttribute(String attribute) {
        return switch (attribute) {
            case "structure_capacity" -> "capacity";
            case "scan_expansion_radius" -> "scan";
            case "arrival_accuracy" -> "accuracy";
            case "arrival_safety" -> "safety";
            case "wear_resistance" -> "wear";
            case "maintenance_efficiency" -> "maintenance";
            case "interference_resistance" -> "interference";
            case "food_efficiency" -> "food";
            case "phase_speed" -> "phase";
            case "cooldown_recovery" -> "recovery";
            case "route_load_capacity" -> "load";
            case "cross_dimension_catalyst_units" -> "catalyst";
            default -> attribute;
        };
    }

    private static int contributionColor(SpaceUnitMapPayload.FamilyContribution contribution) {
        int total = contribution.attributes().values().stream().mapToInt(Integer::intValue).sum();
        return signedColor(total);
    }

    private int selectedMaintenanceIndex() {
        int size = selectedMaterial().maintenanceTargets().size();
        if (size == 0) {
            return -1;
        }
        this.selectedMaintenanceIndex = Math.max(0, Math.min(this.selectedMaintenanceIndex, size - 1));
        return this.selectedMaintenanceIndex;
    }

    private boolean selectMaintenanceTargetAt(double mouseX, double mouseY) {
        SpaceUnitMapPayload.MaterialSummary material = selectedMaterial();
        if (material.maintenanceTargets().isEmpty()) {
            return false;
        }
        int x = panelX() + PANEL_PADDING;
        int y = maintenanceListY();
        int width = panelWidth() - PANEL_PADDING * 2;
        int visible = Math.min(5, material.maintenanceTargets().size());
        int start = Math.min(this.maintenanceScrollIndex, Math.max(0, material.maintenanceTargets().size() - visible));
        for (int row = 0; row < visible; row++) {
            if (isInside(mouseX, mouseY, x + 8, y + row * 16, width - 100, 14)) {
                this.selectedMaintenanceIndex = start + row;
                return true;
            }
        }
        return false;
    }

    private void requestSelectedMaintenance() {
        SpaceUnitMapPayload.MaintenanceTarget target = selectedMaintenanceTarget();
        if (target == null || !ClientPlayNetworking.canSend(RepairSpaceUnitPayload.TYPE)) {
            return;
        }
        SpaceUnitMapPayload.Entry selected = selectedEntry();
        UUID targetUnitId = selected == null ? this.payload.sourceUnitId() : selected.id();
        ClientPlayNetworking.send(new RepairSpaceUnitPayload(
                this.payload.sourceType(), this.payload.sourceUnitId(), targetUnitId,
                target.x(), target.y(), target.z()
        ));
    }

    private SpaceUnitMapPayload.MaintenanceTarget selectedMaintenanceTarget() {
        List<SpaceUnitMapPayload.MaintenanceTarget> targets = selectedMaterial().maintenanceTargets();
        int index = selectedMaintenanceIndex();
        return index < 0 || index >= targets.size() ? null : targets.get(index);
    }

    private static String signed(int value) {
        return value > 0 ? "+" + value : Integer.toString(value);
    }

    private static int signedColor(int value) {
        return value > 0 ? 0xFF8BD9A0 : value < 0 ? 0xFFE36A6A : 0xFFE0E6EC;
    }

    private record MaterialMetric(Component label, int value) {
    }

    private String materialMapText(java.util.Map<String, Integer> values, boolean showSign) {
        if (values.isEmpty()) {
            return "--";
        }
        return values.entrySet().stream()
                .sorted(java.util.Map.Entry.comparingByKey())
                .map(entry -> shortDimension(entry.getKey()) + " ×"
                        + (showSign ? signed(entry.getValue()) : entry.getValue()))
                .reduce((left, right) -> left + ", " + right)
                .orElse("--");
    }

    private void drawDimensionTabs(GuiGraphicsExtractor extractor, int mouseX, int mouseY) {
        int x = panelX() + PANEL_PADDING;
        int y = panelY() + HEADER_HEIGHT;
        int maxRight = panelX() + panelWidth() - PANEL_PADDING;

        for (String dimension : this.dimensions) {
            int tabWidth = Math.min(132, Math.max(64, this.font.width(shortDimension(dimension)) + 18));
            if (x + tabWidth > maxRight) {
                extractor.text(this.font, Component.translatable("message.totem.space_unit.map_more_dimensions"), x + 4, y + 6, 0xFF9AA3AD);
                return;
            }

            boolean active = dimension.equals(this.activeDimension);
            boolean hovered = isInside(mouseX, mouseY, x, y, tabWidth, 18);
            extractor.fill(x, y, x + tabWidth, y + 18, active ? 0xFF304154 : hovered ? 0xFF27313D : 0xFF20262E);
            extractor.outline(x, y, tabWidth, 18, active ? 0xFF78A6D6 : 0xFF4B5663);
            extractor.text(this.font, trimToWidth(shortDimension(dimension), tabWidth - 10), x + 5, y + 5, active ? 0xFFFFFFFF : 0xFFC8D0D8);
            x += tabWidth + 4;
        }
    }

    private void drawMap(GuiGraphicsExtractor extractor, int mouseX, int mouseY) {
        int x = mapX();
        int y = mapY();
        int width = mapWidth();
        int height = mapHeight();
        extractor.fill(x, y, x + width, y + height, 0xFF0E1115);
        extractor.outline(x, y, width, height, 0xFF3F4A56);
        MapItemSavedData cached = cachedMapData();
        if (cached == null) {
            this.renderedMapLabels = List.of();
            Component unavailable = Component.translatable("message.totem.space_unit.map_data_unavailable");
            Component detail = Component.translatable("message.totem.space_unit.map_data_unavailable_detail");
            extractor.centeredText(this.font, unavailable, x + width / 2, y + height / 2 - 10, 0xFFFFD166);
            extractor.centeredText(this.font, trimToWidth(detail.getString(), Math.max(1, width - 16)),
                    x + width / 2, y + height / 2 + 6, 0xFFB8C0C8);
            return;
        }

        MapId mapId = new MapId(this.payload.mapId());
        MapItemSavedData transientData = transientMapData(cached);
        MapRenderArea area = mapRenderArea();
        extractor.enableScissor(x + 1, y + 1, x + width - 1, y + height - 1);
        extractor.pose().pushMatrix();
        extractor.pose().translate(area.x(), area.y());
        extractor.pose().scale(area.scale(), area.scale());
        this.minecraft.getMapRenderer().extractRenderState(mapId, transientData, this.mapRenderState);
        extractor.map(this.mapRenderState);
        extractor.pose().popMatrix();
        extractor.disableScissor();
        drawSelectedRoute(extractor);
        drawDestinationMarkers(extractor, mouseX, mouseY);
        drawTransientMapLabels(extractor, cached, area);
        drawMapNavigationHint(extractor);
    }

    int navigationHintTop() { return mapY() + mapHeight() - this.font.lineHeight * 2 - 8; }

    private void drawMapNavigationHint(GuiGraphicsExtractor extractor) {
        String hint = Component.translatable(
                "message.totem.space_unit.map_navigation_hint", this.mapZoom * 100).getString();
        hint = trimToWidth(hint, Math.max(1, mapWidth() - 16));
        int textWidth = this.font.width(hint);
        int x = mapX() + 6;
        int y = navigationHintTop();
        extractor.fill(x - 2, y - 2, x + textWidth + 2, y + this.font.lineHeight, 0xB0000000);
        extractor.text(this.font, hint, x, y, 0xFFD8E5F2, true);
        String paging = trimToWidth(Component.translatable("message.totem.space_unit.map_paging_hint").getString(),
                Math.max(1, mapWidth() - 16));
        y += this.font.lineHeight + 3;
        extractor.fill(x - 2, y - 2, x + this.font.width(paging) + 2, y + this.font.lineHeight, 0xB0000000);
        extractor.text(this.font, paging, x, y, 0xFFD8E5F2, true);
    }

    private void drawManagementOnly(GuiGraphicsExtractor extractor, int mouseX, int mouseY) {
        int x = panelX() + PANEL_PADDING;
        int y = panelY() + HEADER_HEIGHT + 6;
        int width = panelWidth() - PANEL_PADDING * 2;
        int height = panelHeight() - HEADER_HEIGHT - FOOTER_HEIGHT;
        extractor.fill(x, y, x + width, y + height, 0xC0101419);
        extractor.outline(x, y, width, height, 0xFF3F4A56);
        extractor.item(interfaceIcon(), x + 12, y + 12);
        if (isInside(mouseX, mouseY, x + 12, y + 12, 16, 16)) {
            extractor.setTooltipForNextFrame(interfaceTooltip(), mouseX, mouseY);
        }
        extractor.text(this.font, Component.translatable("message.totem.space_unit.management_only"),
                x + 36, y + 10, 0xFFFFFFFF);
        extractor.text(this.font,
                trimToWidth(Component.translatable("message.totem.space_unit.management_only_detail").getString(),
                        width - 48),
                x + 36, y + 23, 0xFFB8C0C8);

        int contentBottom = y + height - 8;
        int hintY = contentBottom - this.font.lineHeight;
        int bonusY = hintY - this.font.lineHeight * 2;
        int summaryY = bonusY - this.font.lineHeight * 2;
        int interfaceY = summaryY - this.font.lineHeight * 2;
        int sourceY = interfaceY - this.font.lineHeight * 2;
        SpaceUnitMapPayload.Entry source = sourceEntry();
        String sourceName = source == null ? displayNexusName(this.payload.sourceName()) : displayNexusName(source.name());
        extractor.text(this.font, Component.translatable("message.totem.space_unit.management_bound_source", sourceName),
                x + 14, sourceY, 0xFFFFD166);
        extractor.text(this.font, Component.translatable("message.totem.space_unit.management_interface",
                        Component.translatable(interfaceNameKey())),
                x + 14, interfaceY, 0xFFE0E6EC);
        if (source != null) {
            extractor.text(this.font, trimToWidth(managementSummary(source), width - 28),
                    x + 14, summaryY, 0xFFB8D9F3);
            extractor.text(this.font, Component.translatable(source.interfaceBonusMessageKey()),
                    x + 14, bonusY, source.interfaceBonusActive() ? 0xFF8BD9A0 : 0xFF93A4B5);
        } else {
            extractor.text(this.font, Component.translatable("message.totem.space_unit.management_source_unavailable"),
                    x + 14, summaryY, 0xFFFFD166);
        }
        String controlsHint = Component.translatable("message.totem.space_unit.management_controls_hint").getString();
        extractor.text(this.font, trimToWidth(controlsHint, width - 28),
                x + 14, hintY, 0xFFB8C0C8);
    }

    private void drawTransientMapLabels(
            GuiGraphicsExtractor extractor, MapItemSavedData mapData, MapRenderArea area) {
        List<MapLabelLayout> labels = layoutTransientMapLabels(mapData, area);
        this.renderedMapLabels = List.copyOf(labels);
        if (labels.isEmpty()) {
            return;
        }

        MapLabelBounds bounds = mapLabelBounds();
        extractor.nextStratum();
        extractor.enableScissor(bounds.left(), bounds.top(), bounds.right(), bounds.bottom());
        for (MapLabelLayout label : labels) {
            extractor.fill(label.x() - 1, label.y() - 1,
                    label.x() + label.width() + 1, label.y() + this.font.lineHeight,
                    0xB0000000);
            extractor.text(this.font, label.text(), label.x(), label.y(), 0xFFFFFFFF, true);
        }
        extractor.disableScissor();
    }

    private List<MapLabelLayout> layoutTransientMapLabels(MapItemSavedData mapData, MapRenderArea area) {
        MapLabelBounds bounds = mapLabelBounds();
        int availableWidth = bounds.right() - bounds.left();
        int availableHeight = bounds.bottom() - bounds.top();
        if (availableWidth < 12 || availableHeight < this.font.lineHeight) {
            return List.of();
        }

        int maxLabelWidth = Math.max(8, Math.min(88, availableWidth - 4));
        List<MapLabelLayout> result = new ArrayList<>();
        for (SpaceUnitMapPayload.Entry entry : mapPresentationEntries()) {
            var position = destinationPoint(entry);
            if (position == null) {
                continue;
            }
            String text = trimToWidth(displayNexusName(entry.name()), maxLabelWidth);
            int textWidth = this.font.width(text);
            if (text.isEmpty() || textWidth <= 0) {
                continue;
            }

            int markerX = position.x();
            int markerY = position.y();
            if (markerX < bounds.left() || markerX >= bounds.right()
                    || markerY < bounds.top() || markerY >= bounds.bottom()) {
                continue;
            }
            MapLabelLayout label = chooseMapLabelLayout(text, textWidth, markerX, markerY, bounds, result);
            if (label != null) {
                result.add(label);
            }
        }
        return result;
    }

    private MapLabelLayout chooseMapLabelLayout(
            String text,
            int textWidth,
            int markerX,
            int markerY,
            MapLabelBounds bounds,
            List<MapLabelLayout> occupied) {
        int centeredY = markerY - this.font.lineHeight / 2;
        int centeredX = markerX - textWidth / 2;
        int[][] candidates = {
                {markerX + 5, centeredY},
                {markerX - textWidth - 5, centeredY},
                {centeredX, markerY + 5},
                {centeredX, markerY - this.font.lineHeight - 5}
        };
        for (int[] candidate : candidates) {
            MapLabelLayout layout = constrainedMapLabel(text, textWidth, candidate[0], candidate[1], bounds);
            if (!layout.contains(markerX, markerY) && occupied.stream().noneMatch(layout::overlaps)) {
                return layout;
            }
        }

        int step = this.font.lineHeight + 2;
        for (int distance = step; distance < bounds.bottom() - bounds.top(); distance += step) {
            for (int direction : new int[]{1, -1}) {
                MapLabelLayout layout = constrainedMapLabel(
                        text, textWidth, markerX + 5, centeredY + distance * direction, bounds);
                if (!layout.contains(markerX, markerY) && occupied.stream().noneMatch(layout::overlaps)) {
                    return layout;
                }
            }
        }
        return null;
    }

    private MapLabelLayout constrainedMapLabel(
            String text, int textWidth, int x, int y, MapLabelBounds bounds) {
        int constrainedX = Math.max(bounds.left(), Math.min(bounds.right() - textWidth, x));
        int constrainedY = Math.max(bounds.top(), Math.min(bounds.bottom() - this.font.lineHeight, y));
        return new MapLabelLayout(text, constrainedX, constrainedY, textWidth, this.font.lineHeight);
    }

    private MapLabelBounds mapLabelBounds() {
        return new MapLabelBounds(mapX() + 2, mapY() + 26,
                mapX() + mapWidth() - 2, navigationHintTop() - 3);
    }

    private MapItemSavedData cachedMapData() {
        if (!hasMapVisualization() || this.minecraft == null || this.minecraft.level == null) {
            return null;
        }
        return this.minecraft.level.getMapData(new MapId(this.payload.mapId()));
    }

    private MapItemSavedData transientMapData(MapItemSavedData cached) {
        MapItemSavedData result = MapItemSavedData.createForClient(cached.scale, cached.locked, cached.dimension);
        System.arraycopy(cached.colors, 0, result.colors, 0, Math.min(cached.colors.length, result.colors.length));
        List<MapDecoration> decorations = new ArrayList<>();
        for (MapDecoration decoration : cached.getDecorations()) {
            decorations.add(decoration);
        }
        result.addClientSideDecorations(List.copyOf(decorations));
        return result;
    }

    private List<SpaceUnitMapPayload.Entry> mapPresentationEntries() {
        return this.payload.entries();
    }

    private MapDestinationProjection.Point destinationPoint(SpaceUnitMapPayload.Entry entry) {
        var data = cachedMapData();
        if (data == null) return null;
        var area = mapRenderArea();
        return MapDestinationProjection.project(entry.x(), entry.z(),
                entry.dimension().equals(data.dimension.identifier().toString()), data.centerX, data.centerZ,
                data.scale, area.x(), area.y(), area.scale(), mapX() + 8, mapY() + 28,
                mapX() + mapWidth() - 9, navigationHintTop() - 9);
    }

    private NexusMapRoutePath.Resolution selectedRoutePath() {
        NexusTeleportRouteSummary route = selectedRouteSummary();
        SpaceUnitMapPayload.Entry selected = selectedEntry();
        if (route == null || selected == null) {
            return null;
        }
        return NexusMapRoutePath.resolve(
                this.payload.sourceUnitId(),
                route.relays().stream().map(NexusTeleportRouteSummary.Relay::id).toList(),
                selected.id(),
                id -> {
                    SpaceUnitMapPayload.Entry entry = entryById(id);
                    return entry == null ? null : new NexusMapRoutePath.RouteNode(entry.id(), entry.dimension());
                });
    }

    private void drawSelectedRoute(GuiGraphicsExtractor extractor) {
        NexusMapRoutePath.Resolution path = selectedRoutePath();
        if (path == null) {
            return;
        }
        int drawnEdges = 0;
        extractor.nextStratum();
        extractor.enableScissor(mapX() + 1, mapY() + 1, mapX() + mapWidth() - 1, mapY() + mapHeight() - 1);
        for (NexusMapRoutePath.Edge edge : path.edges()) {
            SpaceUnitMapPayload.Entry source = entryById(edge.sourceId());
            SpaceUnitMapPayload.Entry target = entryById(edge.targetId());
            MapDestinationProjection.Point sourcePoint = source == null ? null : destinationPoint(source);
            MapDestinationProjection.Point targetPoint = target == null ? null : destinationPoint(target);
            if (sourcePoint == null || targetPoint == null
                    || sourcePoint.otherDimension() || targetPoint.otherDimension()) {
                continue;
            }
            drawRouteLine(extractor, sourcePoint.x(), sourcePoint.y(), targetPoint.x(), targetPoint.y());
            drawnEdges++;
        }
        extractor.disableScissor();
        if (drawnEdges < path.totalEdges()) {
            String partial = Component.translatable("message.totem.space_unit.route_map_partial").getString();
            int partialX = mapX() + mapWidth() - this.font.width(partial) - 6;
            int partialY = mapY() + 6;
            extractor.fill(partialX - 2, partialY - 2,
                    mapX() + mapWidth() - 3, partialY + this.font.lineHeight, 0xB0000000);
            extractor.text(this.font, partial, partialX, partialY, 0xFFFFD166, true);
        }
    }

    private static void drawRouteLine(
            GuiGraphicsExtractor extractor, int sourceX, int sourceY, int targetX, int targetY) {
        int x = sourceX;
        int y = sourceY;
        int deltaX = Math.abs(targetX - sourceX);
        int deltaY = Math.abs(targetY - sourceY);
        int stepX = sourceX < targetX ? 1 : -1;
        int stepY = sourceY < targetY ? 1 : -1;
        int error = deltaX - deltaY;
        while (true) {
            extractor.fill(x - 1, y - 1, x + 2, y + 2, 0xD020252B);
            extractor.fill(x, y, x + 1, y + 1, 0xFFFFD166);
            if (x == targetX && y == targetY) {
                return;
            }
            int doubledError = error * 2;
            if (doubledError > -deltaY) {
                error -= deltaY;
                x += stepX;
            }
            if (doubledError < deltaX) {
                error += deltaX;
                y += stepY;
            }
        }
    }

    private void drawDestinationMarkers(GuiGraphicsExtractor extractor, int mouseX, int mouseY) {
        UUID hovered = mapEntryAt(mouseX, mouseY);
        extractor.nextStratum();
        // Selection renders last so a cycled overlapping destination remains visible.
        var entries = new ArrayList<>(mapPresentationEntries());
        entries.sort(Comparator.comparing(entry -> entry.id().equals(this.selectedUnitId)));
        for (var entry : entries) {
            var point = destinationPoint(entry);
            if (point == null) continue;
            var type = entry.id().equals(this.selectedUnitId) ? MapDecorationTypes.TARGET_POINT
                    : point.otherDimension() ? MapDecorationTypes.TARGET_X
                    : point.edge() ? MapDecorationTypes.PLAYER_OFF_MAP
                    : entry.id().equals(this.payload.sourceUnitId()) ? MapDecorationTypes.BLUE_MARKER : MapDecorationTypes.RED_MARKER;
            var decoration = new MapDecoration(type, (byte) 0, (byte) 0, (byte) 0, Optional.empty());
            var state = ((NexusMapRendererInvoker) (Object) this.minecraft.getMapRenderer())
                    .totem$extractDecorationRenderState(decoration);
            if (state != null && state.atlasSprite != null)
                extractor.blitSprite(GuiPipeline.TEXTURED, state.atlasSprite, point.x() - 4, point.y() - 4, 8, 8);
            if (entry.id().equals(hovered)) {
                extractor.setTooltipForNextFrame(Component.translatable(point.otherDimension()
                        ? "message.totem.space_unit.map_destination_dimension"
                        : point.edge() ? "message.totem.space_unit.map_destination_edge"
                        : "message.totem.space_unit.map_destination_marker",
                        nexusName(entry.name()), shortDimension(entry.dimension())), mouseX, mouseY);
            }
        }
    }

    private MapRenderArea mapRenderArea() {
        int scale = baseMapScale() * this.mapZoom;
        int renderedSize = VANILLA_MAP_SIZE * scale;
        return new MapRenderArea(
                mapX() + (mapWidth() - renderedSize) / 2 + this.mapPanX,
                mapY() + (mapHeight() - renderedSize) / 2 + this.mapPanY,
                scale);
    }

    private int baseMapScale() {
        return Math.max(1, Math.min(mapWidth() - 2, mapHeight() - 2) / VANILLA_MAP_SIZE);
    }

    private Component nexusName(String name) {
        return name == null || name.isBlank()
                ? Component.translatable("message.totem.space_unit.map_unnamed_nexus")
                : Component.literal(name.strip());
    }

    private String displayNexusName(String name) {
        return nexusName(name).getString();
    }

    private record MapRenderArea(int x, int y, int scale) { }
    private record MapLabelBounds(int left, int top, int right, int bottom) { }
    private record MapLabelLayout(String text, int x, int y, int width, int height) {
        private boolean contains(int pointX, int pointY) {
            return pointX >= this.x && pointX < this.x + this.width
                    && pointY >= this.y && pointY < this.y + this.height;
        }

        private boolean overlaps(MapLabelLayout other) {
            return this.x - 2 < other.x + other.width
                    && this.x + this.width + 2 > other.x
                    && this.y - 2 < other.y + other.height
                    && this.y + this.height + 2 > other.y;
        }

        private boolean inside(MapLabelBounds bounds) {
            return this.x >= bounds.left && this.y >= bounds.top
                    && this.x + this.width <= bounds.right
                    && this.y + this.height <= bounds.bottom;
        }
    }

    private void drawNodeList(GuiGraphicsExtractor extractor, int mouseX, int mouseY) {
        int x = listX();
        int y = listY();
        int width = listWidth();
        int height = listHeight();
        extractor.fill(x, y, x + width, y + height, 0x80101010);
        extractor.outline(x, y, width, height, 0xFF3F4A56);
        List<SpaceUnitMapPayload.Entry> entries = entriesForActiveDimension();
        String nodeTitle = Component.translatable("message.totem.space_unit.map_nodes", entries.size()).getString();
        int titleWidth = Math.max(0, visibilityButtonX() - x - 12);
        if (titleWidth > 8) {
            extractor.text(this.font, trimToWidth(nodeTitle, titleWidth), x + 8, y + 7, 0xFFFFFFFF);
        }

        int rowsVisible = visibleListRows();
        int start = Math.min(this.listScrollIndex, Math.max(0, entries.size() - rowsVisible));
        int rowY = y + LIST_HEADER_HEIGHT;
        for (int i = start; i < entries.size() && i < start + rowsVisible; i++) {
            SpaceUnitMapPayload.Entry entry = entries.get(i);
            boolean selected = entry.id().equals(this.selectedUnitId);
            boolean hovered = isInside(mouseX, mouseY, x + 4, rowY, width - 12, ROW_HEIGHT - 4);
            extractor.fill(x + 4, rowY, x + width - 8, rowY + ROW_HEIGHT - 4,
                    selected ? 0xFF2D3F54 : hovered ? 0xC02A2F36 : 0x9020252B);
            extractor.outline(x + 4, rowY, width - 12, ROW_HEIGHT - 4, selected ? 0xFF78A6D6 : 0xFF343D47);
            extractor.fill(x + 10, rowY + 8, x + 18, rowY + 16, colorForType(entry.type()));
            extractor.text(this.font, trimToWidth(favoritePrefix(entry) + entry.name(), width - 40), x + 24, rowY + 5, 0xFFFFFFFF);
            extractor.text(this.font, entrySummary(entry), x + 24, rowY + 17, 0xFFB8C0C8);
            rowY += ROW_HEIGHT;
        }

        if (entries.isEmpty()) {
            extractor.text(this.font,
                    trimToWidth(Component.translatable("message.totem.space_unit.map_dimension_empty").getString(),
                            Math.max(1, width - 16)),
                    x + 8, y + 28, 0xFFFFC857);
        } else if (entries.size() > rowsVisible) {
            drawScrollBar(extractor, x + width - 5, y + LIST_HEADER_HEIGHT,
                    Math.max(1, height - LIST_HEADER_HEIGHT - LIST_ROW_BOTTOM_GAP),
                    entries.size(), rowsVisible, start);
        }
    }

    private void drawFooter(GuiGraphicsExtractor extractor, int mouseX, int mouseY) {
        SpaceUnitMapPayload.Entry selected = selectedEntry();
        int x = panelX() + PANEL_PADDING;
        int y = panelY() + panelHeight() - FOOTER_HEIGHT + 6;
        int firstButtonX = firstFooterButtonX();
        int width = Math.max(36, firstButtonX - x - 8);
        String title = selected == null
                ? Component.translatable("message.totem.space_unit.map_source_footer", this.payload.sourceName()).getString()
                : Component.translatable(
                        "message.totem.space_unit.map_selected_footer",
                        selected.name(),
                        localizedType(selected.type()),
                        selected.dimension(),
                        selected.x(),
                        selected.y(),
                        selected.z()).getString();
        extractor.text(this.font, trimToWidth(title, width), x, y, 0xFFE0E6EC);

        if (selected == null) {
            return;
        }

        NexusTeleportRouteSummary route = selectedRouteSummary();
        if (route != null) {
            drawRouteSummary(extractor, route, x, y - 34, panelWidth() - PANEL_PADDING * 2, mouseX, mouseY);
        } else if (selectedRouteIsStale()) {
            drawStaleRouteWarning(extractor, x, y - 14, panelWidth() - PANEL_PADDING * 2);
        }
        drawQuoteIcons(extractor, selected, x, y + 11, width, mouseX, mouseY);
        if (!selected.canTeleport() && selected.blockedReason() != null && !selected.blockedReason().isBlank()) {
            extractor.text(this.font, trimToWidth(Component.translatable(selected.blockedReason()).getString(), width),
                    x, y + 30, 0xFFFFD166);
        } else {
            extractor.text(this.font, trimToWidth(interfaceFooterSummary(selected), width), x, y + 30,
                    selected.interfaceBonusActive() ? 0xFF8BD9A0 : 0xFF93A4B5);
        }
    }

    private void drawStaleRouteWarning(GuiGraphicsExtractor extractor, int x, int y, int width) {
        String warning = Component.translatable("message.totem.space_unit.route_refresh_required").getString();
        extractor.fill(x - 4, y - 3, x + width + 4, y + 10, 0xE6332A18);
        extractor.outline(x - 4, y - 3, width + 8, 13, 0xFFB9973E);
        extractor.text(this.font, trimToWidth(warning, width), x, y, 0xFFFFD166);
    }

    private void drawRouteSummary(
            GuiGraphicsExtractor extractor,
            NexusTeleportRouteSummary route,
            int x,
            int y,
            int width,
            int mouseX,
            int mouseY) {
        List<String> lines = routePresentation(route);
        int lineHeight = 10;
        extractor.fill(x - 4, y - 3, x + width + 4, y + lines.size() * lineHeight + 2, 0xE61B222A);
        extractor.outline(x - 4, y - 3, width + 8, lines.size() * lineHeight + 5, 0xFF4E7185);
        for (int index = 0; index < lines.size(); index++) {
            String line = lines.get(index);
            extractor.text(this.font, trimToWidth(line, width), x, y + index * lineHeight,
                    index == 0 ? 0xFF78C8E8 : 0xFFB8C0C8);
        }
        if (isInside(mouseX, mouseY, x, y, width, lines.size() * lineHeight)) {
            extractor.setTooltipForNextFrame(Component.literal(String.join("\n", lines)), mouseX, mouseY);
        }
    }

    private List<String> routePresentation(NexusTeleportRouteSummary route) {
        String kind = Component.translatable(route.relays().isEmpty()
                ? "message.totem.space_unit.route_direct"
                : "message.totem.space_unit.route_relayed", route.relays().size()).getString();
        if (!route.relays().isEmpty()) {
            String relayNames = String.join(" → ", route.relays().stream()
                    .map(NexusTeleportRouteSummary.Relay::name)
                    .toList());
            kind += " · " + Component.translatable("message.totem.space_unit.route_relay", relayNames).getString();
        }
        String time = Component.translatable(
                "message.totem.space_unit.route_time",
                seconds(route.selectedDurationTicks()),
                seconds(route.directDurationTicks())).getString();
        String interference = Component.translatable(
                "message.totem.space_unit.route_interference",
                route.aggregateInterferenceTicks()).getString();
        String cost = Component.translatable(
                "message.totem.space_unit.route_cost",
                route.foodCost(), route.amethystShards()).getString();
        String risk = Component.translatable(
                "message.totem.space_unit.route_risk",
                route.damageChancePercent(),
                route.worstHorizontalDeviation(),
                Math.round(route.weakestStability() * 100.0D)).getString();
        return List.of(kind, time + " · " + interference, cost + " · " + risk);
    }

    private NexusTeleportRouteSummary selectedRouteSummary() {
        if (this.selectedUnitId == null) return null;
        return this.payload.routes().stream()
                .filter(route -> route.targetUnitId().equals(this.selectedUnitId))
                .map(SpaceUnitMapPayload.TargetRoute::summary)
                .findFirst()
                .orElse(null);
    }

    private boolean selectedRouteIsStale() {
        SpaceUnitMapPayload.Entry selected = selectedEntry();
        return selected != null
                && selected.canTeleport()
                && (selected.id().equals(this.pendingRouteTarget)
                || selected.id().equals(this.unavailableRouteTarget)
                || !this.payload.routes().isEmpty())
                && selectedRouteSummary() == null;
    }

    private boolean autoRouteActionable() {
        if (observerReadOnly() || !hasMapVisualization() || this.lastClickedRouteTarget == null
                || !this.lastClickedRouteTarget.equals(this.selectedUnitId)
                || this.lastClickedRouteTarget.equals(this.payload.sourceUnitId())
                || this.pendingRouteTarget != null) {
            return false;
        }
        SpaceUnitMapPayload.Entry target = entryById(this.lastClickedRouteTarget);
        return target != null && target.canTeleport();
    }

    private boolean routeReadyForTeleport() {
        if (awaitingRefresh || selectedRouteIsStale()) {
            return false;
        }
        return selectedRouteSummary() != null;
    }

    private Component autoRouteButtonText() {
        return Component.translatable(this.pendingRouteTarget != null
                && this.pendingRouteTarget.equals(this.lastClickedRouteTarget)
                ? "message.totem.space_unit.route_auto_pending"
                : "message.totem.space_unit.route_auto");
    }

    private void drawQuoteIcons(
            GuiGraphicsExtractor extractor,
            SpaceUnitMapPayload.Entry entry,
            int x,
            int y,
            int width,
            int mouseX,
            int mouseY) {
        List<QuoteMetric> metrics = List.of(
                new QuoteMetric(
                        new ItemStack(Items.SPYGLASS),
                        distanceMetricValue(entry),
                        Component.translatable("message.totem.space_unit.metric.distance", distanceText(entry))),
                new QuoteMetric(
                        new ItemStack(Items.GOLDEN_CARROT),
                        comparisonValue(entry.baseFoodCost(), entry.finalFoodCost()),
                        Component.translatable(
                                "message.totem.space_unit.metric.food_quote",
                                entry.baseFoodCost(),
                                entry.finalFoodCost(),
                                entry.saturationCost(),
                                entry.hungerCost(),
                                entry.foodPointsNeeded(),
                                entry.safeFoodPointsAvailable())),
                new QuoteMetric(
                        new ItemStack(Items.COOKED_BEEF),
                        Integer.toString(entry.hungerCost()),
                        Component.translatable("message.totem.space_unit.metric.hunger", entry.hungerCost())),
                new QuoteMetric(
                        new ItemStack(Items.BREAD),
                        entry.foodPointsNeeded() + "/" + entry.safeFoodPointsAvailable(),
                        Component.translatable("message.totem.space_unit.metric.food",
                                entry.foodPointsNeeded(), entry.safeFoodPointsAvailable())),
                new QuoteMetric(
                        new ItemStack(Items.AMETHYST_SHARD),
                        entry.amethystCost() + "/" + entry.amethystAvailable(),
                        Component.translatable("message.totem.space_unit.metric.amethyst_breakdown",
                                entry.baseAmethystCost(), signed(entry.sourceCatalysts()),
                                signed(entry.targetCatalysts()), signed(entry.catalystDiscount()),
                                entry.amethystCost() + "/" + entry.amethystAvailable())),
                new QuoteMetric(
                        new ItemStack(Items.CLOCK),
                        comparisonValue(seconds(entry.basePrepareTicks()), seconds(entry.prepareTicks())),
                        Component.translatable(
                                "message.totem.space_unit.metric.time_quote",
                                seconds(entry.basePrepareTicks()),
                                seconds(entry.prepareTicks()))),
                new QuoteMetric(
                        new ItemStack(Items.COMPASS),
                        Long.toString(Math.round(entry.resonance() * 100.0D)),
                        Component.translatable("message.totem.space_unit.metric.stability",
                                Math.round(entry.resonance() * 100.0D))),
                new QuoteMetric(
                        new ItemStack(Items.ENDER_PEARL),
                        comparisonValue(
                                entry.baseMaxHorizontalDeviation(),
                                entry.maxHorizontalDeviation()),
                        Component.translatable(
                                "message.totem.space_unit.metric.drift_quote",
                                entry.baseMaxHorizontalDeviation(),
                                entry.maxHorizontalDeviation())),
                new QuoteMetric(
                        new ItemStack(Items.CRACKED_STONE_BRICKS),
                        comparisonPercentValue(
                                entry.baseStructureWearChancePercent(),
                                entry.structureWearChancePercent()),
                        Component.translatable(
                                "message.totem.space_unit.metric.wear_quote",
                                entry.baseStructureWearChancePercent(),
                                entry.structureWearChancePercent()))
        );

        int cursorX = x;
        int maxX = x + width;
        boolean compact = quoteMetricsWidth(metrics, false) > width;
        for (QuoteMetric metric : metrics) {
            cursorX = drawQuoteMetric(extractor, cursorX, y, maxX, mouseX, mouseY, metric, compact);
        }
    }

    private int quoteMetricsWidth(List<QuoteMetric> metrics, boolean compact) {
        int width = 0;
        for (int i = 0; i < metrics.size(); i++) {
            if (i > 0) {
                width += 4;
            }
            width += quoteMetricWidth(metrics.get(i), compact);
        }
        return width;
    }

    private int quoteMetricWidth(QuoteMetric metric, boolean compact) {
        if (compact) {
            return 18;
        }
        return Math.max(27, 19 + this.font.width(metric.value()));
    }

    private int drawQuoteMetric(
            GuiGraphicsExtractor extractor,
            int x,
            int y,
            int maxX,
            int mouseX,
            int mouseY,
            QuoteMetric metric,
            boolean compact) {
        int metricWidth = quoteMetricWidth(metric, compact);
        if (x + metricWidth > maxX) {
            return x;
        }

        extractor.fill(x, y, x + metricWidth, y + 18, 0x6020252B);
        extractor.outline(x, y, metricWidth, 18, 0xFF3F4A56);
        extractor.item(metric.icon(), x + 1, y + 1);
        if (!compact) {
            extractor.text(this.font, metric.value(), x + 17, y + 6, 0xFFE8EDF2);
        }
        if (isInside(mouseX, mouseY, x, y, metricWidth, 18)) {
            extractor.setTooltipForNextFrame(metric.tooltip(), mouseX, mouseY);
        }
        return x + metricWidth + 4;
    }

    private record QuoteMetric(ItemStack icon, String value, Component tooltip) {
    }

    private void drawScrollBar(GuiGraphicsExtractor extractor, int x, int y, int height, int totalRows, int visibleRows, int start) {
        int thumbHeight = Math.max(16, height * visibleRows / Math.max(visibleRows, totalRows));
        int thumbTravel = Math.max(1, height - thumbHeight);
        int maxStart = Math.max(1, totalRows - visibleRows);
        int thumbY = y + thumbTravel * start / maxStart;
        extractor.fill(x, y, x + 3, y + height, 0x80333333);
        extractor.fill(x, thumbY, x + 3, thumbY + thumbHeight, 0xFF9A9A9A);
    }

    private boolean selectDimensionAt(double mouseX, double mouseY) {
        int x = panelX() + PANEL_PADDING;
        int y = panelY() + HEADER_HEIGHT;
        int maxRight = panelX() + panelWidth() - PANEL_PADDING;

        for (String dimension : this.dimensions) {
            int tabWidth = Math.min(132, Math.max(64, this.font.width(shortDimension(dimension)) + 18));
            if (x + tabWidth > maxRight) {
                return false;
            }
            if (isInside(mouseX, mouseY, x, y, tabWidth, 18)) {
                this.activeDimension = dimension;
                this.listScrollIndex = 0;
                if (entriesForActiveDimension().stream().noneMatch(entry -> entry.id().equals(this.selectedUnitId))) {
                    setSelectedUnitId(dimension.equals(this.payload.sourceDimension())
                            ? this.payload.sourceUnitId()
                            : entriesForActiveDimension().stream().findFirst().map(SpaceUnitMapPayload.Entry::id).orElse(this.payload.sourceUnitId()));
                }
                return true;
            }
            x += tabWidth + 4;
        }
        return false;
    }

    private UUID mapEntryAt(double mouseX, double mouseY) {
        if (!hasMapVisualization()
                || !isInside(mouseX, mouseY, mapX(), mapY(), mapWidth(), mapHeight())) {
            return null;
        }
        MapItemSavedData mapData = cachedMapData();
        if (mapData == null) {
            return null;
        }
        List<SpaceUnitMapPayload.Entry> hits = new ArrayList<>();
        for (var entry : mapPresentationEntries()) {
            var position = destinationPoint(entry);
            double dx = mouseX - position.x(), dy = mouseY - position.y();
            if (dx * dx + dy * dy <= 36) hits.add(entry);
        }
        hits.sort(Comparator.comparing(entry -> entry.id().toString()));
        if (hits.isEmpty()) return null;
        for (int i = 0; i < hits.size(); i++)
            if (hits.get(i).id().equals(this.selectedUnitId)) return hits.get((i + 1) % hits.size()).id();
        return hits.getFirst().id();
    }

    private UUID listEntryAt(double mouseX, double mouseY) {
        if (!isInside(mouseX, mouseY, listX(), listY(), listWidth(), listHeight())) {
            return null;
        }

        List<SpaceUnitMapPayload.Entry> entries = entriesForActiveDimension();
        int rowsVisible = visibleListRows();
        int start = Math.min(this.listScrollIndex, Math.max(0, entries.size() - rowsVisible));
        int relativeY = (int) mouseY - (listY() + LIST_HEADER_HEIGHT);
        if (relativeY < 0) {
            return null;
        }
        int row = relativeY / ROW_HEIGHT;
        int index = start + row;
        if (index < 0 || index >= entries.size()) {
            return null;
        }
        return entries.get(index).id();
    }

    private void ensureSelectedVisible() {
        List<SpaceUnitMapPayload.Entry> entries = entriesForActiveDimension();
        int selectedIndex = -1;
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).id().equals(this.selectedUnitId)) {
                selectedIndex = i;
                break;
            }
        }
        if (selectedIndex < 0) {
            return;
        }

        int rowsVisible = visibleListRows();
        if (selectedIndex < this.listScrollIndex) {
            this.listScrollIndex = selectedIndex;
        } else if (selectedIndex >= this.listScrollIndex + rowsVisible) {
            this.listScrollIndex = selectedIndex - rowsVisible + 1;
        }
    }

    private List<SpaceUnitMapPayload.Entry> entriesForActiveDimension() {
        if (!canSelectTeleportDestination()) {
            SpaceUnitMapPayload.Entry source = sourceEntry();
            return source == null ? List.of() : List.of(source);
        }
        List<SpaceUnitMapPayload.Entry> entries = new ArrayList<>();
        for (SpaceUnitMapPayload.Entry entry : this.payload.entries()) {
            boolean visibleInPresentation = hasMapVisualization()
                    ? entry.dimension().equals(this.payload.sourceDimension())
                    : matchesFilters(entry);
            if (visibleInPresentation) {
                entries.add(entry);
            }
        }
        entries.sort(entryComparator());
        return entries;
    }

    private boolean matchesFilters(SpaceUnitMapPayload.Entry entry) {
        if (!this.typeFilter.matches(entry)) {
            return false;
        }
        if (!this.friendFilter.matches(entry)) {
            return false;
        }

        String query = this.searchQuery == null ? "" : this.searchQuery.trim().toLowerCase(Locale.ROOT);
        if (query.isEmpty()) {
            return true;
        }

        return entry.name().toLowerCase(Locale.ROOT).contains(query)
                || entry.type().toLowerCase(Locale.ROOT).contains(query)
                || entry.visibility().toLowerCase(Locale.ROOT).contains(query)
                || shortDimension(entry.dimension()).toLowerCase(Locale.ROOT).contains(query)
                || entry.dimension().toLowerCase(Locale.ROOT).contains(query)
                || Integer.toString(entry.x()).contains(query)
                || Integer.toString(entry.y()).contains(query)
                || Integer.toString(entry.z()).contains(query);
    }

    private Comparator<SpaceUnitMapPayload.Entry> entryComparator() {
        Comparator<SpaceUnitMapPayload.Entry> byName =
                Comparator.comparing(SpaceUnitMapPayload.Entry::name, String.CASE_INSENSITIVE_ORDER);
        Comparator<SpaceUnitMapPayload.Entry> modeComparator = switch (this.sortMode) {
            case NAME -> byName;
            case DISTANCE -> Comparator
                    .comparingInt(this::sortDistance)
                    .thenComparing(byName);
            case STABILITY -> Comparator
                    .comparingDouble(SpaceUnitMapPayload.Entry::resonance)
                    .reversed()
                    .thenComparing(byName);
            case COST -> Comparator
                    .comparingInt(NexusSpaceUnitMapScreen::totalFoodCost)
                    .thenComparingInt(SpaceUnitMapPayload.Entry::amethystCost)
                    .thenComparing(byName);
            case TIME -> Comparator
                    .comparingInt(SpaceUnitMapPayload.Entry::prepareTicks)
                    .thenComparing(byName);
        };
        return modeComparator;
    }

    private int sortDistance(SpaceUnitMapPayload.Entry entry) {
        if (entry.distanceBlocks() >= 0) {
            return entry.distanceBlocks();
        }

        long dx = (long) entry.x() - this.payload.sourceX();
        long dz = (long) entry.z() - this.payload.sourceZ();
        return (int) Math.min(Integer.MAX_VALUE, Math.round(Math.sqrt(dx * dx + dz * dz)) + 1_000_000L);
    }

    private SpaceUnitMapPayload.Entry selectedEntry() {
        if (!canSelectTeleportDestination()) {
            return sourceEntry();
        }
        return entryById(this.selectedUnitId);
    }

    private SpaceUnitMapPayload.Entry sourceEntry() {
        return entryById(this.payload.sourceUnitId());
    }

    private SpaceUnitMapPayload.Entry entryById(UUID unitId) {
        for (SpaceUnitMapPayload.Entry entry : this.payload.entries()) {
            if (entry.id().equals(unitId)) {
                return entry;
            }
        }
        return null;
    }

    private String sourceSummary() {
        return Component.translatable(
                "message.totem.space_unit.interface_source_summary",
                Component.translatable("message.totem.space_unit.interface_source_identity",
                        Component.translatable("message.totem.space_unit.type." + this.payload.sourceType()),
                        this.payload.sourceName()),
                Component.translatable(interfaceNameKey()),
                this.payload.entries().size()
        ).getString();
    }

    private ItemStack interfaceIcon() {
        return new ItemStack(switch (this.payload.interfaceType()) {
            case COMPASS -> Items.COMPASS;
            case RECOVERY_COMPASS -> Items.RECOVERY_COMPASS;
            case BOOK -> Items.BOOK;
            case FILLED_MAP -> Items.FILLED_MAP;
        });
    }

    private Component interfaceTooltip() {
        SpaceUnitMapPayload.Entry selected = selectedEntry();
        return selected == null
                ? Component.translatable(interfaceNameKey())
                : Component.translatable(selected.interfaceBonusMessageKey());
    }

    private String interfaceNameKey() {
        return "message.totem.space_unit.interface_name." + this.payload.interfaceType().id();
    }

    private boolean hasManagementCapabilities() {
        return this.payload.interfaceType().canManage();
    }

    private String interfaceFooterSummary(SpaceUnitMapPayload.Entry entry) {
        String bonus = Component.translatable(entry.interfaceBonusMessageKey()).getString();
        return hasManagementCapabilities() ? bonus + " | " + managementSummary(entry) : bonus;
    }

    private String entrySummary(SpaceUnitMapPayload.Entry entry) {
        if (entry.dimension().equals(this.payload.sourceDimension())) {
            return Component.translatable(
                    "message.totem.space_unit.map_relative_summary",
                    entry.x() - this.payload.sourceX(),
                    entry.z() - this.payload.sourceZ(),
                    totalFoodCost(entry),
                    seconds(entry.prepareTicks()),
                    Math.round(entry.resonance() * 100.0D)).getString();
        }
        return Component.translatable(
                "message.totem.space_unit.map_absolute_summary",
                entry.x(),
                entry.y(),
                entry.z(),
                totalFoodCost(entry),
                seconds(entry.prepareTicks()),
                Math.round(entry.resonance() * 100.0D)).getString();
    }

    private String distanceText(SpaceUnitMapPayload.Entry entry) {
        return entry.distanceBlocks() >= 0
                ? Component.translatable("message.totem.space_unit.map_distance_blocks", entry.distanceBlocks()).getString()
                : Component.translatable("message.totem.space_unit.map_distance_cross_dimension").getString();
    }

    private String distanceMetricValue(SpaceUnitMapPayload.Entry entry) {
        return entry.distanceBlocks() >= 0 ? Integer.toString(entry.distanceBlocks()) : "--";
    }

    private String managementSummary(SpaceUnitMapPayload.Entry entry) {
        return Component.translatable(
                "message.totem.space_unit.map_management_footer",
                visibilitySummary(entry),
                entry.tier(),
                Component.translatable(entry.manageable()
                        ? "message.totem.space_unit.map_manageable"
                        : "message.totem.space_unit.map_readonly").getString(),
                entry.administratorCount(),
                entry.allowedPlayerCount()).getString();
    }

    private String visibilitySummary(SpaceUnitMapPayload.Entry entry) {
        String visibility = Component.translatable("message.totem.space_unit.visibility." + visibilityLabelId(entry.visibility())).getString();
        return entry.friendShared()
                ? Component.translatable("message.totem.space_unit.map_friend_shared", visibility).getString()
                : visibility;
    }

    private static int totalFoodCost(SpaceUnitMapPayload.Entry entry) {
        return entry.finalFoodCost();
    }

    private static String comparisonValue(int baseValue, int finalValue) {
        return baseValue == finalValue
                ? Integer.toString(finalValue)
                : baseValue + "→" + finalValue;
    }

    private static String comparisonPercentValue(int baseValue, int finalValue) {
        return baseValue == finalValue
                ? finalValue + "%"
                : baseValue + "%→" + finalValue + "%";
    }

    private static int seconds(int ticks) {
        return Math.max(0, (int) Math.ceil(ticks / 20.0D));
    }

    private String localizedType(String type) {
        return Component.translatable("message.totem.space_unit.type." + type).getString();
    }

    private String favoritePrefix(SpaceUnitMapPayload.Entry entry) {
        return entry.favorite() ? "* " : "";
    }

    private String shortDimension(String dimension) {
        int index = dimension.indexOf(':');
        return index >= 0 && index + 1 < dimension.length() ? dimension.substring(index + 1) : dimension;
    }

    private String trimToWidth(String value, int width) {
        if (this.font.width(value) <= width) {
            return value;
        }
        String ellipsis = "...";
        int ellipsisWidth = this.font.width(ellipsis);
        String trimmed = value;
        while (!trimmed.isEmpty() && this.font.width(trimmed) + ellipsisWidth > width) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed + ellipsis;
    }

    private boolean containsEntry(UUID unitId) {
        if (unitId == null) {
            return false;
        }
        for (SpaceUnitMapPayload.Entry entry : this.payload.entries()) {
            if (entry.id().equals(unitId)) {
                return true;
            }
        }
        return false;
    }

    private static List<String> collectDimensions(SpaceUnitMapPayload payload) {
        return List.of(payload.sourceDimension());
    }

    private int getMaxListScrollIndex() {
        int rowsVisible = visibleListRows();
        return Math.max(0, entriesForActiveDimension().size() - rowsVisible);
    }

    private int visibleListRows() {
        return Math.max(1, (listHeight() - LIST_HEADER_HEIGHT + LIST_ROW_BOTTOM_GAP) / ROW_HEIGHT);
    }

    private int colorForType(String type) {
        return switch (type) {
            case "death" -> 0xFFE36A6A;
            case "player" -> 0xFF6AD98F;
            case "temporary" -> 0xFFE2C15A;
            case "system" -> 0xFFC084FC;
            default -> 0xFF76B7E8;
        };
    }

    private void updateButtonLayout() {
        int y = panelY() + panelHeight() - 23;
        if (this.searchField != null) {
            this.searchField.setX(searchX());
            this.searchField.setY(controlsY());
            this.searchField.setWidth(searchWidth());
            this.searchField.setVisible(!this.showMaterials && hasDestinationList());
        }
        if (this.typeFilterButton != null) {
            this.typeFilterButton.setX(typeFilterX());
            this.typeFilterButton.setY(controlsY());
            this.typeFilterButton.setWidth(typeFilterWidth());
            this.typeFilterButton.setVisible(!this.showMaterials && hasDestinationList());
        }
        if (this.friendFilterButton != null) {
            this.friendFilterButton.setX(friendFilterX());
            this.friendFilterButton.setY(controlsY());
            this.friendFilterButton.setWidth(friendFilterWidth());
            this.friendFilterButton.setVisible(!this.showMaterials && hasDestinationList());
        }
        if (this.sortButton != null) {
            this.sortButton.setX(sortX());
            this.sortButton.setY(controlsY());
            this.sortButton.setWidth(sortWidth());
            this.sortButton.setVisible(!this.showMaterials && hasDestinationList());
        }
        if (this.friendsButton != null) {
            this.friendsButton.setX(friendsButtonX());
            this.friendsButton.setY(friendsButtonY());
            this.friendsButton.setWidth(friendsButtonWidth());
            this.friendsButton.setVisible(!this.showMaterials && hasManagementCapabilities());
            this.friendsButton.active = this.friendsButton.isVisible();
        }
        if (this.materialButton != null) {
            this.materialButton.setX(materialButtonX());
            this.materialButton.setY(friendsButtonY());
            this.materialButton.setWidth(materialButtonWidth());
            this.materialButton.setVisible(true);
            this.materialButton.active = true;
        }
        if (this.repairButton != null) {
            this.repairButton.setX(maintenanceButtonX());
            this.repairButton.setY(maintenanceButtonY());
            this.repairButton.setWidth(maintenanceButtonWidth());
            this.repairButton.setVisible(this.showMaterials && selectedMaintenanceTarget() != null);
            this.repairButton.active = this.repairButton.isVisible();
        }
        if (this.arrayPreviewButton != null) {
            this.arrayPreviewButton.setX(arrayPreviewButtonX());
            this.arrayPreviewButton.setY(maintenanceButtonY());
            this.arrayPreviewButton.setWidth(arrayPreviewButtonWidth());
            this.arrayPreviewButton.setVisible(this.showMaterials);
            this.arrayPreviewButton.active = this.arrayPreviewButton.isVisible()
                    && !observerReadOnly()
                    && canPreviewSelectedArray()
                    && ClientPlayNetworking.canSend(RequestTeleportArrayVisualizationPayload.TYPE);
            this.arrayPreviewButton.setMessage(arrayPreviewButtonText());
            this.arrayPreviewButton.setTooltip(Tooltip.create(arrayPreviewTooltip()));
        }
        if (this.buildSitesPreviewButton != null) {
            this.buildSitesPreviewButton.setX(buildSitesPreviewButtonX());
            this.buildSitesPreviewButton.setY(maintenanceButtonY());
            this.buildSitesPreviewButton.setWidth(buildSitesPreviewButtonWidth());
            this.buildSitesPreviewButton.setVisible(this.showMaterials);
            this.buildSitesPreviewButton.active = this.buildSitesPreviewButton.isVisible()
                    && !observerReadOnly()
                    && canPreviewSelectedArray()
                    && ClientPlayNetworking.canSend(RequestTeleportArrayVisualizationPayload.TYPE);
            this.buildSitesPreviewButton.setMessage(buildSitesPreviewButtonText());
            this.buildSitesPreviewButton.setTooltip(Tooltip.create(buildSitesPreviewTooltip()));
        }
        if (this.favoriteButton != null) {
            this.favoriteButton.setX(favoriteButtonX());
            this.favoriteButton.setY(favoriteButtonY());
            this.favoriteButton.setWidth(favoriteButtonWidth());
            SpaceUnitMapPayload.Entry selected = selectedEntry();
            this.favoriteButton.setVisible(!this.showMaterials && canSelectTeleportDestination());
            this.favoriteButton.active = this.favoriteButton.isVisible() && selected != null && canFavorite(selected);
        }
        if (this.visibilityButton != null) {
            this.visibilityButton.setX(visibilityButtonX());
            this.visibilityButton.setY(visibilityButtonY());
            this.visibilityButton.setWidth(visibilityButtonWidth());
            SpaceUnitMapPayload.Entry selected = selectedEntry();
            this.visibilityButton.setVisible(!this.showMaterials && hasManagementCapabilities());
            this.visibilityButton.active = this.visibilityButton.isVisible()
                    && selected != null
                    && canChangeVisibility(selected);
        }
        updateControlMessages();
        if (this.adminButton != null) {
            this.adminButton.setX(adminButtonX());
            this.adminButton.setY(y);
            this.adminButton.setWidth(FOOTER_BUTTON_WIDTH);
            SpaceUnitMapPayload.Entry selected = selectedEntry();
            this.adminButton.setVisible(!this.showMaterials && panelWidth() >= 540
                    && selected != null
                    && canManageAccess(selected, ACCESS_ROLE_ADMINISTRATOR));
            this.adminButton.active = this.adminButton.isVisible();
        }
        if (this.accessButton != null) {
            this.accessButton.setX(accessButtonX());
            this.accessButton.setY(y);
            this.accessButton.setWidth(FOOTER_BUTTON_WIDTH);
            SpaceUnitMapPayload.Entry selected = selectedEntry();
            this.accessButton.setVisible(!this.showMaterials && panelWidth() >= 500
                    && selected != null
                    && canManageAccess(selected, ACCESS_ROLE_ALLOWED));
            this.accessButton.active = this.accessButton.isVisible();
        }
        if (this.renameButton != null) {
            this.renameButton.setX(renameButtonX());
            this.renameButton.setY(y);
            this.renameButton.setWidth(FOOTER_BUTTON_WIDTH);
            SpaceUnitMapPayload.Entry selected = selectedEntry();
            this.renameButton.setVisible(!this.showMaterials && panelWidth() >= 380 && selected != null && canRename(selected));
            this.renameButton.active = this.renameButton.isVisible();
        }
        if (this.calibrateButton != null) {
            this.calibrateButton.setX(calibrateButtonX());
            this.calibrateButton.setY(y);
            this.calibrateButton.setWidth(FOOTER_BUTTON_WIDTH);
            SpaceUnitMapPayload.Entry selected = selectedEntry();
            this.calibrateButton.setVisible(!this.showMaterials && hasManagementCapabilities());
            this.calibrateButton.active = this.calibrateButton.isVisible()
                    && selected != null
                    && canCalibrate(selected);
        }
        if (this.teleportButton != null) {
            this.teleportButton.setX(teleportButtonX());
            this.teleportButton.setY(y);
            this.teleportButton.setWidth(FOOTER_BUTTON_WIDTH);
            SpaceUnitMapPayload.Entry selected = selectedEntry();
            this.teleportButton.setVisible(!this.showMaterials && canSelectTeleportDestination());
            this.teleportButton.active = this.teleportButton.isVisible()
                    && selected != null
                    && selected.canTeleport()
                    && routeReadyForTeleport();
        }
        if (this.autoRouteButton != null) {
            this.autoRouteButton.setX(autoRouteButtonX());
            this.autoRouteButton.setY(y);
            this.autoRouteButton.setWidth(FOOTER_BUTTON_WIDTH);
            this.autoRouteButton.setVisible(!this.showMaterials && hasMapVisualization()
                    && canSelectTeleportDestination());
            this.autoRouteButton.active = this.autoRouteButton.isVisible() && autoRouteActionable();
            this.autoRouteButton.setMessage(autoRouteButtonText());
        }
        if (this.refreshButton != null) {
            this.refreshButton.setX(refreshButtonX());
            this.refreshButton.setY(y);
            this.refreshButton.setWidth(FOOTER_BUTTON_WIDTH);
            this.refreshButton.active = !awaitingRefresh;
        }
        if (this.doneButton != null) {
            this.doneButton.setX(doneButtonX());
            this.doneButton.setY(y);
            this.doneButton.setWidth(FOOTER_BUTTON_WIDTH);
        }
    }

    private void updateControlMessages() {
        if (this.typeFilterButton != null) {
            this.typeFilterButton.setMessage(typeFilterText());
        }
        if (this.friendFilterButton != null) {
            this.friendFilterButton.setMessage(friendFilterText());
        }
        if (this.sortButton != null) {
            this.sortButton.setMessage(sortModeText());
        }
        if (this.favoriteButton != null) {
            this.favoriteButton.setMessage(favoriteButtonText());
        }
        if (this.visibilityButton != null) {
            this.visibilityButton.setMessage(visibilityButtonText());
        }
        if (this.adminButton != null) {
            this.adminButton.setMessage(Component.translatable("message.totem.space_unit.map_admins"));
        }
        if (this.accessButton != null) {
            this.accessButton.setMessage(Component.translatable("message.totem.space_unit.map_allowed"));
        }
        if (this.renameButton != null) {
            this.renameButton.setMessage(Component.translatable("message.totem.space_unit.map_rename"));
        }
        if (this.calibrateButton != null) {
            this.calibrateButton.setMessage(Component.translatable("message.totem.space_unit.map_calibrate"));
        }
        if (this.friendsButton != null) {
            this.friendsButton.setMessage(Component.translatable("message.totem.space_unit.map_friends"));
        }
        if (this.materialButton != null) {
            this.materialButton.setMessage(materialButtonText());
        }
    }

    private Component typeFilterText() {
        return Component.translatable("message.totem.space_unit.map_filter", typeFilter.label());
    }

    private Component friendFilterText() {
        return Component.translatable("message.totem.space_unit.map_friend_filter", friendFilter.label());
    }

    private Component sortModeText() {
        return Component.translatable("message.totem.space_unit.map_sort", sortMode.label());
    }

    private Component favoriteButtonText() {
        SpaceUnitMapPayload.Entry selected = selectedEntry();
        return Component.translatable(selected != null && selected.favorite()
                ? "message.totem.space_unit.map_favorite_remove"
                : "message.totem.space_unit.map_favorite_add");
    }

    private Component visibilityButtonText() {
        SpaceUnitMapPayload.Entry selected = selectedEntry();
        if (selected == null) {
            return Component.translatable("message.totem.space_unit.visibility.private");
        }
        return Component.translatable("message.totem.space_unit.visibility." + visibilityLabelId(selected.visibility()));
    }

    private void syncSelectionWithFilters() {
        var entries = selectionEntries();
        if (this.selectedUnitId != null && entries.stream().anyMatch(entry -> entry.id().equals(this.selectedUnitId))) {
            this.listScrollIndex = Math.min(this.listScrollIndex, getMaxListScrollIndex());
            return;
        }

        setSelectedUnitId(entries.stream()
                .findFirst()
                .map(SpaceUnitMapPayload.Entry::id)
                .orElse(this.payload.sourceUnitId()));
        this.listScrollIndex = Math.min(this.listScrollIndex, getMaxListScrollIndex());
    }

    private int panelWidth() {
        return Math.max(1, Math.min(PANEL_WIDTH, this.width - 12));
    }

    private int panelHeight() {
        return Math.max(1, Math.min(PANEL_HEIGHT, this.height - 12));
    }

    private int panelX() {
        return (this.width - panelWidth()) / 2;
    }

    private int panelY() {
        return (this.height - panelHeight()) / 2;
    }

    private int mapX() {
        return panelX() + PANEL_PADDING;
    }

    private int mapY() {
        return panelY() + HEADER_HEIGHT + (hasMapVisualization() ? 6 : CONTROL_HEIGHT + 8);
    }

    private int mapWidth() {
        return Math.max(MIN_MAP_SIZE, panelWidth() - PANEL_PADDING * 2);
    }

    private int mapHeight() {
        int controlsHeight = hasMapVisualization() ? 0 : CONTROL_HEIGHT + 2;
        return Math.max(MIN_MAP_SIZE, panelHeight() - HEADER_HEIGHT - controlsHeight - FOOTER_HEIGHT - 12);
    }

    private int listX() {
        return panelX() + PANEL_PADDING;
    }

    private int listY() {
        return mapY();
    }

    private int listWidth() {
        return Math.max(142, panelWidth() - PANEL_PADDING * 2);
    }

    private int listHeight() {
        return mapHeight();
    }

    private static boolean isInside(double mouseX, double mouseY, int x, int y, int width, int height) {
        return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
    }

    private int controlsY() {
        return panelY() + HEADER_HEIGHT + 4;
    }

    private int searchX() {
        return mapX();
    }

    private int searchWidth() {
        return Math.max(1, (panelWidth() - PANEL_PADDING * 2) / 3);
    }

    private int typeFilterWidth() {
        return Math.max(1, filterControlsWidth() / 3);
    }

    private int friendFilterWidth() {
        return Math.max(1, filterControlsWidth() / 3);
    }

    private int sortWidth() {
        return Math.max(1, filterControlsWidth() - typeFilterWidth() - friendFilterWidth());
    }

    private int typeFilterX() {
        return searchX() + searchWidth() + 6;
    }

    private int friendFilterX() {
        return typeFilterX() + typeFilterWidth() + 6;
    }

    private int sortX() {
        return friendFilterX() + friendFilterWidth() + 6;
    }

    private int filterControlsWidth() {
        int controlsRight = panelX() + panelWidth() - PANEL_PADDING;
        return Math.max(3, controlsRight - typeFilterX() - 12);
    }

    private int favoriteButtonWidth() {
        return 48;
    }

    private int favoriteButtonX() {
        int contentRight = hasDestinationList() ? listX() + listWidth() : mapX() + mapWidth();
        return contentRight - favoriteButtonWidth() - 6;
    }

    private int favoriteButtonY() {
        return listY() + 4;
    }

    private int visibilityButtonWidth() {
        return VISIBILITY_BUTTON_WIDTH;
    }

    private int visibilityButtonX() {
        return canSelectTeleportDestination()
                ? favoriteButtonX() - visibilityButtonWidth() - 6
                : teleportButtonX() + (FOOTER_BUTTON_WIDTH - visibilityButtonWidth()) / 2;
    }

    private int visibilityButtonY() {
        return canSelectTeleportDestination() ? favoriteButtonY() : footerButtonY();
    }

    private int friendsButtonWidth() {
        return 62;
    }

    private int friendsButtonX() {
        return panelX() + panelWidth() - PANEL_PADDING - friendsButtonWidth();
    }

    private int materialButtonWidth() {
        return 76;
    }

    private int materialButtonX() {
        return friendsButtonX() - 4 - materialButtonWidth();
    }

    private int maintenanceButtonX() {
        return arrayPreviewButtonX() - 4 - maintenanceButtonWidth();
    }

    private int materialTitleAvailableWidth() {
        return Math.max(1, maintenanceButtonX() - (panelX() + PANEL_PADDING + 10) - 6);
    }

    private int maintenanceButtonWidth() {
        return compactOverlayButtons() ? 58 : 78;
    }

    private int arrayPreviewButtonWidth() {
        return compactOverlayButtons() ? 64 : 88;
    }

    private int arrayPreviewButtonX() {
        return buildSitesPreviewButtonX() - 4 - arrayPreviewButtonWidth();
    }

    private int buildSitesPreviewButtonWidth() {
        return compactOverlayButtons() ? 68 : 108;
    }

    private int buildSitesPreviewButtonX() {
        // The module's material-reference mixin owns the rightmost 94-pixel slot.
        return panelX() + panelWidth() - PANEL_PADDING - 94 - 4 - buildSitesPreviewButtonWidth();
    }

    private boolean compactOverlayButtons() {
        return panelWidth() < 480;
    }

    private int maintenanceButtonY() {
        return panelY() + HEADER_HEIGHT + 12;
    }

    private int maintenanceListY() {
        return panelY() + HEADER_HEIGHT + 6 + 166 + 42 + materialFamilyDetailOffset() + 14;
    }

    private int materialFamilyDetailOffset() {
        return expandedMaterialFamily(selectedMaterial()) == null ? 0 : 16;
    }

    private int friendsButtonY() {
        return panelY() + 8;
    }

    private int footerButtonY() {
        return panelY() + panelHeight() - 23;
    }

    private int doneButtonX() {
        return panelX() + panelWidth() - PANEL_PADDING - FOOTER_BUTTON_WIDTH;
    }

    private int refreshButtonX() {
        return doneButtonX() - 6 - FOOTER_BUTTON_WIDTH;
    }

    private int teleportButtonX() {
        return refreshButtonX() - 6 - FOOTER_BUTTON_WIDTH;
    }

    private int autoRouteButtonX() {
        return teleportButtonX() - 6 - FOOTER_BUTTON_WIDTH;
    }

    private int calibrateButtonX() {
        return (this.autoRouteButton != null && this.autoRouteButton.isVisible()
                ? autoRouteButtonX()
                : teleportButtonX()) - 6 - FOOTER_BUTTON_WIDTH;
    }

    private int renameButtonX() {
        return calibrateButtonX() - 6 - FOOTER_BUTTON_WIDTH;
    }

    private int accessButtonX() {
        return renameButtonX() - 6 - FOOTER_BUTTON_WIDTH;
    }

    private int adminButtonX() {
        return accessButtonX() - 6 - FOOTER_BUTTON_WIDTH;
    }

    private int firstFooterButtonX() {
        if (this.adminButton != null && this.adminButton.isVisible()) {
            return adminButtonX();
        }
        if (this.accessButton != null && this.accessButton.isVisible()) {
            return accessButtonX();
        }
        if (this.renameButton != null && this.renameButton.isVisible()) {
            return renameButtonX();
        }
        if (this.calibrateButton != null && this.calibrateButton.isVisible()) {
            return calibrateButtonX();
        }
        if (this.autoRouteButton != null && this.autoRouteButton.isVisible()) {
            return autoRouteButtonX();
        }
        return teleportButtonX();
    }

    private boolean canCalibrate(SpaceUnitMapPayload.Entry entry) {
        return hasManagementCapabilities()
                && entry.manageable()
                && "lodestone".equals(entry.type())
                && entry.dimension().equals(this.payload.sourceDimension())
                && distanceSquaredToSource(entry) <= CALIBRATION_RADIUS_BLOCKS * CALIBRATION_RADIUS_BLOCKS;
    }

    private boolean canRename(SpaceUnitMapPayload.Entry entry) {
        return canCalibrate(entry);
    }

    private boolean canChangeVisibility(SpaceUnitMapPayload.Entry entry) {
        return canCalibrate(entry);
    }

    private boolean canFavorite(SpaceUnitMapPayload.Entry entry) {
        return !"player".equals(entry.type());
    }

    private boolean canManageAccess(SpaceUnitMapPayload.Entry entry, String role) {
        if (!canCalibrate(entry)) {
            return false;
        }
        return !ACCESS_ROLE_ADMINISTRATOR.equals(role) || entry.owned();
    }

    private String visibilityLabelId(String visibility) {
        return switch (visibility) {
            case "friends" -> "friends";
            case "public" -> "public";
            default -> "private";
        };
    }

    private long distanceSquaredToSource(SpaceUnitMapPayload.Entry entry) {
        long dx = (long) entry.x() - this.payload.sourceX();
        long dy = (long) entry.y() - this.payload.sourceY();
        long dz = (long) entry.z() - this.payload.sourceZ();
        return dx * dx + dy * dy + dz * dz;
    }

    private enum TypeFilter {
        ALL("all"),
        LODESTONE("lodestone"),
        DEATH("death"),
        PLAYER("player"),
        TEMPORARY("temporary"),
        SYSTEM("system");

        private final String id;

        TypeFilter(String id) {
            this.id = id;
        }

        private TypeFilter next() {
            TypeFilter[] values = values();
            return values[(this.ordinal() + 1) % values.length];
        }

        private boolean matches(SpaceUnitMapPayload.Entry entry) {
            return this == ALL || entry.type().equals(this.id);
        }

        private Component label() {
            return this == ALL
                    ? Component.translatable("message.totem.space_unit.map_filter_all")
                    : Component.translatable("message.totem.space_unit.type." + this.id);
        }
    }

    private enum FriendFilter {
        ALL("all"),
        SHARED("shared");

        private final String id;

        FriendFilter(String id) {
            this.id = id;
        }

        private FriendFilter next() {
            FriendFilter[] values = values();
            return values[(this.ordinal() + 1) % values.length];
        }

        private boolean matches(SpaceUnitMapPayload.Entry entry) {
            return this == ALL || entry.friendShared();
        }

        private Component label() {
            return Component.translatable("message.totem.space_unit.map_friend_filter_" + this.id);
        }
    }

    private enum SortMode {
        NAME("name"),
        DISTANCE("distance"),
        STABILITY("stability"),
        COST("cost"),
        TIME("time");

        private final String id;

        SortMode(String id) {
            this.id = id;
        }

        private SortMode next() {
            SortMode[] values = values();
            return values[(this.ordinal() + 1) % values.length];
        }

        private Component label() {
            return Component.translatable("message.totem.space_unit.map_sort." + this.id);
        }
    }

    private class RenameSpaceUnitScreen extends Screen {
        private final UUID targetUnitId;
        private final String initialName;
        private EditBox nameField;

        private RenameSpaceUnitScreen(SpaceUnitMapPayload.Entry target) {
            super(Component.translatable("message.totem.space_unit.rename_title"));
            this.targetUnitId = target.id();
            this.initialName = target.name();
        }

        @Override
        protected void init() {
            int dialogWidth = 260;
            int dialogHeight = 100;
            int x = (this.width - dialogWidth) / 2;
            int y = (this.height - dialogHeight) / 2;

            this.nameField = new EditBox(this.font, x + 12, y + 38, dialogWidth - 24, 18,
                    Component.translatable("message.totem.space_unit.rename_name"));
            this.nameField.setMaxLength(MAX_RENAME_LENGTH);
            this.nameField.setValue(this.initialName);
            this.addRenderableWidget(this.nameField);

            this.addRenderableWidget(Button.builder(
                            Component.translatable("message.totem.space_unit.rename_save"),
                            button -> submit())
                    .bounds(x + dialogWidth - 124, y + dialogHeight - 28, 54, 18)
                    .build());
            this.addRenderableWidget(Button.builder(
                            Component.translatable("gui.cancel"),
                            button -> this.onClose())
                    .bounds(x + dialogWidth - 64, y + dialogHeight - 28, 52, 18)
                    .build());
        }

        @Override
        public void extractBackground(GuiGraphicsExtractor extractor) { int mouseX = extractor.mouseX(), mouseY = extractor.mouseY();
            extractor.fill(0, 0, this.width, this.height, 0xB0000000);
        }

        @Override
        public void extractRenderState(GuiGraphicsExtractor extractor) { int mouseX = extractor.mouseX(), mouseY = extractor.mouseY();
            int dialogWidth = 260;
            int dialogHeight = 100;
            int x = (this.width - dialogWidth) / 2;
            int y = (this.height - dialogHeight) / 2;
            extractor.fill(x, y, x + dialogWidth, y + dialogHeight, 0xF016191D);
            extractor.outline(x, y, dialogWidth, dialogHeight, 0xFF657383);
            extractor.text(this.font, this.title, x + 12, y + 10, 0xFFFFFFFF);
            extractor.text(this.font, Component.translatable("message.totem.space_unit.rename_name"), x + 12, y + 28, 0xFFB8C0C8);
            super.extractRenderState(extractor);
        }

        @Override
        public void onClose() {
            if (this.minecraft != null) {
                this.minecraft.setScreenAndShow(NexusSpaceUnitMapScreen.this);
            }
        }

        private void submit() {
            sendRename(this.targetUnitId, this.nameField.getValue());
            onClose();
        }
    }

}
