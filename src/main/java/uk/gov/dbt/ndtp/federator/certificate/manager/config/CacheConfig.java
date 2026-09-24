/*
 * SPDX-License-Identifier: Apache-2.0
 * © Crown Copyright 2026. This work has been developed by the National Digital Twin Programme and is legally
 * attributed to the Department for Business and Trade (UK) as the governing entity.
 */

package uk.gov.dbt.ndtp.federator.certificate.manager.config;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCache;
import org.springframework.cache.support.SimpleCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import uk.gov.dbt.ndtp.federator.certificate.manager.service.idp.TokenResponse;

/**
 * Configuration class for Spring Caching.
 * Enables caching and configures Caffeine as the cache provider.
 */
@Configuration
@EnableCaching
public class CacheConfig {

    public static final String TOKEN_CACHE = "tokenCache";

    /** Separate cache for the dpn-service-client OTEL OAuth2 token - see OtelTokenCacheServiceImpl. */
    public static final String OTEL_TOKEN_CACHE = "otelTokenCache";

    /**
     * Expires an {@code OTEL_TOKEN_CACHE} entry at exactly the wall-clock instant the cached
     * {@link TokenResponse} itself expires (per its own {@code expires_in}), mirroring how
     * dpn-federator-gateway caches this same dpn-service-client token as a Redis key whose TTL is
     * set to the raw {@code expires_in} - i.e. no proactive early-refresh margin. A cache miss
     * (natural eviction or first request) is what triggers {@code OtelTokenCacheServiceImpl} to
     * fetch a fresh token; there is no separate "nearing expiry" check.
     */
    private static final Expiry<Object, Object> OTEL_TOKEN_EXPIRY = new Expiry<>() {
        @Override
        public long expireAfterCreate(Object key, Object value, long currentTime) {
            return durationUntilExpiry((TokenResponse) value);
        }

        @Override
        public long expireAfterUpdate(Object key, Object value, long currentTime, long currentDuration) {
            return durationUntilExpiry((TokenResponse) value);
        }

        @Override
        public long expireAfterRead(Object key, Object value, long currentTime, long currentDuration) {
            return currentDuration;
        }

        private long durationUntilExpiry(TokenResponse tokenResponse) {
            Duration remaining = Duration.between(Instant.now(), tokenResponse.getExpiryInstant());
            return Math.max(0, remaining.toNanos());
        }
    };

    /**
     * Configures the CacheManager using Caffeine.
     *
     * <p>{@code tokenCache} (Management Node OAuth2 token) keeps a simple fixed TTL. {@code
     * otelTokenCache} uses a variable per-entry expiry tied to each token's own {@code
     * expires_in}, so it needs its own Caffeine instance rather than sharing one builder across
     * both caches.
     *
     * @return the configured CacheManager
     */
    @Bean
    public CacheManager cacheManager() {
        CaffeineCache tokenCache = new CaffeineCache(
                TOKEN_CACHE,
                Caffeine.newBuilder().expireAfterWrite(1, TimeUnit.HOURS).maximumSize(10).build());

        CaffeineCache otelTokenCache = new CaffeineCache(
                OTEL_TOKEN_CACHE,
                Caffeine.newBuilder().expireAfter(OTEL_TOKEN_EXPIRY).maximumSize(10).build());

        SimpleCacheManager cacheManager = new SimpleCacheManager();
        cacheManager.setCaches(List.of(tokenCache, otelTokenCache));
        cacheManager.initializeCaches();
        return cacheManager;
    }
}
