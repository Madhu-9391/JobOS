package com.jobos.common.performance;

import java.util.Objects;
import java.util.concurrent.*;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/** Coalesces only pending identical reads; never retains a completed result.
 * Each batch is detached before the database read starts. Callers arriving
 * after detachment belong to a later batch. Fixed lock stripes bound state
 * independent of historic keys; pending entries live only during requests.
 */
public final class ReadCoalescer<K,V> {
    private final ConcurrentHashMap<K,CompletableFuture<V>> pending = new ConcurrentHashMap<>();
    private final ReentrantLock[] stripes = new ReentrantLock[64];
    public ReadCoalescer() {
        for (int i=0;i<stripes.length;i++) stripes[i]=new ReentrantLock(true);
    }
    public V read(K key, Supplier<V> query) {
        Objects.requireNonNull(key); Objects.requireNonNull(query);
        var result = new CompletableFuture<V>();
        var existing = pending.putIfAbsent(key,result);
        if (existing != null) return await(existing);
        var lock = stripes[Math.floorMod(key.hashCode(),stripes.length)];
        boolean acquired = false;
        try {
            lock.lockInterruptibly();
            acquired = true;
            pending.remove(key,result);
            V value = query.get();
            result.complete(value);
            return value;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            var error = new IllegalStateException("Read interrupted",ex);
            result.completeExceptionally(error);
            throw error;
        } catch (RuntimeException | Error ex) {
            result.completeExceptionally(ex);
            throw ex;
        } finally {
            pending.remove(key,result);
            if (acquired) lock.unlock();
        }
    }
    private V await(CompletableFuture<V> result) {
        try { return result.get(30, TimeUnit.SECONDS); }
        catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new IllegalStateException("Read interrupted",ex); }
        catch (TimeoutException ex) { throw new IllegalStateException("Read timed out",ex); }
        catch (ExecutionException ex) {
            if (ex.getCause() instanceof RuntimeException failure) throw failure;
            if (ex.getCause() instanceof Error failure) throw failure;
            throw new IllegalStateException("Read failed",ex.getCause());
        }
    }
}
