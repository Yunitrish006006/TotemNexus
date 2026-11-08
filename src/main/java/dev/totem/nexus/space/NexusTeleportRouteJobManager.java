package dev.totem.nexus.space;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.MinecraftServer;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Server-thread owner for bounded, replaceable per-player route-planning work. */
public final class NexusTeleportRouteJobManager {
    static final int MAX_ACTIVE_JOBS = 8;
    static final int GLOBAL_WORK_BUDGET = 1024;
    static final int JOB_WORK_SLICE = 64;
    private static final int MAX_JOB_VISITS = MAX_ACTIVE_JOBS * 4;
    private static final Scheduler SCHEDULER = new Scheduler(MAX_ACTIVE_JOBS);
    private static boolean registered;

    private NexusTeleportRouteJobManager() {
    }

    public static void register() {
        if (registered) return;
        registered = true;
        ServerTickEvents.END_SERVER_TICK.register(NexusTeleportRouteJobManager::tick);
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
                SCHEDULER.cancel(handler.getPlayer().getUUID()));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> SCHEDULER.clear());
    }

    static boolean replace(UUID playerId, NexusTeleportRoutePlanningJob.Job job,
            Consumer<Optional<NexusTeleportRoutePlanningJob.PlannedRoute>> completion) {
        Objects.requireNonNull(job, "Route planning job cannot be null");
        return SCHEDULER.replace(playerId, new ManagedJob() {
            @Override public int advance(int budget) { return job.advance(budget); }
            @Override public boolean complete() { return job.complete(); }
            @Override public Optional<NexusTeleportRoutePlanningJob.PlannedRoute> result() {
                return job.result();
            }
        }, completion);
    }

    static boolean replace(UUID playerId, NexusTeleportRouteQuoteJob job,
            Consumer<Optional<NexusTeleportRoutePlanningJob.PlannedRoute>> completion) {
        return SCHEDULER.replace(playerId,
                Objects.requireNonNull(job, "Route quote job cannot be null"), completion);
    }

    static void cancel(UUID playerId) { SCHEDULER.cancel(playerId); }

    private static void tick(MinecraftServer server) {
        SCHEDULER.tick(GLOBAL_WORK_BUDGET, JOB_WORK_SLICE, MAX_JOB_VISITS,
                playerId -> server.getPlayerList().getPlayer(playerId) != null);
    }

    interface ManagedJob {
        int advance(int budget);
        boolean complete();
        Optional<NexusTeleportRoutePlanningJob.PlannedRoute> result();
        default boolean refreshValidity() { return true; }
        default void cancel() { }
    }

    static final class Scheduler {
        private final int capacity;
        private final LinkedHashMap<UUID, Entry> jobs = new LinkedHashMap<>();

        Scheduler(int capacity) {
            if (capacity <= 0) throw new IllegalArgumentException("Route job capacity must be positive");
            this.capacity = capacity;
        }

        boolean replace(UUID playerId, ManagedJob job,
                Consumer<Optional<NexusTeleportRoutePlanningJob.PlannedRoute>> completion) {
            Objects.requireNonNull(playerId, "Route job player cannot be null");
            Objects.requireNonNull(job, "Managed route job cannot be null");
            Objects.requireNonNull(completion, "Route completion callback cannot be null");
            Entry previous = jobs.remove(playerId);
            if (previous == null && jobs.size() >= capacity) {
                fail(new Entry(job, completion));
                return false;
            }
            // Supersession is not a terminal result for the current client request: the
            // newly retained job owns that reply and the stale callback must not mutate
            // shared route-session state.
            if (previous != null) previous.job().cancel();
            jobs.put(playerId, new Entry(job, completion));
            return true;
        }

        int tick(int globalBudget, int slice, int maxVisits, Predicate<UUID> activePlayer) {
            if (globalBudget <= 0 || slice <= 0 || maxVisits <= 0) {
                throw new IllegalArgumentException("Route scheduler budgets must be positive");
            }
            Objects.requireNonNull(activePlayer, "Active-player predicate cannot be null");
            int used = 0;
            int visits = 0;
            while (!jobs.isEmpty() && used < globalBudget && visits++ < maxVisits) {
                Map.Entry<UUID, Entry> first = jobs.entrySet().iterator().next();
                UUID playerId = first.getKey();
                Entry entry = first.getValue();
                jobs.remove(playerId);
                if (!safeActive(activePlayer, playerId)) {
                    entry.job().cancel();
                    continue;
                }
                if (!safeRefresh(entry.job())) {
                    fail(entry);
                    continue;
                }
                int allowance = Math.min(slice, globalBudget - used);
                int consumed;
                try {
                    consumed = entry.job().advance(allowance);
                    if (consumed < 0 || consumed > allowance
                            || (!entry.job().complete() && consumed == 0)) {
                        throw new IllegalStateException("Route job violated its bounded-work contract");
                    }
                } catch (RuntimeException | Error failure) {
                    fail(entry);
                    continue;
                }
                used += consumed;
                if (entry.job().complete()) {
                    Optional<NexusTeleportRoutePlanningJob.PlannedRoute> result;
                    try {
                        result = Objects.requireNonNull(entry.job().result(), "Route job result cannot be null");
                    } catch (RuntimeException | Error failure) {
                        fail(entry);
                        continue;
                    }
                    try {
                        entry.completion().accept(result);
                    } catch (RuntimeException | Error failure) {
                        entry.job().cancel();
                    }
                } else {
                    jobs.put(playerId, entry);
                }
            }
            return used;
        }

        void cancel(UUID playerId) {
            Entry removed = jobs.remove(playerId);
            if (removed != null) removed.job().cancel();
        }

        void clear() {
            jobs.values().forEach(entry -> entry.job().cancel());
            jobs.clear();
        }

        int size() { return jobs.size(); }

        /** Non-disconnect terminal failures must release client/server pending state exactly once. */
        private static void fail(Entry entry) {
            entry.job().cancel();
            try {
                entry.completion().accept(Optional.empty());
            } catch (RuntimeException | Error ignored) {
                // A broken transport/callback must not escape the server tick or be retried.
            }
        }

        private static boolean safeRefresh(ManagedJob job) {
            try {
                return job.refreshValidity();
            } catch (RuntimeException | Error failure) {
                return false;
            }
        }

        private static boolean safeActive(Predicate<UUID> activePlayer, UUID playerId) {
            try {
                return activePlayer.test(playerId);
            } catch (RuntimeException | Error failure) {
                return false;
            }
        }

        private record Entry(
                ManagedJob job,
                Consumer<Optional<NexusTeleportRoutePlanningJob.PlannedRoute>> completion) {
        }
    }
}
