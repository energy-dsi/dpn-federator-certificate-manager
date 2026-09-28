/*
 * SPDX-License-Identifier: Apache-2.0
 * © Crown Copyright 2026. This work has been developed by the National Digital Twin Programme and is legally
 * attributed to the Department for Business and Trade (UK) as the governing entity.
 */

package uk.gov.dbt.ndtp.federator.certificate.manager.service.idp;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Service;
import uk.gov.dbt.ndtp.federator.certificate.manager.config.CacheConfig;
import uk.gov.dbt.ndtp.federator.certificate.manager.exception.OAuth2TokenException;

/**
 * Service for caching and managing the lifecycle of the dpn-service-client OAuth2 access token
 * used to authenticate OTLP export, keyed off a separate cache ({@link
 * CacheConfig#OTEL_TOKEN_CACHE}) so it never interferes with {@link TokenCacheServiceImpl}'s
 * Management Node token.
 *
 * <p>Unlike {@link TokenCacheServiceImpl} (which proactively refreshes ahead of a fixed expiry
 * margin), this cache relies purely on Caffeine's variable per-entry expiry ({@code
 * CacheConfig#OTEL_TOKEN_EXPIRY}), which evicts the entry at exactly the instant the token itself
 * expires. This mirrors how dpn-federator-gateway caches the same dpn-service-client token as a
 * Redis key whose TTL is the raw {@code expires_in} - a cache miss (natural eviction, or nothing
 * cached yet) is what triggers a fresh fetch; there's no separate "nearing expiry" check here.
 *
 * <p>Gated by the same {@code application.otel.oauth2.enabled} property as {@link
 * OtelOAuth2TokenServiceImpl} (its only dependency) and {@code OtelOAuthExportConfig} (its only
 * consumer) - without this, disabling the feature would still try to create this bean, which
 * would fail to autowire {@link OtelOAuth2TokenService} since that bean wouldn't exist.
 */
@Slf4j
@Service
@ConditionalOnProperty(name = "application.otel.oauth2.enabled", havingValue = "true")
public class OtelTokenCacheServiceImpl implements OtelTokenCacheService {

    private static final String CACHE_KEY = "currentToken";

    private final OtelOAuth2TokenService tokenService;
    private final CacheManager cacheManager;

    /**
     * Constructs the OtelTokenCacheServiceImpl.
     *
     * @param tokenService the service used to fetch OTEL OAuth2 tokens
     * @param cacheManager the Spring cache manager
     */
    public OtelTokenCacheServiceImpl(OtelOAuth2TokenService tokenService, CacheManager cacheManager) {
        this.tokenService = tokenService;
        this.cacheManager = cacheManager;
    }

    /**
     * Retrieves the current access token.
     * If a token is already cached and valid, it is returned. Otherwise, a new token is requested.
     *
     * @return the current JWT access token
     * @throws OAuth2TokenException if the token refresh fails
     */
    @Override
    public String getToken() {
        log.debug("Fetching OTEL OAuth2 token from cache or requesting new one");
        Cache cache = cacheManager.getCache(CacheConfig.OTEL_TOKEN_CACHE);
        if (cache == null) {
            log.warn("Cache {} not found, fetching fresh token", CacheConfig.OTEL_TOKEN_CACHE);
            return refreshToken();
        }

        TokenResponse tokenResponse = cache.get(CACHE_KEY, TokenResponse.class);
        if (tokenResponse == null) {
            log.debug("OTEL OAuth2 token not cached (missing or naturally expired), refreshing");
            return refreshToken();
        }

        return tokenResponse.getAccessToken();
    }

    /**
     * Refreshes the OAuth2 access token by requesting a new one from the server.
     * The new token is then stored in the cache.
     *
     * @return the new JWT access token
     * @throws OAuth2TokenException if the token refresh fails
     */
    @Override
    public synchronized String refreshToken() {
        log.debug("Requesting fresh OTEL OAuth2 token from server");
        try {
            TokenResponse response = tokenService.getAccessToken();
            Cache cache = cacheManager.getCache(CacheConfig.OTEL_TOKEN_CACHE);
            if (cache != null) {
                cache.put(CACHE_KEY, response);
            }
            return response.getAccessToken();
        } catch (Exception e) {
            log.error("Failed to refresh OTEL OAuth2 token", e);
            // Invalidate cache on failure to ensure next getToken() tries again
            Cache cache = cacheManager.getCache(CacheConfig.OTEL_TOKEN_CACHE);
            if (cache != null) {
                cache.evict(CACHE_KEY);
            }
            throw e;
        }
    }
}
