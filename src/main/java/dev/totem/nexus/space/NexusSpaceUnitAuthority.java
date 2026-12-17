package dev.totem.nexus.space;

import dev.totem.core.api.v1.event.DeathBackpackRecoveredEvent;
import dev.totem.core.api.v1.event.SpaceUnitPublicUpdateEvent;
import dev.totem.core.api.v1.event.TotemEventBus;
import dev.totem.nexus.network.SpaceUnitFriendsPayload;
import dev.totem.nexus.network.SpaceUnitMapPayload;
import dev.totem.nexus.network.SpaceUnitRegistrationPreviewPayload;
import dev.totem.nexus.network.NexusTeleportRoutePayload;
import dev.totem.nexus.network.NexusTeleportRouteSummary;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Prediction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.item.component.Consumable;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

public final class NexusSpaceUnitAuthority {
    private static final Logger LOGGER = LoggerFactory.getLogger("totem-nexus");
    public static final String SOURCE_TYPE_LODESTONE = "lodestone";
    public static final String SOURCE_TYPE_PLAYER = "player";

    private static final String TAG_DEATH_NODE_ID = "totem_nexus_space_death_node_id";
    private static final String LEGACY_TAG_DEATH_NODE_ID = "deadrecall_space_death_node_id";
    private static final String ACCESS_ROLE_ADMINISTRATOR = "administrator";
    private static final String ACCESS_ROLE_ALLOWED = "allowed";
    private static final double SOURCE_OPEN_RADIUS = 8.0D;
    private static final int MIN_REMAINING_FOOD_LEVEL = 1;
    private static final int SAME_DIMENSION_FOOD_BLOCKS_PER_POINT = 384;
    private static final int MAX_BASE_FOOD_COST = 20;
    private static final int MIN_CROSS_DIMENSION_AMETHYST_COST = 2;
    private static final int LODESTONE_VALIDATION_INTERVAL_TICKS = 40;
    private static final int LODESTONE_REGISTRATION_CONFIRM_TICKS = 20 * 30;
    private static final int TELEPORT_INTERFACE_CONTEXT_TICKS = 20 * 60 * 10;
    private static final int MAX_LODESTONE_NAME_LENGTH = 48;
    private static final double SESSION_MOVE_CANCEL_DISTANCE = 4.0D;

    private static final Map<UUID, TeleportSession> teleportSessions = new HashMap<>();
    private static final Map<UUID, LandingSearchSession> landingSearchSessions = new HashMap<>();
    private static final Map<UUID, NexusEndpointLoad> endpointLoads = new HashMap<>();
    private static final TeleportRouteReservationStore routeReservations = new TeleportRouteReservationStore();
    private static final NexusTeleportRouteSessionStore routeSessions = new NexusTeleportRouteSessionStore();
    private static final NexusTeleportRouteEndpointLoadManager routeEndpointLoads =
            new NexusTeleportRouteEndpointLoadManager();
    private static final Map<UUID, RoutedCommitPending> routedCommitPending = new HashMap<>();
    private static final Map<UUID, TeleportInterfaceContext> teleportInterfaceContexts = new HashMap<>();
    private static final Map<UUID, Long> mapPageRequestTicks = new HashMap<>();
    private static final Map<UUID, PendingLodestoneRegistration> pendingLodestoneRegistrations = new HashMap<>();
    private static int lodestoneValidationTicker = 0;

    private NexusSpaceUnitAuthority() {
    }

