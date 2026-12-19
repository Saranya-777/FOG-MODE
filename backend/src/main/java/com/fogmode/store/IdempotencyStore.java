package com.fogmode.store;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * TTL-backed duplicate request / idempotency protection for mutating POST endpoints.
 * Scoped by (userId + idempotencyKey) so users cannot probe another user's cached responses.
 */
public class IdempotencyStore {

    private final long ttlSeconds;
    private final Map<String, Entry> cache = new ConcurrentHashMap<>();

    public IdempotencyStore(long ttlSeconds) {
        this.ttlSeconds = Math.max(30, ttlSeconds);
    }

    public Optional<CachedResponse> get(String userId, String key) {
        if (key == null || key.isBlank()) return Optional.empty();
        String composite = userId + "::" + key.trim();
        Entry entry = cache.get(composite);
        if (entry == null) return Optional.empty();
        if (Instant.now().isAfter(entry.expiresAt)) {
            cache.remove(composite);
            return Optional.empty();
        }
        return Optional.of(entry.response);
    }

    public void put(String userId, String key, int statusCode, String jsonBody) {
        if (key == null || key.isBlank()) return;
        String composite = userId + "::" + key.trim();
        cache.put(composite, new Entry(new CachedResponse(statusCode, jsonBody), Instant.now().plusSeconds(ttlSeconds)));
    }

    public record CachedResponse(int statusCode, String jsonBody) {}
    private record Entry(CachedResponse response, Instant expiresAt) {}
}
