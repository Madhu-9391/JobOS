package com.jobos.application.service;

import org.junit.jupiter.api.Test;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class SnapshotBatcherTest {
    @Test void sequentialRequestsNeverReuseCompletedSnapshot() {
        var calls = new AtomicInteger();
        try (var batcher = new SnapshotBatcher(() -> "v" + calls.incrementAndGet())) {
            assertEquals("v1", batcher.freshVersion());
            assertEquals("v2", batcher.freshVersion());
        }
    }
    @Test void arrivalAfterQueryStartsNeverReceivesEarlierSnapshot() throws Exception {
        var calls = new AtomicInteger();
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var caller = Executors.newFixedThreadPool(2);
        try (var batcher = new SnapshotBatcher(() -> {
            int n = calls.incrementAndGet();
            if (n == 1) {
                started.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("test timeout");
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt(); throw new IllegalStateException(ex);
                }
            }
            return "v" + n;
        })) {
            var first = caller.submit(batcher::freshVersion);
            assertTrue(started.await(5, TimeUnit.SECONDS));
            var later = caller.submit(batcher::freshVersion);
            release.countDown();
            assertEquals("v1", first.get(5, TimeUnit.SECONDS));
            assertEquals("v2", later.get(5, TimeUnit.SECONDS));
        } finally { release.countDown(); caller.shutdownNow(); }
    }
    @Test void databaseFailurePropagatesAndNextRequestRecovers() {
        var calls = new AtomicInteger();
        try (var batcher = new SnapshotBatcher(() -> {
            if (calls.incrementAndGet() == 1) throw new IllegalStateException("db unavailable");
            return "fresh";
        })) {
            var error = assertThrows(IllegalStateException.class, batcher::freshVersion);
            assertEquals("db unavailable", error.getMessage());
            assertEquals("fresh", batcher.freshVersion());
        }
    }
    @Test void closedBatcherRejectsNewRequests() {
        var batcher = new SnapshotBatcher(() -> "v");
        batcher.close();
        batcher.close();
        assertThrows(IllegalStateException.class, batcher::freshVersion);
    }
    @Test void burstCompletesEveryCallerWithFreshSnapshot() throws Exception {
        var calls = new AtomicInteger();
        var executor = Executors.newFixedThreadPool(32);
        var gate = new CountDownLatch(1);
        try (var batcher = new SnapshotBatcher(() -> "v" + calls.incrementAndGet())) {
            var futures = new java.util.ArrayList<Future<String>>();
            for (int i = 0; i < 128; i++) {
                futures.add(executor.submit(() -> { gate.await(); return batcher.freshVersion(); }));
            }
            gate.countDown();
            for (var f : futures) assertTrue(f.get(10, TimeUnit.SECONDS).startsWith("v"));
            assertTrue(calls.get() > 0 && calls.get() <= 128);
        } finally { executor.shutdownNow(); }
    }
}
