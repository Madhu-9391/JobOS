package com.jobos.application.service;

import java.util.ArrayList;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import java.util.function.Supplier;

/**
 * Combines overlapping snapshot checks, not completed snapshots.
 * The batch is detached BEFORE the SQL statement begins. Requests arriving
 * during that statement enter the next batch, even if the first check has
 * not yet completed. No time-based stale-data reuse.
 */
final class SnapshotBatcher implements AutoCloseable {
    private final Supplier<String> query;
    private final ArrayBlockingQueue<CompletableFuture<String>> waiting = new ArrayBlockingQueue<>(4096);
    private final Thread worker;
    private volatile boolean closed;
    SnapshotBatcher(Supplier<String> query) {
        this.query = Objects.requireNonNull(query);
        worker = Thread.ofPlatform().daemon().name("application-snapshot-batcher").start(this::run);
    }
    String freshVersion() {
        var result = new CompletableFuture<String>();
        synchronized (this) {
            if (closed) throw new IllegalStateException("Snapshot checker closed");
            if (!waiting.offer(result)) throw new IllegalStateException("Snapshot checker overloaded");
        }
        try { return result.get(10, TimeUnit.SECONDS); }
        catch (InterruptedException ex) {
            result.cancel(false);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Snapshot check interrupted", ex);
        } catch (TimeoutException ex) {
            result.cancel(false);
            throw new IllegalStateException("Snapshot check timed out", ex);
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof RuntimeException failure) throw failure;
            throw new IllegalStateException("Snapshot check failed", ex.getCause());
        }
    }
    private void run() {
        while (!closed) {
            var batch = new ArrayList<CompletableFuture<String>>(128);
            try {
                batch.add(waiting.take());
                // Drain currently queued requests without adding timer latency.
                waiting.drainTo(batch, 1023);
                if (closed) throw new IllegalStateException("Snapshot checker closed");
                // Every member entered the queue before this query started.
                String version = query.get();
                for (var item : batch) item.complete(version);
            } catch (InterruptedException ex) {
                fail(batch, ex);
                if (closed) break;
            } catch (RuntimeException ex) {
                fail(batch, ex);
            }
        }
    }
    private static void fail(ArrayList<CompletableFuture<String>> batch, Throwable failure) {
        for (var item : batch) item.completeExceptionally(failure);
    }
    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        worker.interrupt();
        var abandoned = new ArrayList<CompletableFuture<String>>();
        waiting.drainTo(abandoned);
        fail(abandoned, new IllegalStateException("Snapshot checker closed"));
    }
}
