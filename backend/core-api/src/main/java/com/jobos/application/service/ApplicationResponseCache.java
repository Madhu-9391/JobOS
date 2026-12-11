package com.jobos.application.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectWriter;
import com.jobos.application.entity.Application;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.UUID;
import java.util.concurrent.atomic.LongAdder;

/**
 * Bounded, process-local cache. Every hit first checks a fresh database snapshot;
 * the version for a miss is fetched in the SAME statement as the data.
 * A write anywhere can conservatively invalidate entries. No writer locks,
 * TTL-only invalidation, or shared cache between tenants.
 */
@Service
public class ApplicationResponseCache {
    private static final int MAX_ENTRIES = 128;
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final int MAX_ENTRY_BYTES = 256 * 1024;
    private static final int MAX_VERSION_LENGTH = 4096;
    private static final long MAX_AGE_NANOS = java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
    private record Key(UUID userId, Application.Stage stage) {}
    private record Entry(String version, byte[] bytes, long born) {}
    private final ApplicationReadService reads;
    private final ObjectWriter writer;
    private final boolean enabled;
    private final SnapshotBatcher snapshotBatcher;
    private final LinkedHashMap<Key, Entry> cache = new LinkedHashMap<>(16, .75f, true);
    private final LongAdder hits = new LongAdder();
    private final LongAdder misses = new LongAdder();
    private int bytesUsed;

    @org.springframework.beans.factory.annotation.Autowired
    public ApplicationResponseCache(ApplicationReadService reads, ObjectMapper mapper,
            @Value("${jobos.applications.response-cache.enabled:false}") boolean enabled,
            @Value("${jobos.applications.response-cache.batch-snapshots:false}") boolean batchSnapshots) {
        this.reads = reads;
        this.writer = mapper.writer();
        this.enabled = enabled;
        this.snapshotBatcher = enabled && batchSnapshots ? new SnapshotBatcher(reads::currentVersion) : null;
    }

    // Keep the existing constructor for callers and unit tests.
    public ApplicationResponseCache(ApplicationReadService reads, ObjectMapper mapper, boolean enabled) {
        this(reads, mapper, enabled, false);
    }

    @jakarta.annotation.PreDestroy
    public void close() {
        if (snapshotBatcher != null) snapshotBatcher.close();
    }

    public byte[] json(UUID userId, Application.Stage stage) {
        if (!enabled) return serialize(reads.list(userId, stage));
        Key key = new Key(userId, stage);
        String version = snapshotBatcher == null ? reads.currentVersion() : snapshotBatcher.freshVersion();
        byte[] cached = get(key, version);
        if (cached != null) {
            hits.increment();
            return cached;
        }
        misses.increment();
        ApplicationReadService.SnapshotList fresh = reads.snapshotList(userId, stage);
        byte[] json = serialize(fresh.rows());
        put(key, fresh.version(), json);
        return json;
    }

    private byte[] serialize(Object value) {
        try { return writer.writeValueAsBytes(value); }
        catch (JsonProcessingException ex) { throw new IllegalStateException("Application serialization failed", ex); }
    }

    private synchronized byte[] get(Key key, String version) {
        Entry entry = cache.get(key);
        if (entry == null || version == null || !version.equals(entry.version())
                || System.nanoTime() - entry.born() >= MAX_AGE_NANOS) return null;
        return entry.bytes();
    }

    private synchronized void put(Key key, String version, byte[] value) {
        if (version == null || version.length() > MAX_VERSION_LENGTH || value.length > MAX_ENTRY_BYTES) return;
        Entry previous = cache.put(key, new Entry(version, value, System.nanoTime()));
        if (previous != null) bytesUsed -= previous.bytes().length;
        bytesUsed += value.length;
        while (cache.size() > MAX_ENTRIES || bytesUsed > MAX_BYTES) {
            var it = cache.entrySet().iterator();
            bytesUsed -= it.next().getValue().bytes().length;
            it.remove();
        }
    }
    public long hitCount() { return hits.sum(); }
    public long missCount() { return misses.sum(); }
}