    public static void register() {
        NexusRecoveryGrace.register();
        NexusSpaceUnitDegradationRules.registerReloadListener();
        TeleportArrayMaterialProfiles.registerReloadListener();

        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, blockEntity) -> {
            if (state.is(Blocks.LODESTONE) && world instanceof ServerLevel level) {
                disableLodestoneAt(level, pos);
            }
        });

        UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
            if (player.isSpectator()) {
                return InteractionResult.PASS;
            }

            BlockPos pos = hitResult.getBlockPos();
            ItemStack stack = player.getItemInHand(hand);
            if (world.getBlockState(pos).is(Blocks.LODESTONE)
                    && NexusInterfaceGesturePolicy.grantsManual(stack, player.isShiftKeyDown())) {
                if (world.isClientSide()) {
                    return InteractionResult.SUCCESS;
                }
                NexusTeleportManual.grant((ServerPlayer) player, hand);
                return InteractionResult.SUCCESS;
            }

            Optional<TeleportInterfaceItemResolver.RegistrationInput> registrationInput = world.isClientSide()
                    ? TeleportInterfaceItemResolver.resolveRegistrationInput(stack)
                    : TeleportInterfaceItemResolver.resolveRegistrationInput((ServerPlayer) player, hand);
            if (registrationInput.isEmpty() || !world.getBlockState(pos).is(Blocks.LODESTONE)) {
                return InteractionResult.PASS;
            }
            if (!NexusInterfaceGesturePolicy.routesNexus(registrationInput.get(), player.isShiftKeyDown())) {
                return InteractionResult.PASS;
            }

            if (world.isClientSide()) {
                return InteractionResult.SUCCESS;
            }

            return handleLodestoneUse(
                    (ServerPlayer) player,
                    (ServerLevel) world,
                    hand,
                    stack,
                    registrationInput.get(),
                    pos
            );
        });

        UseItemCallback.EVENT.register((player, world, hand) -> {
            if (player.isSpectator()) {
                return InteractionResult.PASS;
            }

            Optional<TeleportInterfaceItemResolver.ResolvedInterface> resolved = world.isClientSide()
                    ? TeleportInterfaceItemResolver.resolve(player.getItemInHand(hand))
                    : TeleportInterfaceItemResolver.resolve((ServerPlayer) player, hand);
            if (resolved.isEmpty() || (resolved.get().boundUnitId() == null
                    && resolved.get().type() != TeleportInterfaceType.FILLED_MAP)) {
                return InteractionResult.PASS;
            }

            if (world.isClientSide()) {
                return InteractionResult.SUCCESS;
            }

            openBoundInterface((ServerPlayer) player, hand, resolved.get());
            return InteractionResult.SUCCESS;
        });

        UseEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            if (player.isSpectator()) {
                return InteractionResult.PASS;
            }

            Optional<TeleportInterfaceItemResolver.ResolvedInterface> resolved = world.isClientSide()
                    ? TeleportInterfaceItemResolver.resolve(player.getItemInHand(hand))
                    : TeleportInterfaceItemResolver.resolve((ServerPlayer) player, hand);
            if (resolved.isEmpty() || (resolved.get().boundUnitId() == null
                    && resolved.get().type() != TeleportInterfaceType.FILLED_MAP) || !(entity instanceof Player)) {
                return InteractionResult.PASS;
            }

            if (world.isClientSide()) {
                return InteractionResult.SUCCESS;
            }

            if (!(entity instanceof ServerPlayer target)) return InteractionResult.SUCCESS;
            return handlePlayerInterfaceActivation((ServerPlayer) player, target, hand, resolved.get());
        });

        AttackBlockCallback.EVENT.register((player, world, hand, pos, direction) -> {
            if (player.isSpectator()) {
                return InteractionResult.PASS;
            }

            ItemStack stack = player.getItemInHand(hand);
            Optional<TeleportInterfaceItemResolver.ResolvedInterface> resolved = world.isClientSide()
                    ? TeleportInterfaceItemResolver.resolve(stack)
                    : TeleportInterfaceItemResolver.resolve((ServerPlayer) player, hand);
            if (resolved.isEmpty() || (resolved.get().boundUnitId() == null
                    && resolved.get().type() != TeleportInterfaceType.FILLED_MAP) || !resolved.get().type().canDiscover()
                    || !world.getBlockState(pos).is(Blocks.LODESTONE)) {
                return InteractionResult.PASS;
            }

            if (world.isClientSide()) {
                return InteractionResult.SUCCESS;
            }

            return handleLodestoneActivation(
                    (ServerPlayer) player,
                    (ServerLevel) world,
                    hand,
                    pos,
                    resolved.get());
        });

        ServerPlayConnectionEvents.DISCONNECT.register((listener, server) -> {
            UUID playerId = listener.getPlayer().getUUID();
            teleportSessions.remove(playerId);
            routeSessions.cancel(playerId);
            releaseRoute(playerId);
            closeLandingSearch(playerId);
            teleportInterfaceContexts.remove(playerId);
            mapPageRequestTicks.remove(playerId);
            pendingLodestoneRegistrations.remove(playerId);
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> clearTeleportSessions());
    }

    public static UUID createDeathNode(ServerPlayer player, ServerLevel level, BlockPos deathPos) {
        NexusSpaceUnitSavedData units = units(level.getServer());
        NexusSpaceDiscoverySavedData discovery = discovery(level.getServer());
        NexusSpaceUnitRecord unit = units.createDeathUnit(level, deathPos, player);
        discovery.markDiscovered(player.getUUID(), unit.id());
        return unit.id();
    }

    public static void writeDeathNodeBinding(ItemStack deathBackpack, UUID unitId) {
        if (deathBackpack.isEmpty() || unitId == null) {
            return;
        }

        CompoundTag tag = deathBackpack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        tag.store(TAG_DEATH_NODE_ID, UUIDUtil.CODEC, unitId);
        tag.remove(LEGACY_TAG_DEATH_NODE_ID);
        deathBackpack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
    }

    public static void disableDeathNodeFromBackpack(ServerPlayer player, ItemStack deathBackpack) {
        UUID unitId = readDeathNodeId(deathBackpack);
        if (unitId == null) {
            return;
        }

        boolean disabled = units(player.level().getServer())
                .disableDeathUnit(player.getUUID(), unitId, player.level().getGameTime());
        if (disabled) {
            notify(player, Component.translatable("message.totem.space_unit.death_node_recovered"));
            publishDeathBackpackRecovered(player.getName().getString());
        }
    }

    public static boolean disableDeathNode(ServerPlayer player, ServerLevel level, UUID unitId) {
        if (unitId == null) {
            return false;
        }
        boolean changed = units(level.getServer()).disableDeathUnit(player.getUUID(), unitId, level.getGameTime());
        if (changed) NexusRecoveryGrace.invalidated(level.getServer(), unitId);
        return changed;
    }

    /**
     * Reverts a death-node creation that failed before its backpack transaction
     * committed. Unlike ordinary recovery, this must also remove the discovery
     * reference created with the node so a failed capture leaves no visible
     * tombstone in the owner's map.
     */
    public static boolean rollbackDeathNode(ServerPlayer player, ServerLevel level, UUID unitId) {
        if (player == null || level == null || unitId == null) {
            return false;
        }
        boolean disabled = disableDeathNode(player, level, unitId);
        discovery(level.getServer()).removeDiscovered(player.getUUID(), unitId);
        return disabled;
    }

    /**
     * Finalizes a backpack-bound death node. Unlike the owner-only disable
     * action, recovery may be performed by any player and succeeds when an
     * administrator has already removed the record.
     */
    public static boolean recoverDeathNode(ServerPlayer player, UUID unitId) {
        if (player == null || unitId == null) {
            return false;
        }
        return new NexusDeathNodeAuthority().recover(player, unitId);
    }

    public static void sendSpaceUnitMap(ServerPlayer player) {
        Optional<InteractionHand> hand = findBoundInterfaceHand(player);
        if (hand.isEmpty()) {
            notify(player, Component.translatable("message.totem.space_unit.map_need_bound_interface"));
            return;
        }

        TeleportInterfaceItemResolver.resolve(player, hand.get())
                .ifPresent(resolved -> openBoundInterface(player, hand.get(), resolved));
    }

    public static void sendSpaceUnitMap(ServerPlayer player, String sourceType, UUID sourceUnitId) {
        if (requireInterfaceContext(player, sourceType, sourceUnitId, true).isEmpty()) {
            return;
        }
        if (SOURCE_TYPE_LODESTONE.equals(sourceType)) {
            sendSpaceUnitMap(player, sourceUnitId);
            return;
        }

        currentMapPayload(player).ifPresent(payload -> {
            synchronizeHeldVanillaMap(player, currentInterfaceContext(player).orElseThrow());
            ServerPlayNetworking.send(player, payload);
        });
    }

    public static void sendTeleportRoute(
            ServerPlayer player, String sourceType, UUID sourceUnitId, UUID targetUnitId) {
        if (!ServerPlayNetworking.canSend(player, NexusTeleportRoutePayload.TYPE)) {
            return;
        }
        AtomicBoolean replied = new AtomicBoolean();
        Consumer<Optional<NexusTeleportRouteSummary>> reply = summary -> {
            if (replied.compareAndSet(false, true)) {
                ServerPlayNetworking.send(player, new NexusTeleportRoutePayload(
                        sourceType, sourceUnitId, targetUnitId,
                        summary.orElse(NexusTeleportRouteSummary.UNAVAILABLE)));
            }
        };
        if (!queueTeleportRouteQuote(player, sourceType, sourceUnitId, targetUnitId, reply)) {
            reply.accept(Optional.empty());
        }
    }

    public static void refreshMapV2(ServerPlayer player, dev.totem.nexus.network.RequestNexusRefreshV2Payload request) {
        if (!ServerPlayNetworking.canSend(player, dev.totem.nexus.network.NexusRefreshV2Payload.TYPE)) return;
        var context = requireInterfaceContext(player, request.sourceType(), request.sourceId(), false);
        Optional<SpaceUnitMapPayload> result = Optional.empty();
        if (context.isPresent() && (request.targetId().equals(request.sourceId())
                || NexusTeleportResolver.target(player, request.targetId(), context.orElseThrow()).isPresent())) {
            if (SOURCE_TYPE_LODESTONE.equals(request.sourceType()))
                NexusSpaceUnitStructureRefresh.refresh(player.level().getServer(), request.sourceId());
            if (!request.targetId().equals(request.sourceId()))
                NexusSpaceUnitStructureRefresh.refresh(player.level().getServer(), request.targetId());
            var current = requireInterfaceContext(player, request.sourceType(), request.sourceId(), false);
            if (current.isPresent()) {
                synchronizeHeldVanillaMap(player, current.orElseThrow());
                result = currentMapPayload(player);
            }
        }
        ServerPlayNetworking.send(player, new dev.totem.nexus.network.NexusRefreshV2Payload(request.requestId(), result));
    }

    public static void sendTeleportRouteV2(ServerPlayer player, dev.totem.nexus.network.RequestNexusTeleportRouteV2Payload request) {
        if (!ServerPlayNetworking.canSend(player, dev.totem.nexus.network.NexusTeleportRouteV2Payload.TYPE)) return;
        AtomicBoolean replied = new AtomicBoolean();
        Consumer<Optional<NexusTeleportRouteSummary>> reply = summary -> {
            if (replied.compareAndSet(false, true)) {
                ServerPlayNetworking.send(player, new dev.totem.nexus.network.NexusTeleportRouteV2Payload(
                        request.requestId(), request.sourceType(), request.sourceUnitId(), request.targetUnitId(),
                        summary.orElse(NexusTeleportRouteSummary.UNAVAILABLE)));
            }
        };
        if (!queueTeleportRouteQuote(player, request.sourceType(), request.sourceUnitId(), request.targetUnitId(), reply)) {
            reply.accept(Optional.empty());
        }
    }

    static boolean queueTeleportRouteQuote(
            ServerPlayer player,
            String sourceType,
            UUID sourceUnitId,
            UUID targetUnitId,
            Consumer<Optional<NexusTeleportRouteSummary>> completion) {
        Optional<TeleportInterfaceContext> context = requireInterfaceContext(
                player, sourceType, sourceUnitId, false);
        if (context.isEmpty() || targetUnitId == null || targetUnitId.equals(sourceUnitId)
                || hasActiveTeleportSession(player.getUUID()) || completion == null) {
            return false;
        }
        routeSessions.cancel(player.getUUID());
        boolean queued = NexusTeleportRouteQuoteAuthority.submit(
                player, context.orElseThrow(), targetUnitId, result -> {
                    if (requireInterfaceContext(player, sourceType, sourceUnitId, false).isEmpty()) {
                        routeSessions.cancel(player.getUUID());
                        completion.accept(Optional.empty());
                        return;
                    }
                    if (result.isEmpty()) {
                        routeSessions.cancel(player.getUUID());
                        completion.accept(Optional.empty());
                        return;
                    }
                    NexusTeleportRouteQuoteAuthority.QuotedRoute quoted = result.orElseThrow();
                    NexusTeleportRouteSessionStore.PendingQuote pending = routeSessions.publish(
                            player.getUUID(), targetUnitId, quoted.binding());
                    if (!pending.fingerprint().securelyEquals(quoted.fingerprint())) {
                        routeSessions.cancel(player.getUUID());
                        completion.accept(Optional.empty());
                        return;
                    }
                    completion.accept(Optional.of(quoted.summary()));
                });
        if (!queued) routeSessions.cancel(player.getUUID());
        return queued;
    }

    public static void acceptTeleportRoute(
            ServerPlayer player, UUID targetUnitId, String routeFingerprint) {
        if (player == null || targetUnitId == null || routeFingerprint == null) return;
        if (hasActiveTeleportSession(player.getUUID())) return;
        Optional<TeleportInterfaceContext> context = currentInterfaceContext(player);
        if (context.isEmpty()) {
            routeSessions.cancel(player.getUUID());
            return;
        }
        NexusTeleportRouteFingerprint submitted = new NexusTeleportRouteFingerprint(routeFingerprint);
        Consumer<Optional<NexusTeleportRouteQuoteAuthority.QuotedRoute>> completion = onceRouteCompletion(result -> {
            if (result.isEmpty()) {
                routeSessions.cancel(player.getUUID());
                notify(player, Component.translatable(
                        "message.totem.space_unit.teleport_cancelled.interface_quote_changed"));
                return;
            }
            NexusTeleportRouteQuoteAuthority.QuotedRoute quoted = result.orElseThrow();
            NexusTeleportRouteSessionStore.Acceptance acceptance = routeSessions.accept(
                    player.getUUID(),
                    targetUnitId,
                    submitted,
                    player.level().getGameTime(),
                    quoted::binding);
            if (acceptance.status() != NexusTeleportRouteSessionStore.Status.ACCEPTED) {
                notify(player, Component.translatable(
                        "message.totem.space_unit.teleport_cancelled.interface_quote_changed"));
                return;
            }
            startAcceptedRoute(player, context.orElseThrow(), acceptance.session().orElseThrow());
        });
        boolean queued = NexusTeleportRouteQuoteAuthority.submit(
                player, context.orElseThrow(), targetUnitId, completion);
        if (!queued) completion.accept(Optional.empty());
    }

    static <T> Consumer<T> onceRouteCompletion(Consumer<T> completion) {
        AtomicBoolean completed = new AtomicBoolean();
        return value -> {
            if (completed.compareAndSet(false, true)) completion.accept(value);
        };
    }

    private static void startAcceptedRoute(
            ServerPlayer player,
            TeleportInterfaceContext context,
            NexusTeleportRouteSessionStore.AcceptedSession accepted) {
        NexusRecoveryGrace.cancel(player);
        teleportSessions.remove(player.getUUID());
        closeLandingSearch(player.getUUID());
        releaseTravelResources(player.getUUID());

        if (requireInterfaceContext(player, context.sourceType(), context.sourceId(), false).isEmpty()) {
            routeSessions.cancel(player.getUUID());
            return;
        }
        NexusTeleportRoute route = accepted.binding().route();
        NexusTeleportRoute.Node finalNode = route.nodes().getLast();
        Optional<TeleportTarget> target = resolveTeleportTarget(player, finalNode.id(), true, false);
        if (target.isEmpty() || target.get().type() != finalNode.type()
                || !target.get().dimension().equals(finalNode.dimension())
                || !target.get().pos().equals(finalNode.pos())) {
            routeSessions.cancel(player.getUUID());
            notify(player, Component.translatable(
                    "message.totem.space_unit.teleport_cancelled.interface_quote_changed"));
            return;
        }

        long gameTime = player.level().getGameTime();
        boolean started = NexusTeleportRouteReservationOrchestrator.start(
                routeReservations,
                player.getUUID(),
                route,
                node -> routeReservationEndpoint(player, node),
                gameTime,
                () -> {
                    NexusTeleportRouteEndpointLoadManager.AcquireStatus loadStatus =
                            routeEndpointLoads.acquireAccepted(
                                    accepted,
                                    gameTime,
                                    NexusTeleportRouteEndpointLoadManager.serverFactory(
                                            player.level().getServer()));
                    if (loadStatus != NexusTeleportRouteEndpointLoadManager.AcquireStatus.ACQUIRED) {
                        return false;
                    }
                    int prepareTicks = Math.max(1, accepted.binding().durationTicks());
                    teleportSessions.put(player.getUUID(), new TeleportSession(
                            player.getUUID(),
                            context.sourceType(),
                            context.sourceId(),
                            accepted.requestedTargetId(),
                            finalNode.type(),
                            player.level().dimension(),
                            player.blockPosition().immutable(),
                            context.interfaceType(),
                            context.interactionHand(),
                            context.mapId(),
                            context.boundUnitId(),
                            false,
                            false,
                            prepareTicks,
                            prepareTicks,
                            null,
                            accepted));
                    return true;
                });
        if (!started) {
            routeEndpointLoads.release(
                    player.getUUID(), NexusTeleportRouteEndpointLoadManager.ReleaseReason.FAILURE);
            routeSessions.cancel(player.getUUID());
            notify(player, Component.translatable(
                    "message.totem.space_unit.teleport_cancelled.route_busy"));
            return;
        }
        notify(player, Component.translatable(
                "message.totem.space_unit.teleport_started",
                target.get().name(),
                seconds(Math.max(1, accepted.binding().durationTicks()))));
    }

    public static void startTeleport(
            ServerPlayer player,
            String sourceType,
            UUID sourceUnitId,
            UUID targetUnitId) {
        NexusRecoveryGrace.cancel(player);
        teleportSessions.remove(player.getUUID());
        releaseRoute(player.getUUID());
        closeLandingSearch(player.getUUID());

        Optional<TeleportInterfaceContext> interfaceContext =
                requireInterfaceContext(player, sourceType, sourceUnitId, true);
        if (interfaceContext.isEmpty()) {
            return;
        }
        if (!interfaceContext.orElseThrow().interfaceType().canSelectTeleportDestination()) {
            notify(player, Component.translatable("message.totem.space_unit.management_only"));
            return;
        }

        Optional<MapSource> source = resolveMapSource(player, sourceType, sourceUnitId, true, true);
        if (source.isEmpty()) {
            return;
        }

        Optional<TeleportTarget> target = resolveTeleportTarget(player, targetUnitId, true, true);
        if (target.isEmpty()) {
            return;
        }

        TeleportQuote quote = calculateTeleportQuote(
                player,
                source.get(),
                target.get(),
                interfaceContext.get().interfaceType(),
                interfaceContext.get().mapId()
        );
        if (!quote.canTeleport()) {
            notify(player, Component.translatable(quote.blockedReason()));
            return;
        }

        ServerLevel targetLevel = player.level().getServer().getLevel(target.get().dimension());
        if (targetLevel == null) {
            notify(player, Component.translatable("message.totem.space_unit.teleport_cancelled.no_landing"));
            return;
        }

        List<TeleportRouteReservationStore.Endpoint> routeEndpoints = routeReservationEndpoints(
                player,
                source.get(),
                target.get()
        );
        if (!routeEndpoints.isEmpty()
                && !routeReservations.reserve(player.getUUID(), routeEndpoints, player.level().getGameTime())) {
            notify(player, Component.translatable("message.totem.space_unit.teleport_cancelled.route_busy"));
            return;
        }

        int prepareTicks = Math.max(1, quote.prepareTicks());
        teleportSessions.put(player.getUUID(), new TeleportSession(
                player.getUUID(),
                source.get().type(),
                source.get().id(),
                target.get().id(),
                target.get().type(),
                player.level().dimension(),
                player.blockPosition().immutable(),
                interfaceContext.get().interfaceType(),
                interfaceContext.get().interactionHand(),
                interfaceContext.get().mapId(),
                interfaceContext.get().boundUnitId(),
                quote.filledMapDataValid(),
                quote.interfaceBonusActive(),
                prepareTicks,
                prepareTicks,
                quote,
                null
        ));
        if (target.get().lodestoneAnchor()) {
            endpointLoads.put(player.getUUID(), new NexusEndpointLoad(targetLevel, target.get().pos(),
                    player.level().getServer().overworld().getGameTime()));
        }
        notify(player, Component.translatable(
                "message.totem.space_unit.teleport_started",
                target.get().name(),
                seconds(prepareTicks)
        ));
    }

    public static void setFavorite(ServerPlayer player, String sourceType, UUID sourceUnitId, UUID targetUnitId, boolean favorite) {
        Optional<TeleportInterfaceContext> context = requireInterfaceContext(player, sourceType, sourceUnitId, true);
        if (context.isEmpty()) {
            return;
        }
        MinecraftServer server = player.level().getServer();
        NexusSpaceUnitSavedData units = units(server);
        NexusSpaceDiscoverySavedData discovery = discovery(server);

        Optional<NexusSpaceUnitRecord> target = units.get(targetUnitId);
        if (target.isEmpty()
                || !NexusInterfaceAccess.allows(player, context.get(), target.get())) {
            notify(player, Component.translatable("message.totem.space_unit.no_permission"));
            return;
        }

        boolean changed = discovery.setAuthorizedFavorite(player.getUUID(), target.get().id(), favorite);
        if (changed) {
            notify(player, Component.translatable(favorite
                    ? "message.totem.space_unit.favorite_added"
                    : "message.totem.space_unit.favorite_removed",
                    target.get().name()));
        }

        resolveMapSource(player, sourceType, sourceUnitId, false)
                .ifPresent(source -> ServerPlayNetworking.send(
                        player,
                        buildMapPayload(player, source, visibleDiscoveredUnits(player))
                ));
    }

    public static void calibrateLodestone(ServerPlayer player, String sourceType, UUID sourceUnitId, UUID targetUnitId) {
        if (!requireManagementCapability(player, sourceType, sourceUnitId)) {
            return;
        }
        MinecraftServer server = player.level().getServer();
        Optional<MapSource> source = resolveMapSource(player, sourceType, sourceUnitId, true);
        if (source.isEmpty()) {
            return;
        }

        NexusSpaceUnitSavedData units = units(server);
        NexusSpaceDiscoverySavedData discovery = discovery(server);
        Optional<ManageableLodestone> target = resolveManageableLodestone(
                player,
                targetUnitId,
                Component.translatable("message.totem.space_unit.calibrate_missing"),
                Component.translatable("message.totem.space_unit.calibrate_too_far"),
                Component.translatable("message.totem.space_unit.calibrate_unloaded")
        );
        if (target.isEmpty()) {
            return;
        }

        Optional<NexusSpaceUnitRecord> calibrated = units.rescanLodestone(target.get().level(), target.get().unit().id());
        if (calibrated.isEmpty()) {
            notify(player, Component.translatable("message.totem.space_unit.calibrate_missing"));
            return;
        }

        SpaceStructureSnapshot structure = calibrated.get().structure();
        notify(player, Component.translatable(
                "message.totem.space_unit.calibrated",
                calibrated.get().name(),
                structure.tier(),
                Math.round(structure.resonance() * 100.0D)
        ));

        resolveMapSource(player, source.get().type(), source.get().id(), false)
                .ifPresent(refreshedSource -> ServerPlayNetworking.send(
                        player,
                        buildMapPayload(player, refreshedSource, visibleDiscoveredUnits(player))
                ));
    }

    /** Repairs exactly one server-advertised worn position using matching intact material from the player's inventory. */
    public static void repairLodestoneStructure(
            ServerPlayer player,
            String sourceType,
            UUID sourceUnitId,
            UUID targetUnitId,
            BlockPos wornPos) {
        if (wornPos == null || !requireManagementCapability(player, sourceType, sourceUnitId)) {
            return;
        }
        Optional<MapSource> source = resolveMapSource(player, sourceType, sourceUnitId, true);
        if (source.isEmpty()) {
            return;
        }
        Optional<ManageableLodestone> target = resolveManageableLodestone(
                player,
                targetUnitId,
                Component.translatable("message.totem.space_unit.maintenance_missing"),
                Component.translatable("message.totem.space_unit.maintenance_too_far"),
                Component.translatable("message.totem.space_unit.maintenance_unloaded")
        );
        if (target.isEmpty()) {
            return;
        }

        NexusSpaceUnitSavedData units = units(player.level().getServer());
        if (!units.wornLodestoneStructureBlocks(target.get().level(), target.get().unit().id()).contains(wornPos.immutable())) {
            notify(player, Component.translatable("message.totem.space_unit.maintenance_target_invalid"));
            return;
        }
        BlockState wornState = target.get().level().getBlockState(wornPos);
        TeleportArrayMaterialProfile wornProfile = TeleportArrayMaterialProfiles.profileFor(wornState);
        int cost = TeleportRouteLoadPolicy.maintenanceItemCost(target.get().unit().structure().maintenanceEfficiency());
        Optional<RepairMaterial> repairMaterial = findRepairMaterial(player, wornProfile.family(), cost);
        if (repairMaterial.isEmpty()) {
            notify(player, Component.translatable("message.totem.space_unit.maintenance_material_missing", cost, wornProfile.family()));
            return;
        }

        BlockState replacement = repairMaterial.get().block().withPropertiesOf(wornState);
        if (!units.repairLodestoneStructureBlock(target.get().level(), target.get().unit().id(), wornPos, replacement)) {
            notify(player, Component.translatable("message.totem.space_unit.maintenance_target_invalid"));
            return;
        }
        repairMaterial.get().stack().shrink(cost);
        LOGGER.info("Space Unit maintenance: player={} unit={} position={},{},{} family={} cost={}",
                player.getGameProfile().name(), target.get().unit().id(), wornPos.getX(), wornPos.getY(), wornPos.getZ(),
                wornProfile.family(), cost);
        notify(player, Component.translatable(
                "message.totem.space_unit.maintenance_completed",
                target.get().unit().name(), wornPos.getX(), wornPos.getY(), wornPos.getZ(), cost
        ));

        resolveMapSource(player, source.get().type(), source.get().id(), false)
                .ifPresent(refreshedSource -> ServerPlayNetworking.send(
                        player,
                        buildMapPayload(player, refreshedSource, visibleDiscoveredUnits(player))
                ));
    }

    public static void setLodestoneVisibility(
            ServerPlayer player,
            String sourceType,
            UUID sourceUnitId,
            UUID targetUnitId,
            String visibilityId) {
        if (!requireManagementCapability(player, sourceType, sourceUnitId)) {
            return;
        }
        MinecraftServer server = player.level().getServer();
        Optional<MapSource> source = resolveMapSource(player, sourceType, sourceUnitId, true);
        if (source.isEmpty()) {
            return;
        }

        Optional<SpaceUnitVisibility> visibility = managedVisibility(visibilityId);
        if (visibility.isEmpty()) {
            notify(player, Component.translatable("message.totem.space_unit.visibility_invalid"));
            return;
        }

        NexusSpaceUnitSavedData units = units(server);
        NexusSpaceDiscoverySavedData discovery = discovery(server);
        Optional<ManageableLodestone> target = resolveManageableLodestone(
                player,
                targetUnitId,
                Component.translatable("message.totem.space_unit.manage_missing"),
                Component.translatable("message.totem.space_unit.manage_too_far"),
                Component.translatable("message.totem.space_unit.manage_unloaded")
        );
        if (target.isEmpty()) {
            return;
        }

        NexusSpaceUnitRecord previous = target.get().unit();
        Optional<NexusSpaceUnitRecord> updated = units.setLodestoneVisibility(
                previous.id(),
                player.getUUID(),
                visibility.get(),
                target.get().level().getGameTime()
        );
        if (updated.isEmpty()) {
            notify(player, Component.translatable("message.totem.space_unit.no_permission"));
            return;
        }

        notify(player, Component.translatable(
                "message.totem.space_unit.visibility_updated",
                updated.get().name(),
                Component.translatable("message.totem.space_unit.visibility." + updated.get().visibility().id())
        ));

        sendPublicLodestoneVisibilityUpdate(player, previous, updated.get());

        resolveMapSource(player, source.get().type(), source.get().id(), false)
                .ifPresent(refreshedSource -> ServerPlayNetworking.send(
                        player,
                        buildMapPayload(player, refreshedSource, visibleDiscoveredUnits(player))
                ));
    }

    public static void setLodestoneName(
            ServerPlayer player,
            String sourceType,
            UUID sourceUnitId,
            UUID targetUnitId,
            String name) {
        if (!requireManagementCapability(player, sourceType, sourceUnitId)) {
            return;
        }
        MinecraftServer server = player.level().getServer();
        Optional<MapSource> source = resolveMapSource(player, sourceType, sourceUnitId, true);
        if (source.isEmpty()) {
            return;
        }

        String normalizedName = normalizeLodestoneName(name);
        if (normalizedName.isEmpty()) {
            notify(player, Component.translatable("message.totem.space_unit.name_invalid"));
            return;
        }

        NexusSpaceUnitSavedData units = units(server);
        NexusSpaceDiscoverySavedData discovery = discovery(server);
        Optional<ManageableLodestone> target = resolveManageableLodestone(
                player,
                targetUnitId,
                Component.translatable("message.totem.space_unit.manage_missing"),
                Component.translatable("message.totem.space_unit.manage_too_far"),
                Component.translatable("message.totem.space_unit.manage_unloaded")
        );
        if (target.isEmpty()) {
            return;
        }

        NexusSpaceUnitRecord previous = target.get().unit();
        Optional<NexusSpaceUnitRecord> updated = units.setLodestoneName(
                previous.id(),
                player.getUUID(),
                normalizedName,
                target.get().level().getGameTime()
        );
        if (updated.isEmpty()) {
            notify(player, Component.translatable("message.totem.space_unit.no_permission"));
            return;
        }

        notify(player, Component.translatable("message.totem.space_unit.name_updated", updated.get().name()));

        if (isPublicLodestone(updated.get()) && !previous.name().equals(updated.get().name())) {
            publishPublicSpaceUnitUpdate(
                    player.getName().getString(),
                    player.getName().getString() + " 將公開磁石重新命名為 " + updated.get().name()
            );
        }

        resolveMapSource(player, source.get().type(), source.get().id(), false)
                .ifPresent(refreshedSource -> ServerPlayNetworking.send(
                        player,
                        buildMapPayload(player, refreshedSource, visibleDiscoveredUnits(player))
                ));
    }

    public static Optional<dev.totem.nexus.network.AccessPlayersPayload> accessPlayers(
            ServerPlayer player, dev.totem.nexus.network.RequestAccessPlayersPayload request) {
        if (request.page() < 0 || request.requestId() < 0 || request.query().length() > 64
                || !Set.of(ACCESS_ROLE_ADMINISTRATOR, ACCESS_ROLE_ALLOWED).contains(request.role())
                || !requireManagementCapability(player, request.sourceType(), request.sourceId())
                || resolveMapSource(player, request.sourceType(), request.sourceId(), true).isEmpty()) return Optional.empty();
        var target = resolveManageableLodestone(player, request.targetId(),
                Component.translatable("message.totem.space_unit.manage_missing"),
                Component.translatable("message.totem.space_unit.manage_too_far"),
                Component.translatable("message.totem.space_unit.manage_unloaded"));
        if (target.isEmpty()) return Optional.empty();
        var unit = target.get().unit();
        if (ACCESS_ROLE_ADMINISTRATOR.equals(request.role()) && !unit.owner().equals(player.getUUID())) return Optional.empty();
        var server = player.level().getServer();
        var page = dev.totem.core.api.v1.player.TotemPlayerDirectoryApi.search(server, request.query(), request.page(),
                dev.totem.nexus.network.AccessPlayersPayload.PAGE_SIZE, Set.of(unit.owner()));
        var members = ACCESS_ROLE_ADMINISTRATOR.equals(request.role()) ? unit.administrators() : unit.allowedPlayers();
        var entries = page.players().stream()
                .map(p -> new dev.totem.nexus.network.AccessPlayersPayload.Entry(p.id(), p.name(),
                        p.online(), members.contains(p.id()))).toList();
        return Optional.of(new dev.totem.nexus.network.AccessPlayersPayload(request.sourceType(), request.sourceId(),
                request.targetId(), request.role(), page.page(), page.totalPages(), request.requestId(), entries));
    }

    public static void setLodestoneAccess(
            ServerPlayer player,
            String sourceType,
            UUID sourceUnitId,
            UUID targetUnitId,
            String roleId,
            String targetPlayerName,
            boolean enabled) {
        if (!requireManagementCapability(player, sourceType, sourceUnitId)) {
            return;
        }
        MinecraftServer server = player.level().getServer();
        Optional<MapSource> source = resolveMapSource(player, sourceType, sourceUnitId, true);
        if (source.isEmpty()) {
            return;
        }

        String normalizedRole = roleId == null ? "" : roleId.trim().toLowerCase(Locale.ROOT);
        if (!ACCESS_ROLE_ADMINISTRATOR.equals(normalizedRole) && !ACCESS_ROLE_ALLOWED.equals(normalizedRole)) {
            notify(player, Component.translatable("message.totem.space_unit.access_invalid"));
            return;
        }

        String normalizedPlayerName = targetPlayerName == null ? "" : targetPlayerName.trim();
        if (normalizedPlayerName.isEmpty()) {
            notify(player, Component.translatable("message.totem.space_unit.access_name_invalid"));
            return;
        }

        var targetPlayer = dev.totem.core.api.v1.player.TotemPlayerDirectoryApi.find(server, normalizedPlayerName).orElse(null);
        if (targetPlayer == null) {
            notify(player, Component.translatable("message.totem.space_unit.access_player_missing", normalizedPlayerName));
            return;
        }

        NexusSpaceUnitSavedData units = units(server);
        Optional<ManageableLodestone> target = resolveManageableLodestone(
                player,
                targetUnitId,
                Component.translatable("message.totem.space_unit.manage_missing"),
                Component.translatable("message.totem.space_unit.manage_too_far"),
                Component.translatable("message.totem.space_unit.manage_unloaded")
        );
        if (target.isEmpty()) {
            return;
        }

        NexusSpaceUnitRecord previous = target.get().unit();
        if (previous.owner().equals(targetPlayer.id())) {
            notify(player, Component.translatable("message.totem.space_unit.access_owner_target"));
            return;
        }

        Optional<NexusSpaceUnitRecord> updated;
        if (ACCESS_ROLE_ADMINISTRATOR.equals(normalizedRole)) {
            if (!previous.owner().equals(player.getUUID())) {
                notify(player, Component.translatable("message.totem.space_unit.access_owner_only"));
                return;
            }
            updated = units.setLodestoneAdministrator(
                    previous.id(),
                    player.getUUID(),
                    targetPlayer.id(),
                    enabled,
                    target.get().level().getGameTime()
            );
        } else {
            updated = units.setLodestoneAllowedPlayer(
                    previous.id(),
                    player.getUUID(),
                    targetPlayer.id(),
                    enabled,
                    target.get().level().getGameTime()
            );
        }

        if (updated.isEmpty()) {
            notify(player, Component.translatable("message.totem.space_unit.no_permission"));
            return;
        }

        notify(player, Component.translatable(
                "message.totem.space_unit.access_updated",
                Component.literal(targetPlayer.name()),
                Component.translatable("message.totem.space_unit.access_role." + normalizedRole),
                Component.translatable(enabled
                        ? "message.totem.space_unit.access_granted"
                        : "message.totem.space_unit.access_revoked")
        ));

        resolveMapSource(player, source.get().type(), source.get().id(), false)
                .ifPresent(refreshedSource -> ServerPlayNetworking.send(
                        player,
                        buildMapPayload(player, refreshedSource, visibleDiscoveredUnits(player))
                ));
    }

    public static void sendFriendList(ServerPlayer player) {
        if (!requireManagementCapability(player)) {
            return;
        }
        sendFriendListUnchecked(player);
    }

    private static void sendFriendListUnchecked(ServerPlayer player) {
        MinecraftServer server = player.level().getServer();
        NexusFriendSavedData friendData = friends(server);
        UUID playerId = player.getUUID();
        List<SpaceUnitFriendsPayload.Entry> entries = new ArrayList<>();

        for (UUID friendId : friendData.friendsOf(playerId)) {
            entries.add(friendEntry(server, friendId, "friend"));
        }
        for (UUID targetId : friendData.outgoingInviteTargets(playerId)) {
            entries.add(friendEntry(server, targetId, "outgoing"));
        }
        for (UUID sourceId : friendData.incomingInviteSources(playerId)) {
            entries.add(friendEntry(server, sourceId, "incoming"));
        }

        entries.sort(Comparator
                .comparingInt((SpaceUnitFriendsPayload.Entry entry) -> friendStatusSort(entry.status()))
                .thenComparing((SpaceUnitFriendsPayload.Entry entry) -> !entry.online())
                .thenComparing(SpaceUnitFriendsPayload.Entry::name, String.CASE_INSENSITIVE_ORDER));
        ServerPlayNetworking.send(player, new SpaceUnitFriendsPayload(entries));
    }

    public static void removeFriend(ServerPlayer player, UUID friendId) {
        if (!requireManagementCapability(player)) {
            return;
        }
        if (friendId == null || player.getUUID().equals(friendId)) {
            notify(player, Component.translatable("message.totem.space_unit.friend_invalid"));
            sendFriendList(player);
            return;
        }

        MinecraftServer server = player.level().getServer();
        NexusFriendSavedData friendData = friends(server);
        UUID playerId = player.getUUID();
        boolean removed = friendData.removeRelationship(playerId, friendId);
        if (!removed) {
            notify(player, Component.translatable("message.totem.space_unit.friend_remove_missing"));
            sendFriendList(player);
            return;
        }

        String otherName = playerDisplayName(server, friendId);
        notify(player, Component.translatable("message.totem.space_unit.friend_removed", otherName));
        sendFriendList(player);

        ServerPlayer other = server.getPlayerList().getPlayer(friendId);
        if (other != null) {
            notify(other, Component.translatable("message.totem.space_unit.friend_removed_by", player.getName()));
            currentInterfaceContext(other)
                    .filter(context -> context.interfaceType().canManageFriends())
                    .ifPresent(context -> sendFriendListUnchecked(other));
        }
    }

    public static void tickTeleportSessions(MinecraftServer server) {
        routeReservations.expire(server.overworld().getGameTime());
        if (teleportSessions.isEmpty() && landingSearchSessions.isEmpty() && routeReservations.isEmpty()) {
            return;
        }

        Iterator<Map.Entry<UUID, TeleportSession>> iterator = teleportSessions.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, TeleportSession> entry = iterator.next();
            TeleportSession session = entry.getValue();
            ServerPlayer player = server.getPlayerList().getPlayer(session.playerId());
            if (player == null) {
                iterator.remove();
                releaseRoute(session.playerId());
                continue;
            }

            Component cancelReason = teleportCancelReason(player, session);
            if (cancelReason != null) {
                iterator.remove();
                releaseRoute(session.playerId());
                notify(player, cancelReason);
                continue;
            }

            if (session.acceptedRoute() != null) {
                long gameTime = server.overworld().getGameTime();
                Optional<List<TeleportRouteReservationStore.Endpoint>> endpoints =
                        routedRouteReservationEndpoints(
                                player, session.acceptedRoute().binding().route());
                if (gameTime > session.acceptedRoute().binding().expiresAtGameTime()
                        || endpoints.isEmpty()
                        || !routeReservations.isStillValid(
                                session.playerId(), endpoints.orElse(List.of()), gameTime)) {
                    iterator.remove();
                    releaseRoute(session.playerId());
                    notify(player, Component.translatable(
                            "message.totem.space_unit.teleport_cancelled.interface_quote_changed"));
                    continue;
                }
                NexusTeleportRouteEndpointLoadManager.PollStatus loadStatus =
                        routeEndpointLoads.poll(session.playerId(), gameTime);
                if (loadStatus == NexusTeleportRouteEndpointLoadManager.PollStatus.LOADING) {
                    continue;
                }
                if (loadStatus != NexusTeleportRouteEndpointLoadManager.PollStatus.READY) {
                    iterator.remove();
                    releaseRoute(session.playerId());
                    notify(player, Component.translatable(
                            "message.totem.space_unit.teleport_cancelled.load_timeout"));
                    continue;
                }
                TeleportSession next = session.tick();
                if (next.remainingTicks() > 0) {
                    entry.setValue(next);
                    continue;
                }
                iterator.remove();
                beginRoutedLandingSearch(player, session);
                continue;
            }

            Optional<MapSource> source = resolveMapSource(player, session.sourceType(), session.sourceUnitId(), false);
            if (source.isEmpty()) {
                iterator.remove();
                releaseRoute(session.playerId());
                notify(player, Component.translatable("message.totem.space_unit.teleport_cancelled.source"));
                continue;
            }

            Optional<TeleportTarget> target = resolveTeleportTarget(player, session.targetUnitId(), false);
            if (target.isEmpty()) {
                iterator.remove();
                releaseRoute(session.playerId());
                notify(player, targetCancelReason(player, session.targetType(), session.targetUnitId()));
                continue;
            }

            NexusEndpointLoad load = endpointLoads.get(session.playerId());
            if (load != null) {
                if (load.failed(server.overworld().getGameTime())) {
                    iterator.remove();
                    releaseRoute(session.playerId());
                    notify(player, Component.translatable("message.totem.space_unit.teleport_cancelled.load_timeout"));
                    continue;
                }
                if (!load.ready()) continue;
                target = resolveTeleportTarget(player, session.targetUnitId(), false, true);
                if (target.isEmpty()) {
                    iterator.remove();
                    releaseRoute(session.playerId());
                    notify(player, targetCancelReason(player, session.targetType(), session.targetUnitId()));
                    continue;
                }
            }
            TeleportQuote quote = calculateTeleportQuote(
                    player,
                    source.get(),
                    target.get(),
                    session.interfaceType(),
                    session.mapId(),
                    session.interfaceType() == TeleportInterfaceType.FILLED_MAP ? session.filledMapBonusActiveAtStart() : null
            );
            if (filledMapSessionQuoteInvalid(session, quote)) {
                iterator.remove();
                releaseRoute(session.playerId());
                notify(player, Component.translatable(
                        "message.totem.space_unit.teleport_cancelled.interface_quote_changed"));
                continue;
            }
            if (!quote.canTeleport()) {
                iterator.remove();
                releaseRoute(session.playerId());
                notify(player, Component.translatable(quote.blockedReason()));
                continue;
            }

            TeleportSession next = session.tick();
            if (next.remainingTicks() > 0) {
                entry.setValue(next);
                continue;
            }

            iterator.remove();
            completeTeleport(player, source.get(), target.get(), quote, session);
        }
        tickLandingSearchSessions(server);
    }

    public static void tickLodestoneIntegrity(MinecraftServer server) {
        lodestoneValidationTicker++;
        if (lodestoneValidationTicker < LODESTONE_VALIDATION_INTERVAL_TICKS) {
            return;
        }
        lodestoneValidationTicker = 0;

        long gameTime = server.overworld().getGameTime();
        pendingLodestoneRegistrations.entrySet().removeIf(entry -> entry.getValue().isExpired(gameTime));
        teleportInterfaceContexts.entrySet().removeIf(entry -> entry.getValue().isExpired(gameTime));
        mapPageRequestTicks.keySet().removeIf(id -> !teleportInterfaceContexts.containsKey(id));

        NexusSpaceUnitSavedData units = units(server);
        for (NexusSpaceUnitRecord unit : units.activeLodestones()) {
            ServerLevel level = server.getLevel(unit.dimension());
            if (level == null || !level.isLoaded(unit.pos())) {
                continue;
            }
            if (!level.getBlockState(unit.pos()).is(Blocks.LODESTONE)) {
                units.disableLodestone(unit.dimension(), unit.pos(), level.getGameTime());
            }
        }
    }

    public static void cancelTeleport(ServerPlayer player, Component reason) {
        boolean cancelled = teleportSessions.remove(player.getUUID()) != null;
        cancelled = closeLandingSearch(player.getUUID()) || cancelled;
        // A successful routed commit has already left every active-travel map by
        // the time arrival damage is applied, but its reservation intentionally
        // remains for cooldown recovery.  Damage after arrival must not release
        // that completed reservation as though travel were still in progress.
        if (cancelled || routedCommitPending.containsKey(player.getUUID())) {
            cancelled = releaseRoute(player.getUUID()) || cancelled;
        }
        if (cancelled) {
            notify(player, reason);
        }
    }

    static boolean hasEndpointLoad(UUID playerId) { return endpointLoads.containsKey(playerId); }

    static boolean hasActiveTeleportSession(UUID playerId) {
        return teleportSessions.containsKey(playerId)
                || landingSearchSessions.containsKey(playerId)
                || routedCommitPending.containsKey(playerId);
    }

    static boolean hasActiveRoutedEndpointLoadOrSession(UUID playerId) {
        return routeEndpointLoads.hasActiveLoad(playerId)
                || routeSessions.accepted(playerId).isPresent();
    }

    static boolean hasRouteReservation(UUID playerId) {
        return routeReservations.contains(playerId);
    }

    private static long landingDeadline(UUID playerId, long now) {
        NexusEndpointLoad load = endpointLoads.get(playerId);
        return load == null ? now + 200 : load.landingDeadline(now);
    }

    private static boolean releaseRoute(UUID playerId) {
        boolean released = releaseTravelResources(playerId);
        boolean routedSession = routeSessions.accepted(playerId).isPresent();
        routeSessions.cancel(playerId);
        return released || routedSession;
    }

    private static boolean releaseTravelResources(UUID playerId) {
        NexusEndpointLoad load = endpointLoads.remove(playerId);
        if (load != null) load.close();
        boolean routedLoad = routeEndpointLoads.release(
                playerId, NexusTeleportRouteEndpointLoadManager.ReleaseReason.CANCELLED);
        routedCommitPending.remove(playerId);
        return routeReservations.release(playerId) || load != null || routedLoad;
    }

    private static boolean closeLandingSearch(UUID playerId) {
        LandingSearchSession pending = landingSearchSessions.remove(playerId);
        if (pending == null) {
            return false;
        }
        pending.search().close();
        return true;
    }

    private static void clearTeleportSessions() {
        endpointLoads.values().forEach(NexusEndpointLoad::close);
        endpointLoads.clear();
        routeEndpointLoads.clearForServerStop();
        routedCommitPending.clear();
        teleportSessions.clear();
        landingSearchSessions.values().forEach(pending -> pending.search().close());
        landingSearchSessions.clear();
        routeReservations.clear();
        routeSessions.clear();
    }

    private static Optional<ManageableLodestone> resolveManageableLodestone(
            ServerPlayer player,
            UUID targetUnitId,
            Component missingMessage,
            Component tooFarMessage,
            Component unloadedMessage) {
        MinecraftServer server = player.level().getServer();
        NexusSpaceUnitSavedData units = units(server);
        NexusSpaceDiscoverySavedData discovery = discovery(server);
        Optional<NexusSpaceUnitRecord> targetUnit = units.get(targetUnitId);
        if (targetUnit.isEmpty()
                || targetUnit.get().status() != SpaceUnitStatus.ACTIVE
                || !targetUnit.get().isLodestoneAnchor()) {
            notify(player, missingMessage);
            return Optional.empty();
        }

        NexusSpaceUnitRecord target = targetUnit.get();
        if (!target.canManage(player.getUUID())) {
            notify(player, Component.translatable("message.totem.space_unit.no_permission"));
            return Optional.empty();
        }
        if (!discovery.hasDiscovered(player.getUUID(), target.id())) {
            notify(player, Component.translatable("message.totem.space_unit.teleport_cancelled.target_unexplored"));
            return Optional.empty();
        }
        if (!isNearSource(player, target)) {
            notify(player, tooFarMessage);
            return Optional.empty();
        }

        ServerLevel targetLevel = server.getLevel(target.dimension());
        if (targetLevel == null || !targetLevel.isLoaded(target.pos())) {
            notify(player, unloadedMessage);
            return Optional.empty();
        }
        if (!targetLevel.getBlockState(target.pos()).is(Blocks.LODESTONE)) {
            units.disableLodestone(target.dimension(), target.pos(), targetLevel.getGameTime());
            notify(player, missingMessage);
            return Optional.empty();
        }
        return Optional.of(new ManageableLodestone(target, targetLevel));
    }

    private static Optional<SpaceUnitVisibility> managedVisibility(String visibilityId) {
        if (SpaceUnitVisibility.PRIVATE.id().equalsIgnoreCase(visibilityId)) {
            return Optional.of(SpaceUnitVisibility.PRIVATE);
        }
        if (SpaceUnitVisibility.FRIENDS.id().equalsIgnoreCase(visibilityId)) {
            return Optional.of(SpaceUnitVisibility.FRIENDS);
        }
        if (SpaceUnitVisibility.PUBLIC.id().equalsIgnoreCase(visibilityId)) {
            return Optional.of(SpaceUnitVisibility.PUBLIC);
        }
        return Optional.empty();
    }

    private static String normalizeLodestoneName(String name) {
        if (name == null) {
            return "";
        }
        String normalized = name.trim().replaceAll("\\s+", " ");
        if (normalized.length() > MAX_LODESTONE_NAME_LENGTH) {
            normalized = normalized.substring(0, MAX_LODESTONE_NAME_LENGTH).trim();
        }
        return normalized;
    }

    private static boolean canView(ServerPlayer player, NexusSpaceUnitRecord unit) {
        return unit.canView(player.getUUID(), friends(player.level().getServer()).areFriends(player.getUUID(), unit.owner()));
    }

    private static SpaceUnitFriendsPayload.Entry friendEntry(MinecraftServer server, UUID playerId, String status) {
        ServerPlayer onlinePlayer = server.getPlayerList().getPlayer(playerId);
        return new SpaceUnitFriendsPayload.Entry(
                playerId,
                onlinePlayer == null ? shortPlayerId(playerId) : onlinePlayer.getName().getString(),
                onlinePlayer != null,
                status
        );
    }

    private static int friendStatusSort(String status) {
        return switch (status) {
            case "friend" -> 0;
            case "incoming" -> 1;
            case "outgoing" -> 2;
            default -> 3;
        };
    }

    public static String playerDisplayName(MinecraftServer server, UUID playerId) {
        ServerPlayer player = server.getPlayerList().getPlayer(playerId);
        if (player != null) {
            return player.getName().getString();
        }
        return server.services().nameToIdCache().get(playerId)
                .map(net.minecraft.server.players.NameAndId::name)
                .filter(name -> !name.isBlank())
                .orElseGet(() -> shortPlayerId(playerId));
    }

    private static String shortPlayerId(UUID playerId) {
        String id = playerId.toString();
        return id.length() <= 8 ? id : id.substring(0, 8);
    }

    private static List<NexusSpaceUnitRecord> visibleDiscoveredUnits(ServerPlayer player) {
        MinecraftServer server = player.level().getServer();
        TeleportInterfaceContext context = currentInterfaceContext(player).orElse(null);
        if (context != null && context.interfaceType().hasMapVisualization()) {
            List<NexusSpaceUnitRecord> candidates = new ArrayList<>(units(server).activeLodestones());
            candidates.addAll(units(server).deathNodes());
            return candidates.stream().filter(unit -> NexusInterfaceAccess.allows(player, context, unit)).toList();
        }
        return units(server).getVisibleDiscoveredUnits(player.getUUID(), discovery(server), friends(server));
    }

    private static void disableLodestoneAt(ServerLevel level, BlockPos pos) {
        NexusSpaceUnitSavedData units = units(level.getServer());
        Optional<NexusSpaceUnitRecord> previous = units.getLodestone(level.dimension(), pos);
        boolean disabled = units.disableLodestone(level.dimension(), pos, level.getGameTime());
        if (disabled) {
            previous.filter(NexusSpaceUnitAuthority::isPublicLodestone)
                    .ifPresent(unit -> publishPublicSpaceUnitUpdate(
                            "server",
                            "公開磁石已被移除：" + unit.name()
                    ));
        }
    }

    private static void disableMissingLodestone(MinecraftServer server, NexusSpaceUnitRecord unit) {
        if (!unit.isLodestoneAnchor()) {
            return;
        }

        ServerLevel level = server.getLevel(unit.dimension());
        if (level != null && level.isLoaded(unit.pos()) && !level.getBlockState(unit.pos()).is(Blocks.LODESTONE)) {
            boolean disabled = units(server).disableLodestone(unit.dimension(), unit.pos(), level.getGameTime());
            if (disabled && isPublicLodestone(unit)) {
                publishPublicSpaceUnitUpdate("server", "公開磁石已失效：" + unit.name());
            }
        }
    }

    private static void sendPublicLodestoneVisibilityUpdate(ServerPlayer player, NexusSpaceUnitRecord previous, NexusSpaceUnitRecord updated) {
        if (!previous.isLodestoneAnchor() || !updated.isLodestoneAnchor() || previous.visibility() == updated.visibility()) {
            return;
        }
        boolean wasPublic = isPublicLodestone(previous);
        boolean isPublic = isPublicLodestone(updated);
        if (!wasPublic && isPublic) {
            publishPublicSpaceUnitUpdate(
                    player.getName().getString(),
                    player.getName().getString() + " 公開了磁石：" + updated.name()
            );
        } else if (wasPublic && !isPublic) {
            publishPublicSpaceUnitUpdate(
                    player.getName().getString(),
                    player.getName().getString() + " 取消公開磁石：" + updated.name()
            );
        }
    }

    private static boolean isPublicLodestone(NexusSpaceUnitRecord unit) {
        return unit.isLodestoneAnchor()
                && unit.status() == SpaceUnitStatus.ACTIVE
                && unit.visibility() == SpaceUnitVisibility.PUBLIC;
    }

    private static void publishDeathBackpackRecovered(String playerName) {
        TotemEventBus.publish(new DeathBackpackRecoveredEvent(playerName));
    }

    private static void publishPublicSpaceUnitUpdate(String actor, String message) {
        TotemEventBus.publish(new SpaceUnitPublicUpdateEvent(actor, message));
    }

    private static boolean confirmPendingLodestoneRegistration(
            ServerPlayer player,
            ServerLevel level,
            InteractionHand hand,
            TeleportInterfaceItemResolver.RegistrationInput input,
            BlockPos pos,
            SpaceStructureSnapshot preview) {
        UUID playerId = player.getUUID();
        long gameTime = level.getServer().overworld().getGameTime();
        PendingLodestoneRegistration pending = pendingLodestoneRegistrations.get(playerId);
        if (pending != null && pending.matches(level.dimension(), pos, hand, input, gameTime)
                && pending.matchesHeld(player)) {
            pendingLodestoneRegistrations.remove(playerId);
            return true;
        }
        if (pending != null) pendingLodestoneRegistrations.remove(playerId);

        pendingLodestoneRegistrations.put(playerId, new PendingLodestoneRegistration(
                playerId,
                level.dimension(),
                pos.immutable(),
                hand,
                input.type(),
                input.mapId(),
                input.boundUnitId(),
                gameTime + LODESTONE_REGISTRATION_CONFIRM_TICKS
        ));
        sendRegistrationPreview(player, level, pos, preview);
        notify(player, Component.translatable(
                "message.totem.space_unit.registration_preview",
                preview.tier(),
                Math.round(preview.resonance() * 100.0D),
                Math.round(preview.completeness() * 100.0D),
                Math.round(preview.wear() * 100.0D)
        ));
        notify(player, Component.translatable(
                "message.totem.space_unit.registration_confirm",
                seconds(LODESTONE_REGISTRATION_CONFIRM_TICKS)
        ));
        return false;
    }

    private static void sendRegistrationPreview(
            ServerPlayer player,
            ServerLevel level,
            BlockPos pos,
            SpaceStructureSnapshot preview) {
        ServerPlayNetworking.send(player, new SpaceUnitRegistrationPreviewPayload(
                level.dimension().identifier().toString(),
                pos.getX(),
                pos.getY(),
                pos.getZ(),
                preview.tier(),
                (int) Math.round(preview.resonance() * 100.0D),
                (int) Math.round(preview.completeness() * 100.0D),
                (int) Math.round(preview.wear() * 100.0D),
                seconds(LODESTONE_REGISTRATION_CONFIRM_TICKS)
        ));
    }

    public static void confirmLodestoneRegistration(
            ServerPlayer player,
            String dimensionId,
            int x,
            int y,
            int z) {
        MinecraftServer server = player.level().getServer();
        UUID playerId = player.getUUID();
        if (player.isSpectator()) {
            pendingLodestoneRegistrations.remove(playerId);
            notify(player, Component.translatable("message.totem.space_unit.no_permission"));
            return;
        }
        long gameTime = server.overworld().getGameTime();
        BlockPos pos = new BlockPos(x, y, z);
        PendingLodestoneRegistration pending = pendingLodestoneRegistrations.get(playerId);
        if (pending == null
                || pending.isExpired(gameTime)
                || !pending.matchesDimensionId(dimensionId)
                || !pending.pos().equals(pos)) {
            pendingLodestoneRegistrations.remove(playerId);
            notify(player, Component.translatable("message.totem.space_unit.registration_expired"));
            return;
        }

        ServerLevel level = server.getLevel(pending.dimension());
        if (level == null || !level.isLoaded(pos)) {
            notify(player, Component.translatable("message.totem.space_unit.manage_unloaded"));
            return;
        }
        if (!player.level().dimension().equals(pending.dimension()) || !isValidBlockInteraction(player, pos)) {
            notify(player, Component.translatable("message.totem.space_unit.too_far"));
            return;
        }
        if (!level.getBlockState(pos).is(Blocks.LODESTONE)) {
            pendingLodestoneRegistrations.remove(playerId);
            notify(player, Component.translatable("message.totem.space_unit.manage_missing"));
            return;
        }

        if (!pending.matchesHeld(player)) {
            pendingLodestoneRegistrations.remove(playerId);
            notify(player, Component.translatable("message.totem.space_unit.registration_item_changed"));
            return;
        }

        NexusSpaceUnitSavedData units = units(server);
        Optional<NexusSpaceUnitRecord> existing = units.getLodestone(level.dimension(), pos);
        if (existing.isPresent() && !canView(player, existing.get())) {
            pendingLodestoneRegistrations.remove(playerId);
            notify(player, Component.translatable("message.totem.space_unit.no_permission"));
            return;
        }

        TeleportInterfaceItemResolver.RegistrationInput pendingInput = pending.input();
        ItemStack heldStack = player.getItemInHand(pending.hand());
        if (!isExactBindingInput(player, pending.hand(), heldStack, pendingInput)) {
            pendingLodestoneRegistrations.remove(playerId);
            notify(player, Component.translatable("message.totem.space_unit.registration_item_changed"));
            return;
        }
        NexusSpaceUnitRecord unit = existing.orElseGet(() -> units.getOrCreateLodestone(level, pos, player));
        pendingLodestoneRegistrations.remove(playerId);
        if (!bindInterface(player, pending.hand(), heldStack, pendingInput, level, pos, unit.id())) {
            notify(player, Component.translatable("message.totem.space_unit.registration_item_changed"));
            return;
        }
        level.playSound(null, pos, SoundEvents.LODESTONE_COMPASS_LOCK, SoundSource.PLAYERS, 1.0F, 1.0F);
        notify(player, Component.translatable(
                existing.isPresent()
                        ? "message.totem.space_unit.bound"
                        : "message.totem.space_unit.registered",
                unit.name()
        ));
    }

    private static InteractionResult handlePlayerInterfaceUse(ServerPlayer player, ServerPlayer target) {
        if (player.getUUID().equals(target.getUUID())) {
            notify(player, Component.translatable("message.totem.space_unit.friend_self"));
            return InteractionResult.SUCCESS;
        }

        NexusFriendSavedData.FriendActionResult result = friends(player.level().getServer())
                .inviteOrAccept(player.getUUID(), target.getUUID());
        switch (result) {
            case ACCEPTED -> {
                notify(player, Component.translatable("message.totem.space_unit.friend_added", target.getName()));
                notify(target, Component.translatable("message.totem.space_unit.friend_added", player.getName()));
            }
            case INVITED -> {
                notify(player, Component.translatable("message.totem.space_unit.friend_invite_sent", target.getName()));
                notify(target, Component.translatable("message.totem.space_unit.friend_invite_received", player.getName()));
            }
            case PENDING -> notify(player, Component.translatable("message.totem.space_unit.friend_invite_pending", target.getName()));
            case ALREADY_FRIENDS -> notify(player, Component.translatable("message.totem.space_unit.friend_already", target.getName()));
            case INVALID -> notify(player, Component.translatable("message.totem.space_unit.friend_invalid"));
        }
        return InteractionResult.SUCCESS;
    }

    static InteractionResult handlePlayerInterfaceActivation(
            ServerPlayer player,
            ServerPlayer target,
            InteractionHand hand,
            TeleportInterfaceItemResolver.ResolvedInterface expectedInterface) {
        if (player == null || target == null || hand == null || expectedInterface == null
                || player.isSpectator() || !expectedInterface.type().canManageFriends()) {
            return InteractionResult.SUCCESS;
        }
        Optional<TeleportInterfaceItemResolver.ResolvedInterface> held =
                TeleportInterfaceItemResolver.resolve(player, hand);
        boolean heldMap = expectedInterface.type() == TeleportInterfaceType.FILLED_MAP;
        if (held.isEmpty() || !held.get().equals(expectedInterface)
                || (!heldMap && (expectedInterface.boundUnitId() == null
                || !validateBoundInterfaceSource(player, expectedInterface.boundUnitId(), true)))
                || (heldMap && establishInterfaceContext(
                player, hand, SOURCE_TYPE_PLAYER, player.getUUID()).isEmpty())) {
            return InteractionResult.SUCCESS;
        }
        return handlePlayerInterfaceUse(player, target);
    }

    private static InteractionResult handleLodestoneUse(
            ServerPlayer player,
            ServerLevel level,
            InteractionHand hand,
            ItemStack stack,
            TeleportInterfaceItemResolver.RegistrationInput input,
            BlockPos pos) {
        if (!isValidBlockInteraction(player, pos)) {
            notify(player, Component.translatable("message.totem.space_unit.too_far"));
            return InteractionResult.SUCCESS;
        }

        NexusSpaceUnitSavedData units = units(level.getServer());
        Optional<NexusSpaceUnitRecord> existing = units.getLodestone(level.dimension(), pos);
        NexusSpaceUnitRecord unit;
        boolean created = existing.isEmpty();
        if (existing.isPresent()) {
            unit = existing.get();
            if (!canView(player, unit)) {
                notify(player, Component.translatable("message.totem.space_unit.no_permission"));
                return InteractionResult.SUCCESS;
            }
        } else {
            SpaceStructureSnapshot preview = units.previewLodestoneStructure(level, pos);
            if (!confirmPendingLodestoneRegistration(player, level, hand, input, pos, preview)) {
                return InteractionResult.SUCCESS;
            }
            if (!isExactBindingInput(player, hand, stack, input)) {
                notify(player, Component.translatable("message.totem.space_unit.registration_item_changed"));
                return InteractionResult.SUCCESS;
            }
            unit = units.getOrCreateLodestone(level, pos, player);
        }

        if (!bindInterface(player, hand, stack, input, level, pos, unit.id())) {
            notify(player, Component.translatable("message.totem.space_unit.registration_item_changed"));
            return InteractionResult.SUCCESS;
        }
        level.playSound(null, pos, SoundEvents.LODESTONE_COMPASS_LOCK, SoundSource.PLAYERS, 1.0F, 1.0F);
        if (created) {
            notify(player, Component.translatable("message.totem.space_unit.registered", unit.name()));
            return InteractionResult.SUCCESS;
        }

        if (!discovery(level.getServer()).hasDiscovered(player.getUUID(), unit.id())) {
            notify(player, Component.translatable("message.totem.space_unit.bound_explore_to_open", unit.name()));
            return InteractionResult.SUCCESS;
        }

        openLodestoneMap(player, hand, unit.id());
        return InteractionResult.SUCCESS;
    }

    static InteractionResult handleLodestoneActivation(
            ServerPlayer player,
            ServerLevel level,
            InteractionHand hand,
            BlockPos pos,
            TeleportInterfaceItemResolver.ResolvedInterface expectedInterface) {
        if (player == null || player.isSpectator() || level == null || hand == null || pos == null || expectedInterface == null) {
            return InteractionResult.SUCCESS;
        }
        Optional<TeleportInterfaceItemResolver.ResolvedInterface> held =
                TeleportInterfaceItemResolver.resolve(player, hand);
        boolean heldMap = expectedInterface.type() == TeleportInterfaceType.FILLED_MAP;
        if (held.isEmpty() || !held.get().equals(expectedInterface)
                || !expectedInterface.type().canDiscover()
                || (!heldMap && (expectedInterface.boundUnitId() == null
                || !validateBoundInterfaceSource(player, expectedInterface.boundUnitId(), true)))
                || (heldMap && establishInterfaceContext(
                player, hand, SOURCE_TYPE_PLAYER, player.getUUID()).isEmpty())) {
            return InteractionResult.SUCCESS;
        }
        if (!level.isLoaded(pos) || !level.getBlockState(pos).is(Blocks.LODESTONE)) {
            notify(player, Component.translatable("message.totem.space_unit.manage_missing"));
            return InteractionResult.SUCCESS;
        }
        if (!isValidBlockInteraction(player, pos)) {
            notify(player, Component.translatable("message.totem.space_unit.too_far"));
            return InteractionResult.SUCCESS;
        }

        NexusSpaceUnitSavedData units = units(level.getServer());
        Optional<NexusSpaceUnitRecord> unit = units.getLodestone(level.dimension(), pos);
        if (unit.isEmpty()) {
            notify(player, Component.translatable("message.totem.space_unit.register_first"));
            return InteractionResult.SUCCESS;
        }

        NexusSpaceUnitRecord record = unit.get();
        if (!canView(player, record)) {
            notify(player, Component.translatable("message.totem.space_unit.no_permission"));
            return InteractionResult.SUCCESS;
        }

        boolean changed = discovery(level.getServer()).markDiscovered(player.getUUID(), record.id());
        if (heldMap && !changed) {
            openLodestoneMap(player, hand, record.id());
            return InteractionResult.SUCCESS;
        }
        notify(player, Component.translatable(changed
                ? "message.totem.space_unit.discovered"
                : "message.totem.space_unit.already_discovered",
                record.name()));
        return InteractionResult.SUCCESS;
    }

    private static void openBoundInterface(
            ServerPlayer player,
            InteractionHand hand,
            TeleportInterfaceItemResolver.ResolvedInterface resolved) {
        if (resolved.type().canSelectTeleportDestination()) {
            if (establishInterfaceContext(player, hand, SOURCE_TYPE_PLAYER, player.getUUID()).isPresent()) {
                sendSpaceUnitMap(player, SOURCE_TYPE_PLAYER, player.getUUID());
            } else {
                notify(player, Component.translatable("message.totem.space_unit.map_need_bound_interface"));
            }
            return;
        }
        UUID sourceUnitId = resolved.boundUnitId();
        if (resolved.type().hasMapVisualization()) {
            sourceUnitId = units(player.level().getServer()).activeLodestones().stream()
                    .filter(unit -> isNearSource(player, unit) && player.level().isLoaded(unit.pos()))
                    .filter(unit -> canView(player, unit))
                    .filter(unit -> FilledMapCoverage.isDrawn(MapItem.getSavedData(resolved.mapId(), player.level()), unit.dimension(), unit.pos()))
                    .filter(unit -> player.level().getBlockState(unit.pos()).is(Blocks.LODESTONE))
                    .min(java.util.Comparator.comparingDouble(unit -> player.position().distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(unit.pos()))))
                    .map(NexusSpaceUnitRecord::id).orElse(null);
        }
        if (sourceUnitId == null || !validateBoundInterfaceSource(player, sourceUnitId, true)) {
            notify(player, Component.translatable("message.totem.space_unit.map_need_bound_interface"));
            return;
        }

        openLodestoneMap(player, hand, sourceUnitId);
    }

    private static void openLodestoneMap(
            ServerPlayer player,
            InteractionHand hand,
            UUID sourceUnitId) {
        if (establishInterfaceContext(
                player,
                hand,
                SOURCE_TYPE_LODESTONE,
                sourceUnitId
        ).isEmpty()) {
            notify(player, Component.translatable("message.totem.space_unit.map_need_interface"));
            return;
        }
        sendSpaceUnitMap(player, sourceUnitId);
    }

    public static void sendSpaceUnitMap(ServerPlayer player, UUID sourceUnitId) {
        Optional<TeleportInterfaceContext> interfaceContext = requireInterfaceContext(
                player,
                SOURCE_TYPE_LODESTONE,
                sourceUnitId,
                true
        );
        if (interfaceContext.isEmpty()) {
            return;
        }

        MinecraftServer server = player.level().getServer();
        NexusSpaceUnitSavedData units = units(server);
        Optional<NexusSpaceUnitRecord> sourceUnit = units.get(sourceUnitId);
        if (sourceUnit.isEmpty() || sourceUnit.get().status() != SpaceUnitStatus.ACTIVE) {
            clearInterfaceContext(player.getUUID());
            notify(player, Component.translatable("message.totem.space_unit.map_source_missing"));
            return;
        }

        NexusSpaceUnitRecord source = sourceUnit.get();
        if (!source.isLodestoneAnchor()) {
            clearInterfaceContext(player.getUUID());
            notify(player, Component.translatable("message.totem.space_unit.map_need_lodestone_source"));
            return;
        }
        if (!canView(player, source)) {
            clearInterfaceContext(player.getUUID());
            notify(player, Component.translatable("message.totem.space_unit.no_permission"));
            return;
        }

        NexusSpaceDiscoverySavedData discovery = discovery(server);
        if (!NexusInterfaceAccess.allows(player, interfaceContext.orElseThrow(), source)) {
            clearInterfaceContext(player.getUUID());
            notify(player, Component.translatable("message.totem.space_unit.map_source_unexplored"));
            return;
        }
        if (!isNearSource(player, source) || !player.level().isLoaded(source.pos())) {
            clearInterfaceContext(player.getUUID());
            notify(player, Component.translatable("message.totem.space_unit.map_source_too_far"));
            return;
        }
        if (!player.level().getBlockState(source.pos()).is(Blocks.LODESTONE)) {
            disableMissingLodestone(server, source);
            clearInterfaceContext(player.getUUID());
            notify(player, Component.translatable("message.totem.space_unit.map_source_missing"));
            return;
        }

        synchronizeHeldVanillaMap(player, interfaceContext.orElseThrow());
        ServerPlayNetworking.send(player, buildMapPayload(player, mapSource(source), visibleDiscoveredUnits(player)));
    }

    /** Optional v1 endpoint; never opens or renews a held-interface session. */
    public static void sendDestinationPage(ServerPlayer player,
            dev.totem.nexus.network.RequestMapDestinationPagePayload request) {
        if (!ServerPlayNetworking.canSend(player, dev.totem.nexus.network.MapDestinationPagePayload.TYPE)) return;
        if (!acquireDestinationPageRequest(player)) return;
        destinationPage(player, request).ifPresent(page -> ServerPlayNetworking.send(player, page));
    }

    static boolean acquireDestinationPageRequest(ServerPlayer player) {
        if (currentInterfaceContext(player).isEmpty()) return false;
        long now = player.level().getServer().overworld().getGameTime();
        Long previous = mapPageRequestTicks.get(player.getUUID());
        if (previous != null && now - previous < 4) return false;
        mapPageRequestTicks.put(player.getUUID(), now);
        return true;
    }

    static Optional<dev.totem.nexus.network.MapDestinationPagePayload> destinationPage(ServerPlayer player,
            dev.totem.nexus.network.RequestMapDestinationPagePayload request) {
        var context = requireInterfaceContext(player, request.sourceType(), request.sourceId(), false);
        if (context.isEmpty() || context.get().interfaceType() != TeleportInterfaceType.FILLED_MAP
                || context.get().mapId().id() != request.mapId()) return Optional.empty();
        var source = resolveMapSource(player, request.sourceType(), request.sourceId(), false);
        if (source.isEmpty()) return Optional.empty();
        var registry = units(player.level().getServer());
        var ids = new java.util.TreeSet<UUID>();
        registry.forEachRecord(unit -> {
            if (NexusInterfaceAccess.allows(player, context.get(), unit))
                offerPageId(ids, unit.id(), request.after());
        });
        for (UUID friend : friends(player.level().getServer()).friendsOf(player.getUUID())) {
            var target = resolveTeleportTarget(player, friend, false);
            if (target.isPresent() && target.get().type() == SpaceUnitType.PLAYER)
                offerPageId(ids, friend, request.after());
        }
        boolean more = ids.size() > SpaceUnitMapPayload.MAX_ENTRIES;
        if (more) ids.pollLast();
        var map = buildMapPayload(player, source.get(), ids.stream().map(registry::get).flatMap(Optional::stream).toList(), ids);
        return Optional.of(new dev.totem.nexus.network.MapDestinationPagePayload(request.requestId(),
                request.after(), more ? ids.last() : null, map));
    }

    private static void offerPageId(java.util.NavigableSet<UUID> ids, UUID id, UUID after) {
        if (after != null && id.compareTo(after) <= 0) return;
        ids.add(id);
        if (ids.size() > SpaceUnitMapPayload.MAX_ENTRIES + 1) ids.pollLast();
    }

    /** The same authoritative projection used by the portable map sender. */
    static Optional<SpaceUnitMapPayload> currentMapPayload(ServerPlayer player) {
        return currentInterfaceContext(player).flatMap(context -> {
            if (context.interfaceType() == TeleportInterfaceType.FILLED_MAP) {
                return resolveMapSource(player, context.sourceType(), context.sourceId(), false)
                        .map(source -> buildMapPayload(player, source, currentMapIdUnits(player, context)));
            }
            return resolveMapSource(player, context.sourceType(), context.sourceId(), false)
                    .map(source -> buildMapPayload(player, source, visibleDiscoveredUnits(player)));
        });
    }

    private static List<NexusSpaceUnitRecord> currentMapIdUnits(
            ServerPlayer player,
            TeleportInterfaceContext context) {
        MapItemSavedData nativeData = MapItem.getSavedData(context.mapId(), player.level());
        if (nativeData == null) return List.of();
        var storage = player.level().getServer().overworld().getDataStorage();
        NexusMapRecordSavedData records = storage.get(NexusMapRecordSavedData.TYPE);
        NexusMapRecordSavedData.Entry record = records == null
                ? null : records.resolve(context.mapId(), nativeData).orElse(null);
        if (record == null) return List.of();
        NexusSpaceUnitSavedData units = NexusSpaceUnitSavedData.loadCanonical(storage);
        var candidates = new ArrayList<>(units.activeLodestones());
        candidates.addAll(units.deathNodes());
        NexusSpaceDiscoverySavedData discovery = NexusSpaceDiscoverySavedData.loadCanonical(storage);
        NexusFriendSavedData friends = storage.computeIfAbsent(NexusFriendSavedData.TYPE);
        return NexusMapNodeProjection.select(
                player.getUUID(), record, nativeData, candidates,
                (viewer, owner) -> friends.areFriends(viewer, owner),
                unitId -> discovery.hasDiscovered(player.getUUID(), unitId),
                unit -> NexusMapRecordedCoverage.covers(
                        player, context.mapId(), unit.dimension(), unit.pos()));
    }

    /** Sends the held Nexus map through Mojang's normal map-data packet before opening its Screen. */
    private static void synchronizeHeldVanillaMap(
            ServerPlayer player,
            TeleportInterfaceContext interfaceContext) {
        if (interfaceContext.interfaceType() != TeleportInterfaceType.FILLED_MAP
                || interfaceContext.mapId() == null) {
            return;
        }
        MapItemSavedData mapData = MapItem.getSavedData(interfaceContext.mapId(), player.level());
        if (mapData == null) {
            return;
        }
        var updatePacket = mapData.getUpdatePacket(interfaceContext.mapId(), player);
        if (updatePacket != null) {
            player.connection.send(updatePacket);
        }
    }

    private static void beginRoutedLandingSearch(
            ServerPlayer player,
            TeleportSession session) {
        NexusTeleportRouteFingerprint.Binding binding = session.acceptedRoute().binding();
        NexusTeleportRoute.Node expectedTarget = binding.route().nodes().getLast();
        Optional<TeleportTarget> target = resolveTeleportTarget(
                player, session.targetUnitId(), false, true);
        if (target.isEmpty()
                || target.get().type() != expectedTarget.type()
                || !target.get().dimension().equals(expectedTarget.dimension())
                || !target.get().pos().equals(expectedTarget.pos())) {
            releaseRoute(session.playerId());
            notify(player, Component.translatable(
                    "message.totem.space_unit.teleport_cancelled.interface_quote_changed"));
            return;
        }
        ServerLevel targetLevel = player.level().getServer().getLevel(target.get().dimension());
        if (targetLevel == null) {
            releaseRoute(session.playerId());
            notify(player, Component.translatable(
                    "message.totem.space_unit.teleport_cancelled.target"));
            return;
        }
        NexusSafeLanding.Search search = target.get().type() == SpaceUnitType.DEATH
                ? NexusSafeLanding.beginRecovery(targetLevel, target.get().pos())
                : NexusSafeLanding.begin(
                        targetLevel,
                        target.get().pos(),
                        target.get().lodestoneAnchor(),
                        binding.worstHorizontalDeviation(),
                        targetLevel.getRandom(),
                        target.get().type() == SpaceUnitType.PLAYER);
        LandingSearchSession previous = landingSearchSessions.put(
                player.getUUID(),
                new LandingSearchSession(
                        session,
                        search,
                        Math.min(
                                binding.expiresAtGameTime(),
                                player.level().getServer().overworld().getGameTime() + 200L)));
        if (previous != null) previous.search().close();
    }

    private static void completeTeleport(
            ServerPlayer player,
            MapSource source,
            TeleportTarget target,
            TeleportQuote quote,
            TeleportSession session) {
        Component interfaceCancelReason = teleportInterfaceCancelReason(player, session);
        if (interfaceCancelReason != null) {
            releaseRoute(session.playerId());
            notify(player, interfaceCancelReason);
            return;
        }
        Optional<MapSource> finalSource = resolveMapSource(player, source.type(), source.id(), false, true);
        if (finalSource.isEmpty()) {
            releaseRoute(session.playerId());
            notify(player, Component.translatable("message.totem.space_unit.teleport_cancelled.source"));
            return;
        }

        Optional<TeleportTarget> finalTarget = resolveTeleportTarget(player, target.id(), false, true);
        if (finalTarget.isEmpty()) {
            releaseRoute(session.playerId());
            notify(player, targetCancelReason(player, target.type(), target.id()));
            return;
        }

        TeleportQuote finalQuote = calculateTeleportQuote(
                player,
                finalSource.get(),
                finalTarget.get(),
                session.interfaceType(),
                session.mapId(),
                session.interfaceType() == TeleportInterfaceType.FILLED_MAP ? session.filledMapBonusActiveAtStart() : null
        );
        if (filledMapSessionQuoteInvalid(session, finalQuote)) {
            releaseRoute(session.playerId());
            notify(player, Component.translatable(
                    "message.totem.space_unit.teleport_cancelled.interface_quote_changed"));
            return;
        }
        if (!finalQuote.canTeleport()) {
            releaseRoute(session.playerId());
            notify(player, Component.translatable(finalQuote.blockedReason()));
            return;
        }
        if (!routeReservations.isStillValid(
                session.playerId(),
                routeReservationEndpoints(player, finalSource.get(), finalTarget.get()),
                player.level().getGameTime())) {
            releaseRoute(session.playerId());
            notify(player, Component.translatable("message.totem.space_unit.teleport_cancelled.route_busy"));
            return;
        }

        ServerLevel targetLevel = player.level().getServer().getLevel(finalTarget.get().dimension());
        if (targetLevel == null) {
            releaseRoute(session.playerId());
            notify(player, Component.translatable("message.totem.space_unit.teleport_cancelled.target"));
            return;
        }

        NexusSafeLanding.Search search = finalTarget.get().type() == SpaceUnitType.DEATH
                ? NexusSafeLanding.beginRecovery(targetLevel, finalTarget.get().pos()) : NexusSafeLanding.begin(
                targetLevel,
                finalTarget.get().pos(),
                finalTarget.get().lodestoneAnchor(),
                finalQuote.maxHorizontalDeviation(),
                targetLevel.getRandom(),
                finalTarget.get().type() == SpaceUnitType.PLAYER
        );
        LandingSearchSession previous = landingSearchSessions.put(
                player.getUUID(),
                new LandingSearchSession(session, search, landingDeadline(session.playerId(), player.level().getServer().overworld().getGameTime()))
        );
        if (previous != null) {
            previous.search().close();
        }
    }

    private static void tickLandingSearchSessions(MinecraftServer server) {
        Iterator<Map.Entry<UUID, LandingSearchSession>> iterator =
                landingSearchSessions.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, LandingSearchSession> entry = iterator.next();
            LandingSearchSession pending = entry.getValue();
            TeleportSession session = pending.teleport();
            ServerPlayer player = server.getPlayerList().getPlayer(session.playerId());
            if (player == null) {
                iterator.remove();
                pending.search().close();
                releaseRoute(session.playerId());
                continue;
            }

            Component cancelReason = teleportCancelReason(player, session);
            if (server.overworld().getGameTime() >= pending.deadline())
                cancelReason = Component.translatable("message.totem.space_unit.teleport_cancelled.no_landing");
            if (cancelReason != null) {
                iterator.remove();
                pending.search().close();
                releaseRoute(session.playerId());
                notify(player, cancelReason);
                continue;
            }

            if (session.acceptedRoute() != null) {
                tickRoutedLandingSearch(server, iterator, pending, player, session);
                continue;
            }

            Optional<MapSource> source =
                    resolveMapSource(player, session.sourceType(), session.sourceUnitId(), false);
            if (source.isEmpty()) {
                iterator.remove();
                pending.search().close();
                releaseRoute(session.playerId());
                notify(player, Component.translatable("message.totem.space_unit.teleport_cancelled.source"));
                continue;
            }

            Optional<TeleportTarget> target =
                    resolveTeleportTarget(player, session.targetUnitId(), false);
            if (target.isEmpty()) {
                iterator.remove();
                pending.search().close();
                releaseRoute(session.playerId());
                notify(player, targetCancelReason(player, session.targetType(), session.targetUnitId()));
                continue;
            }

            TeleportQuote quote = calculateTeleportQuote(
                    player,
                    source.get(),
                    target.get(),
                    session.interfaceType(),
                    session.mapId(),
                    session.interfaceType() == TeleportInterfaceType.FILLED_MAP ? session.filledMapBonusActiveAtStart() : null
            );
            if (filledMapSessionQuoteInvalid(session, quote)) {
                iterator.remove();
                pending.search().close();
                releaseRoute(session.playerId());
                notify(player, Component.translatable(
                        "message.totem.space_unit.teleport_cancelled.interface_quote_changed"));
                continue;
            }
            if (!quote.canTeleport()) {
                iterator.remove();
                pending.search().close();
                releaseRoute(session.playerId());
                notify(player, Component.translatable(quote.blockedReason()));
                continue;
            }

            ServerLevel targetLevel = server.getLevel(target.get().dimension());
            if (targetLevel == null) {
                iterator.remove();
                pending.search().close();
                releaseRoute(session.playerId());
                notify(player, Component.translatable("message.totem.space_unit.teleport_cancelled.target"));
                continue;
            }

            BlockPos currentAnchor = landingAnchor(target.get());
            int currentRadius = clamp(
                    quote.maxHorizontalDeviation(),
                    0,
                    NexusSafeLanding.MAX_HORIZONTAL_RADIUS
            );
            if (pending.search().level() != targetLevel
                    || !pending.search().anchor().equals(currentAnchor)
                    || pending.search().radius() != currentRadius) {
                pending.search().close();
                entry.setValue(new LandingSearchSession(
                        session,
                        target.get().type() == SpaceUnitType.DEATH
                                ? NexusSafeLanding.beginRecovery(targetLevel, target.get().pos()) : NexusSafeLanding.begin(
                                targetLevel,
                                target.get().pos(),
                                target.get().lodestoneAnchor(),
                                currentRadius,
                                targetLevel.getRandom(),
                                target.get().type() == SpaceUnitType.PLAYER
                        ), pending.deadline()
                ));
                continue;
            }

            if (target.get().type() == SpaceUnitType.DEATH
                    && NexusDeathTarget.live(server, units(server).get(target.get().id()).orElse(null)) == null) {
                // Full terrain can finish loading before persistent entities are integrated.
                // Retain the ticket and original bounded deadline until the exact backpack is available.
                continue;
            }
            NexusSafeLanding.Progress progress = pending.search().advance();
            if (progress.state() == NexusSafeLanding.State.SEARCHING) {
                continue;
            }

            iterator.remove();
            pending.search().close();
            if (progress.state() == NexusSafeLanding.State.EXHAUSTED) {
                releaseRoute(session.playerId());
                notify(player, Component.translatable(
                        "message.totem.space_unit.teleport_cancelled.no_landing"));
                continue;
            }
            finishTeleport(player, session, progress.landing().orElseThrow());
        }
    }

    private static void tickRoutedLandingSearch(
            MinecraftServer server,
            Iterator<Map.Entry<UUID, LandingSearchSession>> iterator,
            LandingSearchSession pending,
            ServerPlayer player,
            TeleportSession session) {
        NexusTeleportRouteSessionStore.AcceptedSession accepted = session.acceptedRoute();
        NexusTeleportRouteFingerprint.Binding binding = accepted.binding();
        long gameTime = server.overworld().getGameTime();
        Optional<List<TeleportRouteReservationStore.Endpoint>> endpoints =
                routedRouteReservationEndpoints(player, binding.route());
        if (endpoints.isEmpty()
                || !routeReservations.isStillValid(
                        session.playerId(), endpoints.orElse(List.of()), gameTime)
                || routeEndpointLoads.poll(session.playerId(), gameTime)
                        != NexusTeleportRouteEndpointLoadManager.PollStatus.READY) {
            iterator.remove();
            pending.search().close();
            releaseRoute(session.playerId());
            notify(player, Component.translatable(
                    "message.totem.space_unit.teleport_cancelled.interface_quote_changed"));
            return;
        }

        NexusTeleportRoute.Node expectedTarget = binding.route().nodes().getLast();
        Optional<TeleportTarget> target = resolveTeleportTarget(
                player, accepted.requestedTargetId(), false, true);
        if (target.isEmpty()
                || target.get().type() != expectedTarget.type()
                || !target.get().dimension().equals(expectedTarget.dimension())
                || !target.get().pos().equals(expectedTarget.pos())) {
            iterator.remove();
            pending.search().close();
            releaseRoute(session.playerId());
            notify(player, Component.translatable(
                    "message.totem.space_unit.teleport_cancelled.interface_quote_changed"));
            return;
        }
        ServerLevel targetLevel = server.getLevel(expectedTarget.dimension());
        if (targetLevel == null || pending.search().level() != targetLevel) {
            iterator.remove();
            pending.search().close();
            releaseRoute(session.playerId());
            notify(player, Component.translatable(
                    "message.totem.space_unit.teleport_cancelled.target"));
            return;
        }
        if (target.get().type() == SpaceUnitType.DEATH
                && NexusDeathTarget.live(server, units(server).get(target.get().id()).orElse(null)) == null) {
            return;
        }

        NexusSafeLanding.Progress progress = pending.search().advance();
        if (progress.state() == NexusSafeLanding.State.SEARCHING) return;
        iterator.remove();
        pending.search().close();
        if (progress.state() == NexusSafeLanding.State.EXHAUSTED) {
            releaseRoute(session.playerId());
            notify(player, Component.translatable(
                    "message.totem.space_unit.teleport_cancelled.no_landing"));
            return;
        }
        submitRoutedCommitRevalidation(
                player, session, progress.landing().orElseThrow());
    }

    private static void submitRoutedCommitRevalidation(
            ServerPlayer player,
            TeleportSession session,
            BlockPos landingPos) {
        Optional<TeleportInterfaceContext> context = requireInterfaceContext(
                player, session.sourceType(), session.sourceUnitId(), false);
        if (context.isEmpty()) {
            releaseRoute(session.playerId());
            return;
        }
        RoutedCommitPending pending = new RoutedCommitPending(session, landingPos);
        routedCommitPending.put(session.playerId(), pending);
        boolean queued = NexusTeleportRouteQuoteAuthority.submit(
                player,
                context.orElseThrow(),
                session.targetUnitId(),
                session.playerId(),
                result -> {
                    if (!routedCommitPending.remove(session.playerId(), pending)) return;
                    if (result.isEmpty()) {
                        releaseRoute(session.playerId());
                        notify(player, Component.translatable(
                                "message.totem.space_unit.teleport_cancelled.interface_quote_changed"));
                        return;
                    }
                    NexusTeleportRouteSessionStore.Status status = routeSessions.revalidate(
                            session.playerId(),
                            player.level().getGameTime(),
                            result.orElseThrow()::binding);
                    if (status != NexusTeleportRouteSessionStore.Status.VALID) {
                        releaseRoute(session.playerId());
                        notify(player, Component.translatable(
                                "message.totem.space_unit.teleport_cancelled.interface_quote_changed"));
                        return;
                    }
                    finishRoutedTeleport(player, session, landingPos);
                });
        if (!queued && routedCommitPending.remove(session.playerId(), pending)) {
            releaseRoute(session.playerId());
            notify(player, Component.translatable(
                    "message.totem.space_unit.teleport_cancelled.interface_quote_changed"));
        }
    }

    private static void finishRoutedTeleport(
            ServerPlayer player,
            TeleportSession session,
            BlockPos landingPos) {
        Component cancelReason = teleportCancelReason(player, session);
        if (cancelReason != null) {
            releaseRoute(session.playerId());
            notify(player, cancelReason);
            return;
        }
        NexusTeleportRouteSessionStore.AcceptedSession accepted =
                routeSessions.accepted(session.playerId()).orElse(null);
        if (accepted == null
                || !accepted.fingerprint().securelyEquals(
                        session.acceptedRoute().fingerprint())) {
            releaseRoute(session.playerId());
            return;
        }
        NexusTeleportRouteFingerprint.Binding binding = accepted.binding();
        if (routeEndpointLoads.poll(
                session.playerId(), player.level().getGameTime())
                != NexusTeleportRouteEndpointLoadManager.PollStatus.READY) {
            releaseRoute(session.playerId());
            notify(player, Component.translatable(
                    "message.totem.space_unit.teleport_cancelled.load_timeout"));
            return;
        }
        Optional<List<TeleportRouteReservationStore.Endpoint>> endpoints =
                routedRouteReservationEndpoints(player, binding.route());
        if (endpoints.isEmpty()
                || !routeReservations.isStillValid(
                        session.playerId(), endpoints.orElse(List.of()), player.level().getGameTime())) {
            releaseRoute(session.playerId());
            notify(player, Component.translatable(
                    "message.totem.space_unit.teleport_cancelled.route_busy"));
            return;
        }

        NexusTeleportRoute.Node expectedTarget = binding.route().nodes().getLast();
        Optional<TeleportTarget> target = resolveTeleportTarget(
                player, accepted.requestedTargetId(), false, true);
        ServerLevel targetLevel = player.level().getServer().getLevel(expectedTarget.dimension());
        if (target.isEmpty() || targetLevel == null
                || target.get().type() != expectedTarget.type()
                || !target.get().dimension().equals(expectedTarget.dimension())
                || !target.get().pos().equals(expectedTarget.pos())) {
            releaseRoute(session.playerId());
            notify(player, Component.translatable(
                    "message.totem.space_unit.teleport_cancelled.interface_quote_changed"));
            return;
        }
        BlockPos finalAnchor = landingAnchor(target.orElseThrow());
        if (Math.max(
                        Math.abs(landingPos.getX() - finalAnchor.getX()),
                        Math.abs(landingPos.getZ() - finalAnchor.getZ()))
                        > binding.worstHorizontalDeviation()
                || !NexusSafeLanding.isSafeLoaded(targetLevel, landingPos)) {
            releaseRoute(session.playerId());
            notify(player, Component.translatable(
                    "message.totem.space_unit.teleport_cancelled.no_landing"));
            return;
        }
        if (target.get().type() == SpaceUnitType.DEATH) {
            var node = units(player.level().getServer()).get(target.get().id()).orElse(null);
            var backpack = NexusDeathTarget.live(player.level().getServer(), node);
            if (backpack == null || backpack.level() != targetLevel
                    || !NexusRecoveryLanding.reachable(
                            targetLevel, landingPos, backpack.blockPosition())) {
                releaseRoute(session.playerId());
                notify(player, Component.translatable(
                        "message.totem.space_unit.teleport_cancelled.no_landing"));
                return;
            }
        }

        NexusTeleportPaymentSnapshot paymentSnapshot = new NexusTeleportPaymentSnapshot(player);
        NexusTeleportRouteCommitTransaction.Result result;
        try {
            result = NexusTeleportRouteCommitTransaction.commit(
                        accepted,
                        targetLevel.getGameTime(),
                        routeReservations,
                        routeEndpointLoads,
                        new NexusTeleportRouteCommitTransaction.Payment() {
                            @Override
                            public boolean deduct(NexusTeleportRouteCommitTransaction.Cost cost) {
                                if (cost.food() != binding.foodCost()
                                        || cost.amethystShards() != binding.amethystShards()) {
                                    return false;
                                }
                                return deductRoutedTeleportCost(player, binding);
                            }

                            @Override
                            public void rollback() {
                                paymentSnapshot.restore(player);
                            }
                        },
                        () -> player.teleportTo(
                                targetLevel,
                                landingPos.getX() + 0.5D,
                                landingPos.getY(),
                                landingPos.getZ() + 0.5D,
                                Relative.DELTA,
                                randomizedYaw(
                                        player,
                                        binding.weakestStability(),
                                        binding.worstHorizontalDeviation(),
                                        targetLevel.getRandom()),
                                player.getXRot(),
                                false),
                        usedArrays -> {
                            ItemStack completedInterface = player.getItemInHand(
                                    session.interactionHand());
                            if (NexusSoulboundTeleportItem.bindAfterSuccessfulTeleport(
                                    player, completedInterface)) {
                                notify(player, Component.translatable(
                                        "message.totem.space_unit.soulbound_updated",
                                        completedInterface.getHoverName()));
                            }
                            NexusRecoveryGrace.completed(
                                    player, session.interfaceType(), target.get().id());
                            targetLevel.playSound(
                                    null,
                                    landingPos,
                                    SoundEvents.ENDERMAN_TELEPORT,
                                    SoundSource.PLAYERS,
                                    0.85F,
                                    1.1F);
                            applyArrivalDamage(
                                    player,
                                    targetLevel,
                                    binding.damageChancePercent(),
                                    binding.weakestStability(),
                                    binding.worstHorizontalDeviation(),
                                    targetLevel.getRandom());
                            applyRoutedStructureWear(
                                    player,
                                    usedArrays,
                                    binding.structureWearChancePercent(),
                                    targetLevel.getRandom());
                        },
                        audit -> { });
        } finally {
            routeSessions.cancel(session.playerId());
        }
        if (result == NexusTeleportRouteCommitTransaction.Result.SUCCESS) {
            notify(player, Component.translatable(
                    "message.totem.space_unit.teleport_completed", target.get().name()));
        } else if (result == NexusTeleportRouteCommitTransaction.Result.PAYMENT_FAILED) {
            notify(player, Component.translatable(
                    "message.totem.space_unit.teleport_cancelled.cost"));
        } else {
            notify(player, Component.translatable(
                    "message.totem.space_unit.teleport_cancelled.generic"));
        }
    }

    private static void finishTeleport(
            ServerPlayer player,
            TeleportSession session,
            BlockPos landingPos) {
        Component interfaceCancelReason = teleportInterfaceCancelReason(player, session);
        if (interfaceCancelReason != null) {
            releaseRoute(session.playerId());
            notify(player, interfaceCancelReason);
            return;
        }

        Optional<MapSource> finalSource =
                resolveMapSource(player, session.sourceType(), session.sourceUnitId(), false, true);
        if (finalSource.isEmpty()) {
            releaseRoute(session.playerId());
            notify(player, Component.translatable("message.totem.space_unit.teleport_cancelled.source"));
            return;
        }
        Optional<TeleportTarget> finalTarget =
                resolveTeleportTarget(player, session.targetUnitId(), false, true);
        if (finalTarget.isEmpty()) {
            releaseRoute(session.playerId());
            notify(player, targetCancelReason(player, session.targetType(), session.targetUnitId()));
            return;
        }

        TeleportQuote finalQuote = calculateTeleportQuote(
                player,
                finalSource.get(),
                finalTarget.get(),
                session.interfaceType(),
                session.mapId(),
                session.interfaceType() == TeleportInterfaceType.FILLED_MAP ? session.filledMapBonusActiveAtStart() : null
        );
        if (filledMapSessionQuoteInvalid(session, finalQuote)) {
            releaseRoute(session.playerId());
            notify(player, Component.translatable(
                    "message.totem.space_unit.teleport_cancelled.interface_quote_changed"));
            return;
        }
        if (!finalQuote.canTeleport()) {
            releaseRoute(session.playerId());
            notify(player, Component.translatable(finalQuote.blockedReason()));
            return;
        }
        if (!routeReservations.isStillValid(
                session.playerId(),
                routeReservationEndpoints(player, finalSource.get(), finalTarget.get()),
                player.level().getGameTime())) {
            releaseRoute(session.playerId());
            notify(player, Component.translatable("message.totem.space_unit.teleport_cancelled.route_busy"));
            return;
        }

        ServerLevel targetLevel = player.level().getServer().getLevel(finalTarget.get().dimension());
        BlockPos finalAnchor = landingAnchor(finalTarget.get());
        int radius = clamp(
                finalQuote.maxHorizontalDeviation(),
                0,
                NexusSafeLanding.MAX_HORIZONTAL_RADIUS
        );
        if (targetLevel == null
                || Math.max(
                        Math.abs(landingPos.getX() - finalAnchor.getX()),
                        Math.abs(landingPos.getZ() - finalAnchor.getZ())
                ) > radius
                || !NexusSafeLanding.isSafeLoaded(targetLevel, landingPos)) {
            releaseRoute(session.playerId());
            notify(player, Component.translatable("message.totem.space_unit.teleport_cancelled.no_landing"));
            return;
        }

        if (finalTarget.get().type() == SpaceUnitType.DEATH) {
            var node = units(player.level().getServer()).get(finalTarget.get().id()).orElse(null);
            var backpack = NexusDeathTarget.live(player.level().getServer(), node);
            if (backpack == null || backpack.level() != targetLevel
                    || !NexusRecoveryLanding.reachable(targetLevel, landingPos, backpack.blockPosition())) {
                releaseRoute(session.playerId());
                notify(player, Component.translatable("message.totem.space_unit.teleport_cancelled.no_landing"));
                return;
            }
        }

        var payment = new NexusTeleportPaymentSnapshot(player);
        if (!deductTeleportCost(player, finalQuote)) {
            payment.restore(player);
            releaseRoute(session.playerId());
            notify(player, Component.translatable("message.totem.space_unit.teleport_cancelled.cost"));
            return;
        }

        boolean teleported = player.teleportTo(
                targetLevel,
                landingPos.getX() + 0.5D,
                landingPos.getY(),
                landingPos.getZ() + 0.5D,
                Relative.DELTA,
                randomizedYaw(player, finalQuote, targetLevel.getRandom()),
                player.getXRot(),
                false
        );
        if (!teleported) {
            payment.restore(player);
            releaseRoute(session.playerId());
            notify(player, Component.translatable(
                    "message.totem.space_unit.teleport_cancelled.generic"));
            return;
        }
        NexusEndpointLoad completedLoad = endpointLoads.remove(session.playerId());
        if (completedLoad != null) completedLoad.close();
        ItemStack completedInterface = player.getItemInHand(session.interactionHand());
        if (NexusSoulboundTeleportItem.bindAfterSuccessfulTeleport(player, completedInterface)) {
            notify(player, Component.translatable(
                    "message.totem.space_unit.soulbound_updated",
                    completedInterface.getHoverName()
            ));
        }
        NexusRecoveryGrace.completed(player, session.interfaceType(), finalTarget.get().id());
        targetLevel.playSound(null, landingPos, SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.85F, 1.1F);
        applyArrivalDamage(player, targetLevel, finalQuote, targetLevel.getRandom());
        applyStructureWear(player, finalSource.get(), finalTarget.get(), finalQuote, targetLevel.getRandom());
        routeReservations.scheduleRecovery(session.playerId(), targetLevel.getGameTime());
        notify(player, Component.translatable("message.totem.space_unit.teleport_completed", finalTarget.get().name()));
    }

    private static Optional<MapSource> resolveMapSource(ServerPlayer player, String sourceType, UUID sourceUnitId, boolean notifyFailure) {
        return resolveMapSource(player, sourceType, sourceUnitId, notifyFailure, false);
    }

    private static Optional<MapSource> resolveMapSource(
            ServerPlayer player,
            String sourceType,
            UUID sourceUnitId,
            boolean notifyFailure,
            boolean rescanStructure) {
        if (SOURCE_TYPE_PLAYER.equals(sourceType)) {
            if (!player.getUUID().equals(sourceUnitId)
                    || requireInterfaceContext(player, sourceType, sourceUnitId, notifyFailure).isEmpty()) return Optional.empty();
            var array = NexusPortableSource.array(player, currentInterfaceContext(player).orElseThrow(), rescanStructure);
            return Optional.of(new MapSource(player.getUUID(), SOURCE_TYPE_PLAYER,
                    player.getName().getString(),
                    player.level().dimension(), player.blockPosition().immutable(),
                    NexusPortableSource.stability(array), array.map(u -> u.structure().tier()).orElse(0),
                    SpaceUnitType.PLAYER, array.map(NexusSpaceUnitRecord::id).orElse(null)));
        }
        if (!SOURCE_TYPE_LODESTONE.equals(sourceType) || sourceUnitId == null) {
            notifyIfRequested(player, notifyFailure, Component.translatable("message.totem.space_unit.map_source_missing"));
            return Optional.empty();
        }

        MinecraftServer server = player.level().getServer();
        NexusSpaceUnitSavedData units = units(server);
        Optional<NexusSpaceUnitRecord> sourceUnit = units.get(sourceUnitId);
        if (sourceUnit.isEmpty() || sourceUnit.get().status() != SpaceUnitStatus.ACTIVE) {
            notifyIfRequested(player, notifyFailure, Component.translatable("message.totem.space_unit.map_source_missing"));
            return Optional.empty();
        }

        NexusSpaceUnitRecord source = sourceUnit.get();
        if (!source.isLodestoneAnchor()) {
            notifyIfRequested(player, notifyFailure, Component.translatable("message.totem.space_unit.map_need_lodestone_source"));
            return Optional.empty();
        }
        if (!canView(player, source)) {
            notifyIfRequested(player, notifyFailure, Component.translatable("message.totem.space_unit.no_permission"));
            return Optional.empty();
        }
        if (!NexusInterfaceAccess.allows(player, currentInterfaceContext(player).orElse(null), source)) {
            notifyIfRequested(player, notifyFailure, Component.translatable("message.totem.space_unit.map_source_unexplored"));
            return Optional.empty();
        }
        if (!isNearSource(player, source) || !player.level().isLoaded(source.pos())) {
            notifyIfRequested(player, notifyFailure, Component.translatable("message.totem.space_unit.map_source_too_far"));
            return Optional.empty();
        }
        if (!player.level().getBlockState(source.pos()).is(Blocks.LODESTONE)) {
            disableMissingLodestone(server, source);
            notifyIfRequested(player, notifyFailure, Component.translatable("message.totem.space_unit.map_source_missing"));
            return Optional.empty();
        }

        if (rescanStructure) {
            ServerLevel sourceLevel = server.getLevel(source.dimension());
            if (sourceLevel == null) {
                notifyIfRequested(player, notifyFailure, Component.translatable("message.totem.space_unit.map_source_missing"));
                return Optional.empty();
            }
            source = units.rescanLodestone(sourceLevel, source.id()).orElse(source);
        }

        return Optional.of(mapSource(source));
    }

    private static Optional<TeleportTarget> resolveTeleportTarget(ServerPlayer player, UUID targetUnitId, boolean notifyFailure) {
        return resolveTeleportTarget(player, targetUnitId, notifyFailure, false);
    }

    private static Optional<TeleportTarget> resolveTeleportTarget(
            ServerPlayer player,
            UUID targetUnitId,
            boolean notifyFailure,
            boolean rescanStructure) {
        if (targetUnitId == null) {
            notifyIfRequested(player, notifyFailure, Component.translatable("message.totem.space_unit.teleport_cancelled.target"));
            return Optional.empty();
        }

        MinecraftServer server = player.level().getServer();
        Optional<NexusSpaceUnitRecord> targetUnit = units(server).get(targetUnitId);
        if (targetUnit.isEmpty()) {
            if (!currentInterfaceContext(player).map(c -> c.interfaceType().canSelectTeleportDestination()).orElse(false)) return Optional.empty();
            ServerPlayer targetPlayer = server.getPlayerList().getPlayer(targetUnitId);
            if (targetPlayer == null) {
                notifyIfRequested(player, notifyFailure, Component.translatable(
                        PlayerTeleportTargetPolicy.cancellationMessageKey(PlayerTeleportTargetPolicy.State.OFFLINE)));
                return Optional.empty();
            }
            if (targetPlayer.getUUID().equals(player.getUUID())) {
                notifyIfRequested(player, notifyFailure, Component.translatable("message.totem.space_unit.teleport_cancelled.target"));
                return Optional.empty();
            }

            PlayerTeleportTargetPolicy.State targetState = PlayerTeleportTargetPolicy.classify(
                    true,
                    targetPlayer.isAlive(),
                    targetPlayer.isRemoved(),
                    friends(server).areFriends(player.getUUID(), targetPlayer.getUUID())
            );
            if (targetState != PlayerTeleportTargetPolicy.State.AVAILABLE) {
                notifyIfRequested(player, notifyFailure, Component.translatable(
                        PlayerTeleportTargetPolicy.cancellationMessageKey(targetState)));
                return Optional.empty();
            }
            return Optional.of(TeleportTarget.player(targetPlayer));
        }

        if (targetUnit.get().status() != SpaceUnitStatus.ACTIVE) {
            notifyIfRequested(player, notifyFailure, Component.translatable("message.totem.space_unit.teleport_cancelled.target"));
            return Optional.empty();
        }

        NexusSpaceUnitRecord target = targetUnit.get();
        if (!canView(player, target)) {
            notifyIfRequested(player, notifyFailure, Component.translatable("message.totem.space_unit.no_permission"));
            return Optional.empty();
        }
        if (!NexusInterfaceAccess.allows(player, currentInterfaceContext(player).orElse(null), target)) {
            notifyIfRequested(player, notifyFailure, Component.translatable("message.totem.space_unit.teleport_cancelled.target_unexplored"));
            return Optional.empty();
        }
        if (target.isLodestoneAnchor()) {
            ServerLevel targetLevel = server.getLevel(target.dimension());
            if (targetLevel == null) {
                notifyIfRequested(player, notifyFailure, Component.translatable("message.totem.space_unit.teleport_cancelled.target"));
                return Optional.empty();
            }
            if (!targetLevel.isLoaded(target.pos())) return Optional.of(TeleportTarget.unit(target));
            if (!targetLevel.getBlockState(target.pos()).is(Blocks.LODESTONE)) {
                units(server).disableLodestone(target.dimension(), target.pos(), targetLevel.getGameTime());
                notifyIfRequested(player, notifyFailure, Component.translatable("message.totem.space_unit.teleport_cancelled.target"));
                return Optional.empty();
            }
            if (rescanStructure && NexusEndpointLoad.structureLoaded(targetLevel, target.pos())) {
                target = units(server).rescanLodestone(targetLevel, target.id()).orElse(target);
            }
        }
        if (target.type() == SpaceUnitType.DEATH) {
            if (target.backpackId().isEmpty()) return Optional.empty();
            target = NexusDeathTarget.latest(server, target);
        }
        return Optional.of(TeleportTarget.unit(target));
    }

    private static Component targetCancelReason(
            ServerPlayer player,
            SpaceUnitType targetType,
            UUID targetId) {
        if (targetType != SpaceUnitType.PLAYER) {
            return Component.translatable("message.totem.space_unit.teleport_cancelled.target");
        }

        MinecraftServer server = player.level().getServer();
        ServerPlayer targetPlayer = server.getPlayerList().getPlayer(targetId);
        PlayerTeleportTargetPolicy.State targetState = PlayerTeleportTargetPolicy.classify(
                targetPlayer != null,
                targetPlayer != null && targetPlayer.isAlive(),
                targetPlayer != null && targetPlayer.isRemoved(),
                targetPlayer != null && friends(server).areFriends(player.getUUID(), targetId)
        );
        return Component.translatable(PlayerTeleportTargetPolicy.cancellationMessageKey(targetState));
    }

    private static Component teleportCancelReason(ServerPlayer player, TeleportSession session) {
        if (!player.isAlive() || player.isRemoved()) {
            return Component.translatable("message.totem.space_unit.teleport_cancelled.generic");
        }
        Component interfaceReason = teleportInterfaceCancelReason(player, session);
        if (interfaceReason != null) {
            return interfaceReason;
        }
        if (!player.level().dimension().equals(session.startDimension())) {
            return Component.translatable("message.totem.space_unit.teleport_cancelled.dimension");
        }
        if (distanceSquared(player.blockPosition(), session.startPos()) > SESSION_MOVE_CANCEL_DISTANCE * SESSION_MOVE_CANCEL_DISTANCE) {
            return Component.translatable("message.totem.space_unit.teleport_cancelled.moved");
        }
        return null;
    }

    private static Component teleportInterfaceCancelReason(
            ServerPlayer player,
            TeleportSession session) {
        Optional<TeleportInterfaceItemResolver.ResolvedInterface> resolved =
                TeleportInterfaceItemResolver.resolve(player, session.interactionHand());
        if (resolved.isEmpty()
                || resolved.get().type() != session.interfaceType()
                || !java.util.Objects.equals(resolved.get().mapId(), session.mapId())
                || !java.util.Objects.equals(resolved.get().boundUnitId(), session.boundUnitId())
                || (session.interfaceType() != TeleportInterfaceType.FILLED_MAP
                && (session.boundUnitId() == null
                || !validateBoundInterfaceSource(player, session.boundUnitId(), false)))) {
            return Component.translatable(
                    "message.totem.space_unit.teleport_cancelled.interface_item");
        }
        return null;
    }

    private static boolean filledMapSessionQuoteInvalid(
            TeleportSession session,
            TeleportQuote quote) {
        TeleportQuote accepted = session.acceptedQuote();
        if (accepted != null && (accepted.finalFoodCost() != quote.finalFoodCost()
                || accepted.amethystCost() != quote.amethystCost()
                || accepted.prepareTicks() != quote.prepareTicks()
                || accepted.maxHorizontalDeviation() != quote.maxHorizontalDeviation()
                || accepted.damageChancePercent() != quote.damageChancePercent()
                || accepted.structureWearChancePercent() != quote.structureWearChancePercent())) return true;
        return session.interfaceType() == TeleportInterfaceType.FILLED_MAP
                && session.filledMapDataValidAtStart() && !quote.filledMapDataValid();
    }

    private static boolean deductTeleportCost(ServerPlayer player, TeleportQuote quote) {
        if (player.getAbilities().instabuild) {
            return true;
        }

        if (quote.foodPointsNeeded() > safeFoodPointsAvailable(player) || quote.amethystCost() > countAmethyst(player)) {
            return false;
        }

        FoodData foodData = player.getFoodData();
        foodData.setSaturation(Math.max(0.0F, foodData.getSaturationLevel() - quote.saturationCost()));
        if (quote.hungerCost() > 0) {
            foodData.setFoodLevel(Math.max(MIN_REMAINING_FOOD_LEVEL, foodData.getFoodLevel() - quote.hungerCost()));
        }
        return consumeSafeFood(player, quote.foodPointsNeeded()) && consumeItems(player, Items.AMETHYST_SHARD, quote.amethystCost());
    }

    private static boolean deductRoutedTeleportCost(
            ServerPlayer player,
            NexusTeleportRouteFingerprint.Binding binding) {
        if (player.getAbilities().instabuild) return true;
        NexusTeleportQuoteCalculator.Resources resources = NexusTeleportCost.resources(player);
        if (binding.saturationCost() > resources.saturation()
                || binding.hungerCost() > Math.max(0, resources.foodLevel() - MIN_REMAINING_FOOD_LEVEL)
                || binding.foodPointsNeeded() > resources.safeFoodPoints()
                || binding.amethystShards() > resources.amethyst()) {
            return false;
        }
        FoodData foodData = player.getFoodData();
        foodData.setSaturation(Math.max(
                0.0F, foodData.getSaturationLevel() - binding.saturationCost()));
        if (binding.hungerCost() > 0) {
            foodData.setFoodLevel(Math.max(
                    MIN_REMAINING_FOOD_LEVEL,
                    foodData.getFoodLevel() - binding.hungerCost()));
        }
        return consumeSafeFood(player, binding.foodPointsNeeded())
                && consumeItems(player, Items.AMETHYST_SHARD, binding.amethystShards());
    }

    private static boolean consumeSafeFood(ServerPlayer player, int foodPointsNeeded) {
        int remaining = foodPointsNeeded;
        for (int slot = 0; slot < player.getInventory().getContainerSize() && remaining > 0; slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            FoodProperties food = safeFood(stack);
            if (food == null) {
                continue;
            }

            int consumeCount = Math.min(stack.getCount(), (remaining + food.nutrition() - 1) / food.nutrition());
            stack.shrink(consumeCount);
            remaining -= consumeCount * food.nutrition();
        }
        return remaining <= 0;
    }

    private static boolean consumeItems(ServerPlayer player, net.minecraft.world.item.Item item, int count) {
        int remaining = count;
        for (int slot = 0; slot < player.getInventory().getContainerSize() && remaining > 0; slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (!stack.is(item)) {
                continue;
            }

            int consumeCount = Math.min(stack.getCount(), remaining);
            stack.shrink(consumeCount);
            remaining -= consumeCount;
        }
        return remaining <= 0;
    }

    /**
     * Finds the nearest safe feet position around an explicit server-owned
     * anchor. Administrative tools use this rather than teleporting directly
     * into an unvalidated death-node block position.
     */
    public static Optional<BlockPos> findSafeLandingNear(ServerLevel level, BlockPos anchor, int maxHorizontalDeviation) {
        if (level == null || anchor == null) {
            return Optional.empty();
        }
        return NexusSafeLanding.findLoaded(level, anchor, false, maxHorizontalDeviation);
    }

    private static float randomizedYaw(ServerPlayer player, TeleportQuote quote, RandomSource random) {
        return randomizedYaw(
                player, quote.routeStability(), quote.maxHorizontalDeviation(), random);
    }

    private static float randomizedYaw(
            ServerPlayer player,
            double routeStability,
            int maxHorizontalDeviation,
            RandomSource random) {
        double spread = Math.min(90.0D,
                maxHorizontalDeviation * 3.0D + ((1.0D - routeStability) * 45.0D));
        return player.getYRot() + (float) ((random.nextDouble() * 2.0D - 1.0D) * spread);
    }

    private static void applyArrivalDamage(ServerPlayer player, ServerLevel level, TeleportQuote quote, RandomSource random) {
        applyArrivalDamage(
                player,
                level,
                quote.damageChancePercent(),
                quote.routeStability(),
                quote.maxHorizontalDeviation(),
                random);
    }

    private static void applyArrivalDamage(
            ServerPlayer player,
            ServerLevel level,
            int damageChancePercent,
            double routeStability,
            int maxHorizontalDeviation,
            RandomSource random) {
        if (player.getAbilities().instabuild || damageChancePercent <= 0) {
            return;
        }

        double chance = Math.min(0.45D, damageChancePercent / 150.0D);
        if (random.nextDouble() >= chance) {
            return;
        }

        float damage = (float) clamp(
                2.0D + ((1.0D - routeStability) * 6.0D) + (maxHorizontalDeviation / 24.0D),
                2.0D,
                8.0D
        );
        if (player.hurtServer(level, level.damageSources().magic(), damage)) {
            notify(player, Component.translatable("message.totem.space_unit.teleport_arrival_damage"));
        }
    }

    private static void applyStructureWear(
            ServerPlayer player,
            MapSource source,
            TeleportTarget target,
            TeleportQuote quote,
            RandomSource random) {
        if (quote.structureWearChancePercent() <= 0) {
            return;
        }

        double chance = quote.structureWearChancePercent() / 100.0D;
        MinecraftServer server = player.level().getServer();
        NexusSpaceUnitSavedData units = units(server);
        boolean worn = false;
        if (source.arrayId() != null) {
            ServerLevel sourceLevel = server.getLevel(source.dimension());
            if (sourceLevel != null) {
                worn = units.applyLodestoneWear(sourceLevel, source.arrayId(), chance, random);
            }
        }

        if (target.lodestoneAnchor()) {
            ServerLevel targetLevel = server.getLevel(target.dimension());
            if (targetLevel != null) {
                worn = units.applyLodestoneWear(targetLevel, target.id(), chance, random) || worn;
            }
        }

        if (worn) {
            notify(player, Component.translatable("message.totem.space_unit.teleport_structure_worn"));
        }
    }

    private static void applyRoutedStructureWear(
            ServerPlayer player,
            List<NexusTeleportRoute.Node> usedArrays,
            int wearChancePercent,
            RandomSource random) {
        if (wearChancePercent <= 0) return;
        double chance = wearChancePercent / 100.0D;
        MinecraftServer server = player.level().getServer();
        NexusSpaceUnitSavedData unitData = units(server);
        boolean worn = false;
        for (NexusTeleportRoute.Node node : usedArrays) {
            ServerLevel level = server.getLevel(node.dimension());
            if (level != null) {
                worn = unitData.applyLodestoneWear(
                        level, node.id(), chance, random) || worn;
            }
        }
        if (worn) {
            notify(player, Component.translatable(
                    "message.totem.space_unit.teleport_structure_worn"));
        }
    }

    private static BlockPos landingAnchor(TeleportTarget target) {
        return target.lodestoneAnchor() ? target.pos().above() : target.pos();
    }

    private static double distanceSquared(BlockPos first, BlockPos second) {
        long dx = (long) first.getX() - second.getX();
        long dy = (long) first.getY() - second.getY();
        long dz = (long) first.getZ() - second.getZ();
        return dx * dx + dy * dy + dz * dz;
    }

    private static int seconds(int ticks) {
        return Math.max(0, (int) Math.ceil(ticks / 20.0D));
    }

    private static void notifyIfRequested(ServerPlayer player, boolean requested, Component message) {
        if (requested) {
            notify(player, message);
        }
    }

    static boolean bindInterface(
            ServerPlayer player,
            InteractionHand hand,
            ItemStack stack,
            TeleportInterfaceItemResolver.RegistrationInput expectedInput,
            ServerLevel level,
            BlockPos pos,
            UUID unitId) {
        if (player == null || hand == null || stack == null || stack.isEmpty()
                || expectedInput == null || level == null || pos == null || unitId == null
                || !isExactBindingInput(player, hand, stack, expectedInput)) return false;

        if (expectedInput.type() == TeleportInterfaceItemResolver.RegistrationInputType.EMPTY_MAP) {
            if (!stack.is(Items.MAP)) return false;
            ItemStack nexusMap = NexusMapLifecycleAuthority.createExactCenteredMap(
                    level, pos, unitId, stack).orElse(null);
            if (nexusMap == null) return false;
            MapId createdMapId = nexusMap.get(DataComponents.MAP_ID);
            if (createdMapId == null) return false;
            MapItemSavedData createdMapData = MapItem.getSavedData(createdMapId, level);
            if (createdMapData == null) return false;

            if (!player.hasInfiniteMaterials()) {
                if (stack.getCount() == 1) player.setItemInHand(hand, nexusMap);
                else {
                    stack.shrink(1);
                    giveOrDrop(player, nexusMap);
                }
            } else giveOrDrop(player, nexusMap);
            return true;
        }

        if (unitId.equals(expectedInput.boundUnitId())) return true;

        if (player.hasInfiniteMaterials()) {
            ItemStack boundCopy = stack.copyWithCount(1);
            if (!NexusInterfaceBinding.write(boundCopy, level, pos, unitId)) return false;
            giveOrDrop(player, boundCopy);
            return true;
        }

        ItemStack targetStack = stack.getCount() > 1 ? stack.copyWithCount(1) : stack;
        if (!NexusInterfaceBinding.write(targetStack, level, pos, unitId)) return false;
        if (targetStack != stack) {
            stack.shrink(1);
            giveOrDrop(player, targetStack);
        }
        return true;
    }

    private static boolean isExactBindingInput(
            ServerPlayer player,
            InteractionHand hand,
            ItemStack stack,
            TeleportInterfaceItemResolver.RegistrationInput expectedInput) {
        if (player == null || hand == null || stack == null || expectedInput == null
                || player.getItemInHand(hand) != stack) return false;
        return TeleportInterfaceItemResolver.resolveRegistrationInput(player, hand)
                .filter(expectedInput::equals)
                .isPresent();
    }

    private static void giveOrDrop(ServerPlayer player, ItemStack stack) {
        if (!player.getInventory().add(stack)) player.drop(stack, false, Prediction.SERVER_ONLY);
    }

    private static SpaceUnitMapPayload buildMapPayload(ServerPlayer player, MapSource source, List<NexusSpaceUnitRecord> visibleUnits) {
        return buildMapPayload(player, source, visibleUnits, null);
    }

    private static SpaceUnitMapPayload buildMapPayload(ServerPlayer player, MapSource source,
            List<NexusSpaceUnitRecord> visibleUnits, java.util.Set<UUID> pageIds) {
        MinecraftServer server = player.level().getServer();
        UUID playerId = player.getUUID();
        TeleportInterfaceContext interfaceContext = currentInterfaceContext(player)
                .orElseThrow(() -> new IllegalStateException(
                        "Cannot build a teleport map payload without a valid interface context"));
        TeleportInterfaceType interfaceType = interfaceContext.interfaceType();
        MapId mapId = interfaceContext.mapId();
        MapItemSavedData mapData = interfaceType.hasMapVisualization() && mapId != null
                ? MapItem.getSavedData(mapId, player.level())
                : null;
        List<NexusSpaceUnitRecord> payloadUnits = NexusInterfacePayloadPolicy.selectWithMapAccess(
                interfaceType, source.id(), visibleUnits,
                unit -> NexusInterfaceAccess.allows(player, interfaceContext, unit)).stream()
                .sorted(java.util.Comparator.comparingInt((NexusSpaceUnitRecord unit) ->
                        unit.dimension().equals(source.dimension()) ? distanceBlocks(source.pos(), unit.pos()) : Integer.MAX_VALUE)
                        .thenComparing(unit -> unit.id().toString())).toList();
        List<SpaceUnitMapPayload.Entry> entries = new ArrayList<>(
                Math.min(payloadUnits.size(), SpaceUnitMapPayload.MAX_ENTRIES));
        NexusSpaceDiscoverySavedData discoveryData = discovery(server);
        NexusFriendSavedData friendData = friends(server);
        for (NexusSpaceUnitRecord unit : payloadUnits) {
            if (entries.size() >= SpaceUnitMapPayload.MAX_ENTRIES) {
                break;
            }
            TeleportTarget target = TeleportTarget.unit(unit);
            TeleportQuote quote = calculateTeleportQuote(player, source, target, interfaceType, mapId);
            boolean friendShared = !unit.owner().equals(playerId) && friendData.areFriends(playerId, unit.owner());
            entries.add(new SpaceUnitMapPayload.Entry(
                    target.id(),
                    target.type().id(),
                    target.name(),
                    unit.visibility().id(),
                    friendShared,
                    dimensionId(target),
                    target.pos().getX(),
                    target.pos().getY(),
                    target.pos().getZ(),
                    quote.routeStability(),
                    target.tier(),
                    quote.distanceBlocks(),
                    quote.baseFoodCost(),
                    quote.finalFoodCost(),
                    quote.saturationCost(),
                    quote.hungerCost(),
                    quote.foodPointsNeeded(),
                    quote.safeFoodPointsAvailable(),
                    quote.amethystCost(),
                    quote.amethystAvailable(),
                    quote.basePrepareTicks(),
                    quote.prepareTicks(),
                    quote.baseMaxHorizontalDeviation(),
                    quote.maxHorizontalDeviation(),
                    quote.damageChancePercent(),
                    quote.baseStructureWearChancePercent(),
                    quote.structureWearChancePercent(),
                    quote.interfaceBonusActive(),
                    quote.interfaceBonusMessageKey(),
                    discoveryData.isFavorite(playerId, unit.id()),
                    unit.canManage(playerId),
                    unit.owner().equals(playerId),
                    unit.administrators().size(),
                    unit.allowedPlayers().size(),
                    quote.canTeleport(),
                    quote.blockedReason()
            ).withMaterial(materialSummaryFor(player, unit.id())));
        }
        if (interfaceType.canSelectTeleportDestination()) {
            for (UUID friendId : (pageIds == null ? friendData.friendsOf(playerId) : pageIds).stream().sorted().toList()) {
                if (pageIds != null && !pageIds.contains(friendId)) continue;
                if (entries.size() >= SpaceUnitMapPayload.MAX_ENTRIES) break;
                TeleportTarget target = resolveTeleportTarget(player, friendId, false).orElse(null);
                if (target == null || target.type() != SpaceUnitType.PLAYER) continue;
                BlockPos displayPos = approximatePlayerDisplayPos(target.pos());
                TeleportQuote quote = calculateTeleportQuote(player, source, target, interfaceType, mapId);
                entries.add(new SpaceUnitMapPayload.Entry(
                        target.id(), target.type().id(), target.name(), "friends", true,
                        dimensionId(target), displayPos.getX(), displayPos.getY(), displayPos.getZ(),
                        quote.routeStability(), target.tier(), roundedPlayerDistance(quote.distanceBlocks()),
                        quote.baseFoodCost(), quote.finalFoodCost(), quote.saturationCost(), quote.hungerCost(),
                        quote.foodPointsNeeded(), quote.safeFoodPointsAvailable(), quote.amethystCost(),
                        quote.amethystAvailable(), quote.basePrepareTicks(), quote.prepareTicks(),
                        quote.baseMaxHorizontalDeviation(), quote.maxHorizontalDeviation(), quote.damageChancePercent(),
                        quote.baseStructureWearChancePercent(), quote.structureWearChancePercent(),
                        quote.interfaceBonusActive(), quote.interfaceBonusMessageKey(),
                        false, false, false, 0, 0, quote.canTeleport(), quote.blockedReason()));
            }
        }
        return new SpaceUnitMapPayload(
                source.id(),
                source.type(),
                source.name(),
                dimensionId(source),
                source.pos().getX(),
                source.pos().getY(),
                source.pos().getZ(),
                interfaceType,
                mapId == null ? SpaceUnitMapPayload.NO_MAP_ID : mapId.id(),
                entries,
                materialSummaryFor(player, source.arrayId())
        );
    }

    private static TeleportQuote calculateTeleportQuote(
            ServerPlayer player,
            MapSource source,
            TeleportTarget target,
            TeleportInterfaceType interfaceType,
            MapId mapId) {
        return calculateTeleportQuote(player, source, target, interfaceType, mapId, null);
    }

    private static TeleportQuote calculateTeleportQuote(
            ServerPlayer player, MapSource source, TeleportTarget target,
            TeleportInterfaceType interfaceType, MapId mapId, Boolean acceptedMapCoverage) {
        boolean sameDimension = source.dimension().equals(target.dimension());
        boolean sameUnit = SOURCE_TYPE_LODESTONE.equals(source.type()) && source.id().equals(target.id());
        SpaceStructureSnapshot sourceMaterial = materialStructure(player, source.arrayId());
        SpaceStructureSnapshot targetMaterial = materialStructure(player, target.id());
        int materialFoodEfficiency = sourceMaterial.foodEfficiency() + targetMaterial.foodEfficiency();
        int materialPhaseSpeed = sourceMaterial.phaseSpeed() + targetMaterial.phaseSpeed();
        int materialAccuracy = sourceMaterial.arrivalAccuracy() + targetMaterial.arrivalAccuracy();
        int materialTargetLock = sourceMaterial.targetLock() + targetMaterial.targetLock();
        int materialArrivalSafety = sourceMaterial.arrivalSafety() + targetMaterial.arrivalSafety();
        int materialWearResistance = sourceMaterial.wearResistance() + targetMaterial.wearResistance();
        int matchingAffinity = matchingAffinity(source, target, sourceMaterial, targetMaterial, sameDimension);
        int distanceBlocks = sameDimension ? distanceBlocks(source.pos(), target.pos()) : -1;
        double routeStability = sameUnit ? 1.0D : routeStability(source, target, sameDimension, distanceBlocks);
        routeStability = clamp(routeStability + (matchingAffinity / 100.0D), 0.0D, 1.0D);
        int baseFoodCost = sameUnit ? 0 : materialFoodCost(baseFoodCost(target, sameDimension, distanceBlocks), materialFoodEfficiency);
        int amethystAvailable = countAmethyst(player);
        int baseAmethystCost = sameUnit || sameDimension ? 0 : Math.max(MIN_CROSS_DIMENSION_AMETHYST_COST,
                MIN_CROSS_DIMENSION_AMETHYST_COST + (int) Math.ceil((1.0D - routeStability) * 4.0D));
        int sourceCatalystUnits = sourceMaterial.crossDimensionCatalystUnits();
        int targetCatalystUnits = targetMaterial.crossDimensionCatalystUnits();
        int catalystShardChange = AmethystCatalystDiscount.catalystChange(sourceCatalystUnits, targetCatalystUnits);
        int amethystCost = sameUnit || sameDimension ? 0 : materialCatalystCost(
                baseAmethystCost, sourceCatalystUnits, targetCatalystUnits);
        NexusTeleportDurationTerms duration = NexusTeleportDurationTerms.direct(
                sameUnit, target.type(), sameDimension, distanceBlocks, routeStability, materialPhaseSpeed);
        int basePrepareTicks = duration.totalTicks();
        int baseMaxHorizontalDeviation = sameUnit ? 0 : materialDeviation(
                maxHorizontalDeviation(routeStability), materialAccuracy, materialTargetLock, !sameDimension || distanceBlocks > 0);
        int damageChancePercent = sameUnit ? 0 : TeleportArrayMaterialAttributes.clamp(
                damageChancePercent(source, target, sameDimension, distanceBlocks, routeStability)
                        - materialArrivalSafety - matchingAffinity,
                0,
                60
        );
        FilledMapCoverageStatus mapCoverage = resolveFilledMapCoverage(player, interfaceType, mapId, target);
        // Keep the accepted map price during a session. Access is rechecked independently before
        // every countdown step and commit, so switching valid exploration proofs cannot raise cost.

        TeleportInterfaceQuotePolicy.Quote interfaceQuote = TeleportInterfaceQuotePolicy.specialize(
                interfaceType,
                target.type(),
                player.getUUID().equals(target.ownerId()),
                acceptedMapCoverage == null ? mapCoverage.targetCovered() : acceptedMapCoverage,
                baseFoodCost,
                basePrepareTicks,
                baseMaxHorizontalDeviation,
                damageChancePercent
        );
        CostBreakdown cost = calculateCostBreakdown(player, interfaceQuote.foodCost());
        int payableBaseFoodCost = player.getAbilities().instabuild ? 0 : baseFoodCost;
        int payableFinalFoodCost = player.getAbilities().instabuild ? 0 : interfaceQuote.foodCost();
        String blockedReason = blockedReason(source, target, routeStability, cost, amethystCost, amethystAvailable, sameDimension, sameUnit);
        return new TeleportQuote(
                routeStability,
                distanceBlocks,
                payableBaseFoodCost,
                payableFinalFoodCost,
                cost.saturationCost(),
                cost.hungerCost(),
                cost.foodPointsNeeded(),
                cost.safeFoodPointsAvailable(),
                amethystCost,
                amethystAvailable,
                baseAmethystCost,
                sourceCatalystUnits,
                targetCatalystUnits,
                catalystShardChange,
                basePrepareTicks,
                interfaceQuote.prepareTicks(),
                baseMaxHorizontalDeviation,
                interfaceQuote.maxHorizontalDeviation(),
                damageChancePercent,
                TeleportArrayMaterialAttributes.clamp(damageChancePercent - materialWearResistance, 0, 100),
                TeleportArrayMaterialAttributes.clamp(interfaceQuote.structureWearChancePercent() - materialWearResistance, 0, 100),
                interfaceQuote.bonusActive(),
                interfaceQuote.bonusMessageKey(),
                mapCoverage.dataValid(),
                blockedReason.isEmpty(),
                blockedReason
        );
    }

    private static FilledMapCoverageStatus resolveFilledMapCoverage(
            ServerPlayer player,
            TeleportInterfaceType interfaceType,
            MapId mapId,
            TeleportTarget target) {
        if (interfaceType != TeleportInterfaceType.FILLED_MAP || mapId == null) {
            return FilledMapCoverageStatus.NOT_APPLICABLE;
        }
        MapItemSavedData mapData = MapItem.getSavedData(mapId, player.level());
        if (mapData == null) {
            return FilledMapCoverageStatus.UNAVAILABLE;
        }
        boolean covered = NexusMapRecordedCoverage.covers(player, mapId, target.dimension(), target.pos());
        return new FilledMapCoverageStatus(true, covered);
    }

    private static CostBreakdown calculateCostBreakdown(ServerPlayer player, int baseFoodCost) {
        if (baseFoodCost <= 0 || player.getAbilities().instabuild) {
            return new CostBreakdown(0, 0, 0, safeFoodPointsAvailable(player));
        }

        FoodData foodData = player.getFoodData();
        int saturationCost = Math.min(baseFoodCost, Math.max(0, (int) Math.floor(foodData.getSaturationLevel())));
        int remaining = baseFoodCost - saturationCost;
        int hungerCost = Math.min(remaining, Math.max(0, foodData.getFoodLevel() - MIN_REMAINING_FOOD_LEVEL));
        int foodPointsNeeded = Math.max(0, remaining - hungerCost);
        return new CostBreakdown(saturationCost, hungerCost, foodPointsNeeded, safeFoodPointsAvailable(player));
    }

    private static String blockedReason(
            MapSource source,
            TeleportTarget target,
            double routeStability,
            CostBreakdown cost,
            int amethystCost,
            int amethystAvailable,
            boolean sameDimension,
            boolean sameUnit) {
        if (sameUnit) {
            return "message.totem.space_unit.teleport_blocked.same_source";
        }
        if (routeStability < 0.2D && !SOURCE_TYPE_PLAYER.equals(source.type())) {
            return "message.totem.space_unit.teleport_blocked.unstable";
        }
        if (!sameDimension && SOURCE_TYPE_LODESTONE.equals(source.type()) && source.tier() < 1) {
            return "message.totem.space_unit.teleport_blocked.source_tier";
        }
        if (!sameDimension && target.lodestoneAnchor() && target.tier() < 1) {
            return "message.totem.space_unit.teleport_blocked.target_tier";
        }
        if (cost.foodPointsNeeded() > cost.safeFoodPointsAvailable()) {
            return "message.totem.space_unit.teleport_blocked.food";
        }
        if (amethystCost > amethystAvailable) {
            return "message.totem.space_unit.teleport_blocked.amethyst";
        }
        return "";
    }

    private static double routeStability(MapSource source, TeleportTarget target, boolean sameDimension, int distanceBlocks) {
        double stability = SOURCE_TYPE_PLAYER.equals(source.type())
                ? unitStability(source) * unitStability(target)
                : Math.min(unitStability(source), unitStability(target));
        if (!sameDimension) {
            stability *= 0.65D;
        } else {
            stability *= Math.max(0.55D, 1.0D - (distanceBlocks / 12000.0D));
        }

        stability *= switch (target.type()) {
            case DEATH -> 0.72D;
            case PLAYER -> 0.65D;
            case TEMPORARY -> 0.85D;
            default -> 1.0D;
        };
        if (SOURCE_TYPE_PLAYER.equals(source.type())) {
            stability *= 0.85D;
        }
        return clamp(stability, 0.0D, 1.0D);
    }

    private static double unitStability(MapSource source) {
        return switch (source.unitType()) {
            case PLAYER -> clamp(source.stability(), 0.0D, 1.0D);
            case LODESTONE -> clamp(source.stability(), 0.0D, 1.0D);
            case DEATH -> 0.55D;
            case TEMPORARY -> 0.5D;
            case SYSTEM -> 0.8D;
        };
    }

    private static double unitStability(TeleportTarget target) {
        return switch (target.type()) {
            case LODESTONE -> clamp(target.stability(), 0.0D, 1.0D);
            case DEATH -> 0.55D;
            case PLAYER -> 0.6D;
            case TEMPORARY -> 0.5D;
            case SYSTEM -> 0.8D;
        };
    }

    private static int baseFoodCost(TeleportTarget target, boolean sameDimension, int distanceBlocks) {
        int cost = sameDimension
                ? Math.max(1, (distanceBlocks + SAME_DIMENSION_FOOD_BLOCKS_PER_POINT - 1) / SAME_DIMENSION_FOOD_BLOCKS_PER_POINT)
                : 6;
        cost += switch (target.type()) {
            case DEATH -> 4;
            case PLAYER -> 4;
            case TEMPORARY -> 2;
            default -> 0;
        };
        if (!sameDimension) {
            cost += 4;
        }
        return clamp(cost, 1, MAX_BASE_FOOD_COST);
    }

    private static int materialFoodCost(int baseCost, int foodEfficiency) {
        if (baseCost <= 0) {
            return 0;
        }
        int multiplier = TeleportArrayMaterialAttributes.clamp(100 - foodEfficiency, 50, 200);
        return Math.max(1, (int) Math.ceil(baseCost * multiplier / 100.0D));
    }

    private static int materialDeviation(int baseline, int accuracy, int targetLock, boolean lockApplies) {
        return TeleportArrayMaterialAttributes.clamp(baseline - accuracy - (lockApplies ? targetLock : 0), 1, 96);
    }

    private static int materialCatalystCost(int baseCost, int sourceUnits, int targetUnits) {
        return AmethystCatalystDiscount.finalCost(baseCost, sourceUnits, targetUnits);
    }

    private static Optional<RepairMaterial> findRepairMaterial(
            ServerPlayer player,
            String requiredFamily,
            int requiredCount) {
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (stack.getCount() < requiredCount || !(stack.getItem() instanceof BlockItem blockItem)) {
                continue;
            }
            BlockState state = blockItem.getBlock().defaultBlockState();
            TeleportArrayMaterialProfile profile = TeleportArrayMaterialProfiles.profileFor(state);
            if (profile.validStructureMaterial()
                    && !NexusSpaceUnitSavedData.isWornStructureBlock(state)
                    && profile.family().equals(requiredFamily)) {
                return Optional.of(new RepairMaterial(stack, blockItem.getBlock()));
            }
        }
        return Optional.empty();
    }

    private static SpaceStructureSnapshot materialStructure(ServerPlayer player, UUID unitId) {
        if (unitId == null) {
            return SpaceStructureSnapshot.EMPTY;
        }
        MinecraftServer server = player.level().getServer();
        NexusSpaceUnitSavedData data = units(server);
        Optional<NexusSpaceUnitRecord> unit = data.get(unitId);
        if (unit.isEmpty()) {
            return SpaceStructureSnapshot.EMPTY;
        }
        NexusSpaceUnitRecord record = unit.get();
        ServerLevel level = server.getLevel(record.dimension());
        if (record.isLodestoneAnchor()
                && (record.structure().materialSnapshotStale()
                || record.structure().materialProfileRevision() != TeleportArrayMaterialProfiles.revision()
                || !record.structure().teleportArrayExpansionModeKnown()
                || (level != null && record.structure().teleportArrayExpansionModeCode()
                != NexusTeleportArrayExpansionRules.mode(level).snapshotCode()))) {
            if (level == null || !level.isLoaded(record.pos())) {
                return SpaceStructureSnapshot.EMPTY;
            }
            return data.rescanLodestone(level, record.id())
                    .map(NexusSpaceUnitRecord::structure)
                    .orElse(SpaceStructureSnapshot.EMPTY);
        }
        return record.structure();
    }

    private static SpaceUnitMapPayload.MaterialSummary materialSummaryFor(ServerPlayer player, UUID unitId) {
        SpaceStructureSnapshot structure = materialStructure(player, unitId);
        SpaceUnitMapPayload.MaterialSummary summary = SpaceUnitMapPayload.MaterialSummary.from(structure);
        if (unitId == null) {
            return summary;
        }
        MinecraftServer server = player.level().getServer();
        Optional<NexusSpaceUnitRecord> unit = units(server).get(unitId);
        if (unit.isEmpty() || !unit.get().isLodestoneAnchor() || !unit.get().canManage(player.getUUID())) {
            return summary;
        }
        ServerLevel level = server.getLevel(unit.get().dimension());
        if (level == null) {
            return summary;
        }
        List<SpaceUnitMapPayload.MaintenanceTarget> targets = new ArrayList<>();
        for (BlockPos position : units(server).wornLodestoneStructureBlocks(level, unitId)) {
            String family = TeleportArrayMaterialProfiles.profileFor(level.getBlockState(position)).family();
            targets.add(new SpaceUnitMapPayload.MaintenanceTarget(
                    position.getX(), position.getY(), position.getZ(), family));
        }
        return summary.withMaintenance(
                TeleportRouteLoadPolicy.maintenanceItemCost(structure.maintenanceEfficiency()),
                targets
        );
    }

    private static List<TeleportRouteReservationStore.Endpoint> routeReservationEndpoints(
            ServerPlayer player,
            MapSource source,
            TeleportTarget target) {
        List<TeleportRouteReservationStore.Endpoint> endpoints = new ArrayList<>(2);
        if (source.arrayId() != null) {
            endpoints.add(routeReservationEndpoint(player, source.arrayId()));
        }
        if (target.lodestoneAnchor()
                && endpoints.stream().noneMatch(endpoint -> endpoint.unitId().equals(target.id()))) {
            endpoints.add(routeReservationEndpoint(player, target.id()));
        }
        return endpoints;
    }

    private static TeleportRouteReservationStore.Endpoint routeReservationEndpoint(
            ServerPlayer player,
            UUID unitId) {
        SpaceStructureSnapshot material = materialStructure(player, unitId);
        return new TeleportRouteReservationStore.Endpoint(
                unitId,
                TeleportRouteLoadPolicy.slotCapacity(material.routeLoadCapacity()),
                TeleportRouteLoadPolicy.recoveryTicks(material.cooldownRecovery())
        );
    }

    private static Optional<TeleportRouteReservationStore.Endpoint> routeReservationEndpoint(
            ServerPlayer player,
            NexusTeleportRoute.Node node) {
        if (node.type() != SpaceUnitType.LODESTONE) return Optional.empty();
        return units(player.level().getServer()).get(node.id())
                .filter(unit -> unit.status() == SpaceUnitStatus.ACTIVE
                        && unit.isLodestoneAnchor()
                        && unit.dimension().equals(node.dimension())
                        && unit.pos().equals(node.pos()))
                .map(unit -> new TeleportRouteReservationStore.Endpoint(
                        unit.id(),
                        TeleportRouteLoadPolicy.slotCapacity(
                                unit.structure().routeLoadCapacity()),
                        TeleportRouteLoadPolicy.recoveryTicks(
                                unit.structure().cooldownRecovery())));
    }

    private static Optional<List<TeleportRouteReservationStore.Endpoint>>
            routedRouteReservationEndpoints(ServerPlayer player, NexusTeleportRoute route) {
        List<TeleportRouteReservationStore.Endpoint> endpoints = new ArrayList<>();
        for (NexusTeleportRoute.Node node : route.nodes()) {
            if (node.type() != SpaceUnitType.LODESTONE) continue;
            Optional<TeleportRouteReservationStore.Endpoint> endpoint =
                    routeReservationEndpoint(player, node);
            if (endpoint.isEmpty()) return Optional.empty();
            endpoints.add(endpoint.orElseThrow());
        }
        return Optional.of(List.copyOf(endpoints));
    }

    private static int matchingAffinity(
            MapSource source,
            TeleportTarget target,
            SpaceStructureSnapshot sourceMaterial,
            SpaceStructureSnapshot targetMaterial,
            boolean sameDimension) {
        if (sameDimension) {
            return 0;
        }
        return sourceMaterial.dimensionAffinity().getOrDefault(target.dimension().identifier().toString(), 0)
                + targetMaterial.dimensionAffinity().getOrDefault(source.dimension().identifier().toString(), 0);
    }

    private static int maxHorizontalDeviation(double routeStability) {
        if (routeStability >= 0.95D) {
            return 1;
        }
        if (routeStability >= 0.8D) {
            return 3;
        }
        if (routeStability >= 0.6D) {
            return 8;
        }
        if (routeStability >= 0.4D) {
            return 20;
        }
        if (routeStability >= 0.2D) {
            return 48;
        }
        return 96;
    }

    private static int damageChancePercent(
            MapSource source,
            TeleportTarget target,
            boolean sameDimension,
            int distanceBlocks,
            double routeStability) {
        double chance = (1.0D - routeStability) * 20.0D;
        chance += sameDimension ? Math.min(8.0D, distanceBlocks / 1500.0D) : 10.0D;
        chance += Math.max(0.0D, 1.0D - source.stability()) * 6.0D;
        chance += target.wear() * 18.0D;
        chance += switch (target.type()) {
            case DEATH -> 8.0D;
            case PLAYER -> 10.0D;
            case TEMPORARY -> 4.0D;
            default -> 0.0D;
        };
        if (SOURCE_TYPE_LODESTONE.equals(source.type()) && source.tier() >= 2) {
            chance -= 3.0D;
        }
        if (target.lodestoneAnchor() && target.tier() >= 2) {
            chance -= 3.0D;
        }
        return clamp((int) Math.round(chance), 0, 60);
    }

    private static int safeFoodPointsAvailable(ServerPlayer player) {
        int points = 0;
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            FoodProperties food = safeFood(stack);
            if (food != null) {
                points += food.nutrition() * stack.getCount();
            }
        }
        return points;
    }

    private static FoodProperties safeFood(ItemStack stack) {
        if (stack.isEmpty() || stack.has(DataComponents.CUSTOM_DATA)) {
            return null;
        }

        FoodProperties food = stack.get(DataComponents.FOOD);
        if (food == null || food.nutrition() <= 0) {
            return null;
        }

        Consumable consumable = stack.get(DataComponents.CONSUMABLE);
        if (consumable != null && !consumable.onConsumeEffects().isEmpty()) {
            return null;
        }
        return food;
    }

    private static int countAmethyst(ServerPlayer player) {
        int count = 0;
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (stack.is(Items.AMETHYST_SHARD)) {
                count += stack.getCount();
            }
        }
        return count;
    }

    private static int distanceBlocks(BlockPos from, BlockPos to) {
        long dx = (long) from.getX() - to.getX();
        long dy = (long) from.getY() - to.getY();
        long dz = (long) from.getZ() - to.getZ();
        return (int) Math.round(Math.sqrt(dx * dx + dy * dy + dz * dz));
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    static Optional<TeleportInterfaceContext> establishInterfaceContext(
            ServerPlayer player,
            InteractionHand hand,
            String sourceType,
            UUID sourceId) {
        Optional<TeleportInterfaceItemResolver.ResolvedInterface> resolved =
                TeleportInterfaceItemResolver.resolve(player, hand);
        if (resolved.isEmpty() || sourceId == null) {
            return Optional.empty();
        }
        if (resolved.get().type() == TeleportInterfaceType.FILLED_MAP) {
            NexusHeldMapResolver.ResolvedMap heldMap = NexusHeldMapResolver.resolve(player, hand).orElse(null);
            if (heldMap == null || !heldMap.mapId().equals(resolved.get().mapId())) return Optional.empty();
            var storage = player.level().getServer().overworld().getDataStorage();
            NexusMapRecordSavedData.BootstrapResult bootstrap;
            try {
                bootstrap = storage.computeIfAbsent(NexusMapRecordSavedData.TYPE)
                        .bootstrap(heldMap.mapId(), heldMap.nativeData());
            } catch (RuntimeException exception) {
                return Optional.empty();
            }
            if (bootstrap.result() == NexusMapRecordSavedData.RegisterResult.CONFLICT) return Optional.empty();
        }
        boolean portable = SOURCE_TYPE_PLAYER.equals(sourceType)
                && player.getUUID().equals(sourceId) && resolved.get().type().canSelectTeleportDestination();
        if (portable) {
            if (resolved.get().type() != TeleportInterfaceType.FILLED_MAP
                    && !validateBoundInterfaceSource(player, resolved.get().boundUnitId(), false)) return Optional.empty();
        } else if (!SOURCE_TYPE_LODESTONE.equals(sourceType)
                || (!resolved.get().type().hasMapVisualization() && !sourceId.equals(resolved.get().boundUnitId()))
                || !validateBoundInterfaceSource(player, sourceId, false)) return Optional.empty();

        long gameTime = player.level().getServer().overworld().getGameTime();
        TeleportInterfaceContext context = new TeleportInterfaceContext(
                player.getUUID(),
                resolved.get().type(),
                sourceType,
                sourceId,
                hand,
                resolved.get().mapId(),
                resolved.get().boundUnitId(),
                gameTime,
                gameTime + TELEPORT_INTERFACE_CONTEXT_TICKS
        );
        if (!portable && context.interfaceType().hasMapVisualization()) {
            NexusSpaceUnitRecord source = units(player.level().getServer()).get(sourceId).orElse(null);
            if (!NexusInterfaceAccess.allows(player, context, source) || !isNearSource(player, source)
                    || !player.level().isLoaded(source.pos())
                    || !player.level().getBlockState(source.pos()).is(Blocks.LODESTONE)) return Optional.empty();
        }
        teleportInterfaceContexts.put(player.getUUID(), context);
        return Optional.of(context);
    }

    static Optional<TeleportInterfaceContext> currentInterfaceContext(ServerPlayer player) {
        TeleportInterfaceContext context = teleportInterfaceContexts.get(player.getUUID());
        if (context == null) {
            return Optional.empty();
        }
        return requireInterfaceContext(
                player,
                context.sourceType(),
                context.sourceId(),
                false
        );
    }

    static long routeReservationRevision() {
        return routeReservations.revision();
    }

    static boolean isRouteEndpointBusy(UUID unitId) {
        return isRouteEndpointBusy(unitId, null);
    }

    static boolean isRouteEndpointBusy(UUID unitId, UUID permittedReservationId) {
        return unitId != null
                && routeReservations.reservedSlotCountExcluding(unitId, permittedReservationId) > 0;
    }

    static void clearInterfaceContext(UUID playerId) {
        teleportInterfaceContexts.remove(playerId);
        mapPageRequestTicks.remove(playerId);
        if (routeSessions.accepted(playerId).isPresent()
                || routedCommitPending.containsKey(playerId)) {
            teleportSessions.remove(playerId);
            closeLandingSearch(playerId);
            releaseRoute(playerId);
        } else {
            routeSessions.cancel(playerId);
        }
    }

    private static Optional<TeleportInterfaceContext> requireInterfaceContext(
            ServerPlayer player,
            String sourceType,
            UUID sourceId,
            boolean notifyFailure) {
        TeleportInterfaceContext context = teleportInterfaceContexts.get(player.getUUID());
        long gameTime = player.level().getServer().overworld().getGameTime();
        if (context == null
                || !context.matchesSource(sourceType, sourceId)
                || context.isExpired(gameTime)
                || !context.isStillHeldBy(player)
                || (SOURCE_TYPE_PLAYER.equals(context.sourceType())
                && (!player.getUUID().equals(context.sourceId()) || !context.interfaceType().canSelectTeleportDestination()
                || (context.interfaceType() != TeleportInterfaceType.FILLED_MAP
                && !validateBoundInterfaceSource(player, context.boundUnitId(), false))))
                || (SOURCE_TYPE_LODESTONE.equals(context.sourceType())
                && !validateBoundInterfaceSource(player, context.sourceId(), false))) {
            teleportInterfaceContexts.remove(player.getUUID());
            notifyIfRequested(player, notifyFailure, Component.translatable(
                    "message.totem.space_unit.interface.context_invalid"));
            return Optional.empty();
        }
        return Optional.of(context);
    }

    static boolean requireManagementCapability(
            ServerPlayer player,
            String sourceType,
            UUID sourceId) {
        Optional<TeleportInterfaceContext> context =
                requireInterfaceContext(player, sourceType, sourceId, true);
        if (context.isEmpty()) {
            return false;
        }
        if (!context.get().interfaceType().canManage()) {
            notify(player, Component.translatable(
                    "message.totem.space_unit.interface.management_unavailable"));
            return false;
        }
        UUID boundUnitId = context.get().boundUnitId();
        if (context.get().interfaceType() == TeleportInterfaceType.FILLED_MAP) return true;
        boolean canManage = boundUnitId != null && units(player.level().getServer()).get(boundUnitId)
                .filter(unit -> unit.isLodestoneAnchor() && unit.status() == SpaceUnitStatus.ACTIVE)
                .filter(unit -> unit.canManage(player.getUUID()))
                .isPresent();
        if (!canManage) {
            notify(player, Component.translatable("message.totem.space_unit.no_permission"));
        }
        return canManage;
    }

    static boolean requireManagementCapability(ServerPlayer player) {
        Optional<TeleportInterfaceContext> context = currentInterfaceContext(player);
        if (context.isEmpty()) {
            notify(player, Component.translatable(
                    "message.totem.space_unit.interface.context_invalid"));
            return false;
        }
        if (!context.get().interfaceType().canManageFriends()) {
            notify(player, Component.translatable(
                    "message.totem.space_unit.interface.management_unavailable"));
            return false;
        }
        return context.get().interfaceType() == TeleportInterfaceType.FILLED_MAP
                || validateBoundInterfaceSource(player, context.get().boundUnitId(), true);
    }

    private static Optional<InteractionHand> findBoundInterfaceHand(ServerPlayer player) {
        if (TeleportInterfaceItemResolver.resolve(player, InteractionHand.MAIN_HAND)
                .filter(resolved -> resolved.type() == TeleportInterfaceType.FILLED_MAP
                        || resolved.boundUnitId() != null).isPresent()) {
            return Optional.of(InteractionHand.MAIN_HAND);
        }
        if (TeleportInterfaceItemResolver.resolve(player, InteractionHand.OFF_HAND)
                .filter(resolved -> resolved.type() == TeleportInterfaceType.FILLED_MAP
                        || resolved.boundUnitId() != null).isPresent()) {
            return Optional.of(InteractionHand.OFF_HAND);
        }
        return Optional.empty();
    }

    private static UUID readDeathNodeId(ItemStack stack) {
        CompoundTag tag = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        UUID unitId = tag.read(TAG_DEATH_NODE_ID, UUIDUtil.CODEC).orElse(null);
        if (unitId == null) {
            unitId = tag.read(LEGACY_TAG_DEATH_NODE_ID, UUIDUtil.CODEC).orElse(null);
        }
        if (unitId != null && tag.contains(LEGACY_TAG_DEATH_NODE_ID)) {
            tag.store(TAG_DEATH_NODE_ID, UUIDUtil.CODEC, unitId);
            tag.remove(LEGACY_TAG_DEATH_NODE_ID);
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        }
        return unitId;
    }

    private static boolean isNearSource(ServerPlayer player, NexusSpaceUnitRecord source) {
        if (!player.level().dimension().equals(source.dimension())) {
            return false;
        }

        BlockPos sourcePos = source.pos();
        double dx = player.getX() - (sourcePos.getX() + 0.5D);
        double dy = player.getY() - (sourcePos.getY() + 0.5D);
        double dz = player.getZ() - (sourcePos.getZ() + 0.5D);
        return dx * dx + dy * dy + dz * dz <= SOURCE_OPEN_RADIUS * SOURCE_OPEN_RADIUS;
    }

    private static String dimensionId(NexusSpaceUnitRecord unit) {
        return unit.dimension().identifier().toString();
    }

    private static String dimensionId(MapSource source) {
        return source.dimension().identifier().toString();
    }

    private static String dimensionId(TeleportTarget target) {
        return target.dimension().identifier().toString();
    }

    private static BlockPos approximatePlayerDisplayPos(BlockPos pos) {
        return new BlockPos(
                approximateCoordinate(pos.getX(), 64),
                approximateCoordinate(pos.getY(), 16),
                approximateCoordinate(pos.getZ(), 64)
        );
    }

    private static int approximateCoordinate(int value, int grid) {
        return Math.floorDiv(value, grid) * grid + grid / 2;
    }

    private static int roundedPlayerDistance(int distanceBlocks) {
        if (distanceBlocks < 0) {
            return distanceBlocks;
        }
        return Math.max(64, Math.round(distanceBlocks / 64.0F) * 64);
    }

    private static MapSource mapSource(NexusSpaceUnitRecord source) {
        return new MapSource(
                source.id(),
                SOURCE_TYPE_LODESTONE,
                source.name(),
                source.dimension(),
                source.pos(),
                source.structure().resonance(),
                source.structure().tier(),
                source.type()
        );
    }

    private static boolean isValidBlockInteraction(Player player, BlockPos pos) {
        return player.isWithinBlockInteractionRange(pos, 0.0D);
    }

    private static NexusSpaceUnitSavedData units(MinecraftServer server) {
        return NexusSpaceUnitSavedData.loadCanonical(server.overworld().getDataStorage());
    }

    private static NexusSpaceDiscoverySavedData discovery(MinecraftServer server) {
        return NexusSpaceDiscoverySavedData.loadCanonical(server.overworld().getDataStorage());
    }

    private static NexusFriendSavedData friends(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(NexusFriendSavedData.TYPE);
    }

    private static NexusMapBindingSavedData mapBindings(MinecraftServer server) {
        return NexusMapBindingSavedData.loadCanonical(server.overworld().getDataStorage());
    }

    static boolean validateBoundInterfaceSource(
            ServerPlayer player,
            UUID sourceUnitId,
            boolean notifyFailure) {
        if (player == null || sourceUnitId == null) return false;
        Optional<NexusSpaceUnitRecord> source = units(player.level().getServer()).get(sourceUnitId);
        boolean valid = source.filter(unit -> unit.isLodestoneAnchor()
                && unit.status() == SpaceUnitStatus.ACTIVE
                && canView(player, unit)).isPresent();
        if (!valid && notifyFailure) {
            notify(player, Component.translatable("message.totem.space_unit.no_permission"));
        }
        return valid;
    }

    private static void notify(Player player, Component message) {
        player.sendSystemMessage(message);
    }

    private record TeleportQuote(
            double routeStability,
            int distanceBlocks,
            int baseFoodCost,
            int finalFoodCost,
            int saturationCost,
            int hungerCost,
            int foodPointsNeeded,
            int safeFoodPointsAvailable,
            int amethystCost,
            int amethystAvailable,
            int baseAmethystCost,
            int sourceCatalystUnits,
            int targetCatalystUnits,
            int catalystShardChange,
            int basePrepareTicks,
            int prepareTicks,
            int baseMaxHorizontalDeviation,
            int maxHorizontalDeviation,
            int damageChancePercent,
            int baseStructureWearChancePercent,
            int structureWearChancePercent,
            boolean interfaceBonusActive,
            String interfaceBonusMessageKey,
            boolean filledMapDataValid,
            boolean canTeleport,
            String blockedReason) {
    }

    private record CostBreakdown(
            int saturationCost,
            int hungerCost,
            int foodPointsNeeded,
            int safeFoodPointsAvailable) {
    }

    private record RepairMaterial(ItemStack stack, net.minecraft.world.level.block.Block block) {
    }

    private record FilledMapCoverageStatus(boolean dataValid, boolean targetCovered) {
        private static final FilledMapCoverageStatus NOT_APPLICABLE =
                new FilledMapCoverageStatus(false, false);
        private static final FilledMapCoverageStatus UNAVAILABLE =
                new FilledMapCoverageStatus(false, false);
    }

    private record MapSource(
            UUID id,
            String type,
            String name,
            net.minecraft.resources.ResourceKey<Level> dimension,
            BlockPos pos,
            double stability,
            int tier,
            SpaceUnitType unitType,
            UUID arrayId) {
        private MapSource(UUID id, String type, String name, net.minecraft.resources.ResourceKey<Level> dimension,
                          BlockPos pos, double stability, int tier, SpaceUnitType unitType) {
            this(id, type, name, dimension, pos, stability, tier, unitType,
                    SOURCE_TYPE_LODESTONE.equals(type) ? id : null);
        }
    }

    private record TeleportTarget(
            UUID id,
            SpaceUnitType type,
            String name,
            net.minecraft.resources.ResourceKey<Level> dimension,
            BlockPos pos,
            double stability,
            int tier,
            double wear,
            boolean lodestoneAnchor,
            UUID ownerId) {

        private static TeleportTarget unit(NexusSpaceUnitRecord unit) {
            return new TeleportTarget(
                    unit.id(),
                    unit.type(),
                    unit.name(),
                    unit.dimension(),
                    unit.pos(),
                    unit.structure().resonance(),
                    unit.structure().tier(),
                    unit.structure().wear(),
                    unit.isLodestoneAnchor(),
                    unit.owner()
            );
        }

        private static TeleportTarget player(ServerPlayer player) {
            return new TeleportTarget(
                    player.getUUID(),
                    SpaceUnitType.PLAYER,
                    player.getName().getString(),
                    player.level().dimension(),
                    player.blockPosition().immutable(),
                    0.6D,
                    0,
                    0.0D,
                    false,
                    player.getUUID()
            );
        }
    }

    private record LandingSearchSession(
            TeleportSession teleport,
            NexusSafeLanding.Search search,
            long deadline) {
    }

    private record RoutedCommitPending(
            TeleportSession session,
            BlockPos landingPos) {
    }

    private record ManageableLodestone(
            NexusSpaceUnitRecord unit,
            ServerLevel level) {
    }

    static record PendingLodestoneRegistration(
            UUID playerId,
            net.minecraft.resources.ResourceKey<Level> dimension,
            BlockPos pos,
            InteractionHand hand,
            TeleportInterfaceItemResolver.RegistrationInputType inputType,
            MapId mapId,
            UUID boundUnitId,
            long expiresGameTime) {

        boolean matches(
                net.minecraft.resources.ResourceKey<Level> dimension,
                BlockPos pos,
                InteractionHand hand,
                TeleportInterfaceItemResolver.RegistrationInput input,
                long gameTime) {
            return !isExpired(gameTime)
                    && this.dimension.equals(dimension)
                    && this.pos.equals(pos)
                    && this.hand == hand
                    && input != null
                    && this.inputType == input.type()
                    && java.util.Objects.equals(this.mapId, input.mapId())
                    && java.util.Objects.equals(this.boundUnitId, input.boundUnitId());
        }

        boolean matchesDimensionId(String dimensionId) {
            return this.dimension.identifier().toString().equals(dimensionId);
        }

        boolean isExpired(long gameTime) {
            return gameTime > this.expiresGameTime;
        }

        boolean matchesHeld(ServerPlayer player) {
            if (player == null || !playerId.equals(player.getUUID())) return false;
            Optional<TeleportInterfaceItemResolver.RegistrationInput> current =
                    TeleportInterfaceItemResolver.resolveRegistrationInput(player, hand);
            return current.isPresent()
                    && current.get().type() == inputType
                    && java.util.Objects.equals(current.get().mapId(), mapId)
                    && java.util.Objects.equals(current.get().boundUnitId(), boundUnitId);
        }

        TeleportInterfaceItemResolver.RegistrationInput input() {
            return new TeleportInterfaceItemResolver.RegistrationInput(inputType, mapId, boundUnitId);
        }
    }

    private record TeleportSession(
            UUID playerId,
            String sourceType,
            UUID sourceUnitId,
            UUID targetUnitId,
            SpaceUnitType targetType,
            net.minecraft.resources.ResourceKey<Level> startDimension,
            BlockPos startPos,
            TeleportInterfaceType interfaceType,
            InteractionHand interactionHand,
            MapId mapId,
            UUID boundUnitId,
            boolean filledMapDataValidAtStart,
            boolean filledMapBonusActiveAtStart,
            int totalTicks,
            int remainingTicks,
            TeleportQuote acceptedQuote,
            NexusTeleportRouteSessionStore.AcceptedSession acceptedRoute) {

        private TeleportSession tick() {
            return new TeleportSession(
                    this.playerId,
                    this.sourceType,
                    this.sourceUnitId,
                    this.targetUnitId,
                    this.targetType,
                    this.startDimension,
                    this.startPos,
                    this.interfaceType,
                    this.interactionHand,
                    this.mapId,
                    this.boundUnitId,
                    this.filledMapDataValidAtStart,
                    this.filledMapBonusActiveAtStart,
                    this.totalTicks,
                    this.remainingTicks - 1,
                    this.acceptedQuote,
                    this.acceptedRoute
            );
        }
    }
}
