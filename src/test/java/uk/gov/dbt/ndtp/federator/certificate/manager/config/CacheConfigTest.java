/*
 * SPDX-License-Identifier: Apache-2.0
 * © Crown Copyright 2026. This work has been developed by the National Digital Twin Programme and is legally
 * attributed to the Department for Business and Trade (UK) as the governing entity.
 */

package uk.gov.dbt.ndtp.federator.certificate.manager.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import uk.gov.dbt.ndtp.federator.certificate.manager.service.idp.TokenResponse;

class CacheConfigTest {

    private final CacheManager cacheManager = new CacheConfig().cacheManager();

    @Test
    void tokenCache_roundTripsAValue() {
        Cache tokenCache = cacheManager.getCache(CacheConfig.TOKEN_CACHE);

        assertNotNull(tokenCache);
        tokenCache.put("key", new TokenResponse("management-node-token", 600));

        assertEquals(
                "management-node-token",
                tokenCache.get("key", TokenResponse.class).getAccessToken());
    }

    @Test
    void otelTokenCache_retainsEntry_whenTokenNotYetExpired() {
        Cache otelTokenCache = cacheManager.getCache(CacheConfig.OTEL_TOKEN_CACHE);

        assertNotNull(otelTokenCache);
        otelTokenCache.put("key", new TokenResponse("otel-token", 600));

        TokenResponse cached = otelTokenCache.get("key", TokenResponse.class);
        assertNotNull(cached);
        assertEquals("otel-token", cached.getAccessToken());
    }

    @Test
    void otelTokenCache_evictsEntry_assoonAsTokenExpires() {
        Cache otelTokenCache = cacheManager.getCache(CacheConfig.OTEL_TOKEN_CACHE);

        assertNotNull(otelTokenCache);
        // expiresIn=0 -> expiryInstant is effectively now, so Caffeine's variable Expiry policy
        // computes a duration of ~0 nanos - the entry should already read as expired.
        otelTokenCache.put("key", new TokenResponse("already-expired-token", 0));

        assertNull(otelTokenCache.get("key", TokenResponse.class));
    }
}
