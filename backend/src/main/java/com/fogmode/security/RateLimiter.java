package com.fogmode.security;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-client sliding-window request rate limiter (1-minute window).
 * Complements AWS API Gateway throttling stages for burst protection.
 */
public class RateLimiter {

    private final int maxRequestsPerMinute;
    private final Map<String, Deque<Long>> buckets = new ConcurrentHashMap<>();

    public RateLimiter(int maxRequestsPerMinute) {
        this.maxRequestsPerMinute = Math.max(10, maxRequestsPerMinute);
    }

    public boolean allow(String clientKey) {
        long now = Instant.now().toEpochMilli();
        long cutoff = now - 60_000L;
        Deque<Long> timestamps = buckets.computeIfAbsent(clientKey == null ? "global" : clientKey, k -> new ArrayDeque<>());
        synchronized (timestamps) {
            while (!timestamps.isEmpty() && timestamps.peekFirst() < cutoff) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= maxRequestsPerMinute) {
                return false;
            }
            timestamps.addLast(now);
            return true;
        }
    }

    public int getMaxRequestsPerMinute() {
        return maxRequestsPerMinute;
    }
}
