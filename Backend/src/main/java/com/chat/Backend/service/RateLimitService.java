package com.chat.Backend.service;

import com.chat.Backend.exception.RateLimitException;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.Refill;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** Per-user token buckets. Throws RateLimitException (mapped to 429) when empty. */
@Service
public class RateLimitService {

    private static final int CLEANUP_THRESHOLD = 10_000;
    private static final long IDLE_MILLIS = Duration.ofMinutes(10).toMillis();
    private static final long CLEANUP_EVERY_OPS = 1024;

    private record Entry(Bucket bucket, long lastUsedMillis) {
    }

    private final ConcurrentHashMap<String, Entry> buckets = new ConcurrentHashMap<>();
    private final AtomicLong ops = new AtomicLong();

    public void checkMessages(java.util.UUID userId) {
        check("msg:" + userId, 60, Duration.ofMinutes(1));
    }

    public void checkUploads(java.util.UUID userId) {
        check("upl:" + userId, 20, Duration.ofMinutes(1));
    }

    public void checkEdits(java.util.UUID userId) {
        check("edit:" + userId, 30, Duration.ofMinutes(1));
    }

    public void checkDeletes(java.util.UUID userId) {
        check("del:" + userId, 20, Duration.ofMinutes(1));
    }

    public void checkReads(java.util.UUID userId) {
        check("read:" + userId, 240, Duration.ofMinutes(1));
    }

    private void check(String key, long capacity, Duration per) {
        long now = System.currentTimeMillis();
        Entry entry = buckets.compute(key, (k, existing) -> {
            Bucket b = existing == null
                    ? Bucket.builder()
                            .addLimit(Bandwidth.classic(capacity, Refill.greedy(capacity, per)))
                            .build()
                    : existing.bucket();
            return new Entry(b, now);
        });
        if (!entry.bucket().tryConsume(1)) {
            throw new RateLimitException("Rate limit exceeded, try again later");
        }
        if (buckets.size() > CLEANUP_THRESHOLD && ops.incrementAndGet() % CLEANUP_EVERY_OPS == 0) {
            buckets.entrySet().removeIf(e -> now - e.getValue().lastUsedMillis() > IDLE_MILLIS);
        }
    }
}
