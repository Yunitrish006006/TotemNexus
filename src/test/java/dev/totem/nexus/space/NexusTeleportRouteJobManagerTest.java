package dev.totem.nexus.space;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class NexusTeleportRouteJobManagerTest {
    @Test
    void roundRobinRespectsGlobalSliceAndVisitBudgets() {
        var scheduler = new NexusTeleportRouteJobManager.Scheduler(3);
        FakeJob first = new FakeJob(100);
        FakeJob second = new FakeJob(100);
        FakeJob third = new FakeJob(100);
        scheduler.replace(id(1), first, ignored -> { });
        scheduler.replace(id(2), second, ignored -> { });
        scheduler.replace(id(3), third, ignored -> { });

        assertEquals(18, scheduler.tick(20, 6, 3, ignored -> true));
        assertEquals(List.of(6), first.advances);
        assertEquals(List.of(6), second.advances);
        assertEquals(List.of(6), third.advances);
        assertEquals(3, scheduler.size());
    }

    @Test
    void replacementCancelsOldJobAndKeepsLatestAtCapacity() {
        var scheduler = new NexusTeleportRouteJobManager.Scheduler(1);
        FakeJob old = new FakeJob(10);
        FakeJob replacement = new FakeJob(10);
        FakeJob rejected = new FakeJob(10);
        AtomicInteger oldFailures = new AtomicInteger();
        AtomicInteger rejectedFailures = new AtomicInteger();

        assertTrue(scheduler.replace(id(1), old, result -> {
            assertTrue(result.isEmpty());
            oldFailures.incrementAndGet();
        }));
        assertTrue(scheduler.replace(id(1), replacement, ignored -> { }));
        assertTrue(old.cancelled);
        assertEquals(0, oldFailures.get());
        assertFalse(scheduler.replace(id(2), rejected, result -> {
            assertTrue(result.isEmpty());
            rejectedFailures.incrementAndGet();
        }));
        assertTrue(rejected.cancelled);
        assertEquals(1, rejectedFailures.get());
        assertEquals(1, scheduler.size());
    }

    @Test
    void capacityCallbackAndProductionFallbackOwnOneTerminalCompletion() {
        var scheduler = new NexusTeleportRouteJobManager.Scheduler(1);
        assertTrue(scheduler.replace(id(1), new FakeJob(10), ignored -> { }));
        AtomicInteger terminalNotifications = new AtomicInteger();
        Consumer<Optional<NexusTeleportRoutePlanningJob.PlannedRoute>> completion =
                NexusSpaceUnitAuthority.onceRouteCompletion(
                        result -> terminalNotifications.incrementAndGet());

        boolean queued = scheduler.replace(id(2), new FakeJob(10), completion);
        if (!queued) completion.accept(Optional.empty());

        assertFalse(queued);
        assertEquals(1, terminalNotifications.get());
    }

    @Test
    void completionPublishesOnceAndRemovesJob() {
        var scheduler = new NexusTeleportRouteJobManager.Scheduler(2);
        FakeJob job = new FakeJob(5);
        AtomicInteger completions = new AtomicInteger();
        scheduler.replace(id(1), job, ignored -> completions.incrementAndGet());

        assertEquals(5, scheduler.tick(20, 8, 4, ignored -> true));
        assertEquals(1, completions.get());
        assertEquals(0, scheduler.size());
        assertEquals(0, scheduler.tick(20, 8, 4, ignored -> true));
        assertEquals(1, completions.get());
    }

    @Test
    void disconnectInvalidityFailureAndZeroProgressFailClosed() {
        var scheduler = new NexusTeleportRouteJobManager.Scheduler(4);
        FakeJob disconnected = new FakeJob(10);
        FakeJob invalid = new FakeJob(10);
        invalid.valid = false;
        FakeJob failed = new FakeJob(10);
        failed.fail = true;
        FakeJob stalled = new FakeJob(10);
        stalled.stall = true;
        AtomicInteger disconnectedCompletions = new AtomicInteger();
        AtomicInteger failureCompletions = new AtomicInteger();
        scheduler.replace(id(1), disconnected, ignored -> disconnectedCompletions.incrementAndGet());
        scheduler.replace(id(2), invalid, result -> recordUnavailable(result, failureCompletions));
        scheduler.replace(id(3), failed, result -> recordUnavailable(result, failureCompletions));
        scheduler.replace(id(4), stalled, result -> recordUnavailable(result, failureCompletions));

        assertEquals(0, scheduler.tick(20, 5, 4, player -> !player.equals(id(1))));
        assertEquals(0, scheduler.size());
        assertTrue(disconnected.cancelled);
        assertTrue(invalid.cancelled);
        assertTrue(failed.cancelled);
        assertTrue(stalled.cancelled);
        assertEquals(0, disconnectedCompletions.get());
        assertEquals(3, failureCompletions.get());
    }

    @Test
    void explicitCancelAndClearReleaseEveryRetainedJob() {
        var scheduler = new NexusTeleportRouteJobManager.Scheduler(3);
        FakeJob first = new FakeJob(10);
        FakeJob second = new FakeJob(10);
        scheduler.replace(id(1), first, ignored -> { });
        scheduler.replace(id(2), second, ignored -> { });

        scheduler.cancel(id(1));
        scheduler.clear();
        assertTrue(first.cancelled);
        assertTrue(second.cancelled);
        assertEquals(0, scheduler.size());
    }

    @Test
    void completionCallbackFailureCannotEscapeServerTick() {
        var scheduler = new NexusTeleportRouteJobManager.Scheduler(1);
        FakeJob job = new FakeJob(1);
        scheduler.replace(id(1), job, ignored -> { throw new IllegalStateException("delivery failed"); });

        assertDoesNotThrow(() -> scheduler.tick(4, 2, 2, ignored -> true));
        assertTrue(job.cancelled);
        assertEquals(0, scheduler.size());
    }

    @Test
    void resultFailurePublishesUnavailableOnce() {
        var scheduler = new NexusTeleportRouteJobManager.Scheduler(1);
        FakeJob job = new FakeJob(1);
        job.resultFails = true;
        AtomicInteger completions = new AtomicInteger();
        scheduler.replace(id(1), job, result -> recordUnavailable(result, completions));

        assertEquals(1, scheduler.tick(4, 2, 2, ignored -> true));
        assertTrue(job.cancelled);
        assertEquals(1, completions.get());
        assertEquals(0, scheduler.tick(4, 2, 2, ignored -> true));
        assertEquals(1, completions.get());
    }

    private static final class FakeJob implements NexusTeleportRouteJobManager.ManagedJob {
        private int remaining;
        private final List<Integer> advances = new ArrayList<>();
        private boolean valid = true;
        private boolean fail;
        private boolean stall;
        private boolean resultFails;
        private boolean cancelled;

        private FakeJob(int remaining) { this.remaining = remaining; }

        @Override
        public int advance(int budget) {
            if (fail) throw new IllegalStateException("failure");
            if (stall) return 0;
            int used = Math.min(remaining, budget);
            remaining -= used;
            advances.add(used);
            return used;
        }

        @Override public boolean complete() { return remaining == 0; }
        @Override public Optional<NexusTeleportRoutePlanningJob.PlannedRoute> result() {
            if (resultFails) throw new IllegalStateException("result failure");
            return Optional.empty();
        }
        @Override public boolean refreshValidity() { return valid; }
        @Override public void cancel() { cancelled = true; }
    }

    private static void recordUnavailable(Optional<?> result, AtomicInteger completions) {
        assertTrue(result.isEmpty());
        completions.incrementAndGet();
    }

    private static UUID id(int value) { return new UUID(0L, value); }
}
