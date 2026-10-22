# OTel Collector OAuth2 Authentication

This document describes the design of authenticated OTLP export from the Federator
Certificate Manager to the OpenTelemetry Collector, implemented on the
`feature-otel-oauth` branch.

---

## Background

**User story:** *As DPN Administrator, I need the OTel Collector connection to be
authenticated, so that OTLP telemetry cannot be forged or intercepted by an
unauthenticated party.*

Certificate Manager already exports traces and logs to an OTel Collector over
HTTPS/OTLP (see [Architecture Overview](architecture.md)). Until this feature, that
connection was authenticated only by TLS server trust — the Collector never verified
*who* was sending it data. This work adds an OAuth2 (`client_credentials`) Bearer token
to every OTLP export request, using the same `dpn-service-client` Keycloak client the
sibling `dpn-federator-gateway` repository already uses for its own OTLP export,
Redis-gating, and Kafka OAUTHBEARER authentication — so no new Keycloak client had to
be provisioned.

This is a **separate, independent authentication flow** from the existing
`application.oauth2.*` client-credentials flow used to talk to the Management Node
(see [Security & mTLS](security.md)). The two flows use different Keycloak clients,
different token caches, and never interact.

---

## Design

### Why exporter builder customizers, not a custom exporter

Certificate Manager's OTLP export is entirely delegated to Spring Boot 4.1's native
OTLP autoconfiguration (`management.tracing.export.otlp.*` /
`management.opentelemetry.logging.export.otlp.*` in `application.yml`), not
hand-built. Spring Boot exposes `OtlpHttpSpanExporterBuilderCustomizer` and
`OtlpHttpLogRecordExporterBuilderCustomizer` extension points specifically so
additional behaviour (headers, timeouts, etc.) can be layered onto the exporter it
builds, without the application needing to construct the OTLP SDK exporters itself.
`OtelOAuthExportConfig` registers one bean of each type, which simply attaches a
`Bearer` header supplier to the builder Spring is already assembling:

```java
builder.setHeaders(() -> Map.of("Authorization", "Bearer " + tokenCacheService.getToken()));
```

Because the header supplier is re-evaluated on every export batch (not baked in once
at startup), token refresh is transparent to the exporter — it always calls through to
the cache, which decides whether to serve a cached token or fetch a new one.

### Why a separate token service/cache, not reuse of the Management Node's

`OAuth2TokenServiceImpl`/`TokenCacheServiceImpl` already exist for the Management Node
client (`application.oauth2.*`, mTLS-secured). Rather than parameterising those classes
for a second client, this feature adds parallel, structurally identical classes
(`OtelOAuth2TokenServiceImpl`/`OtelTokenCacheServiceImpl`) with their own Caffeine cache
entry. This keeps the two token lifecycles (different clients, different auth modes,
different failure domains) from ever being able to interfere with each other, at the
cost of some duplication. This mirrors how `dpn-federator-gateway` also keeps its
`redis.idp.*` (OTel/Redis/Kafka) and `idp.*` (Management Node) token flows structurally
separate.

### Plain client_credentials, not mTLS

Unlike the Management Node flow, this client authenticates with `client_id` +
`client_secret` only — no mTLS. This matches how `dpn-federator-gateway` already
authenticates as `dpn-service-client` (`redis.idp.mtls.enabled=false` there), because
that client has no client certificate provisioned. Introducing mTLS here would have
required provisioning one specifically for this purpose.

### Trusting the Collector vs. trusting Keycloak

Two independent TLS trust decisions are involved, and they are deliberately configured
independently:

- **App → Collector (OTLP export):** trust comes from the pre-existing
  `spring.ssl.bundle.jks.otel-collector` bundle (`OTEL_TRUSTSTORE_LOCATION`/
  `OTEL_TRUSTSTORE_PASSWORD`), unchanged by this feature.
- **App → Keycloak (token fetch):** `OtelOAuth2TokenServiceImpl` builds its own
  `RestClient`. By default (`application.otel.oauth2.truststore-location` unset) it
  uses the JVM's default trust store — the right choice when Keycloak's certificate
  chains to a CA already in `cacerts` (the common case in real deployments). When it
  doesn't (e.g. a self-signed local Keycloak), `truststore-location`/
  `truststore-password` can be set to build a dedicated `SSLContext` for this client
  only, without affecting the Collector connection or Vault's own SSL configuration.
  This mirrors `dpn-federator-gateway`'s `HttpClientFactoryUtils`/`SSLUtils`, which
  never relies on the JVM default trust store for its Keycloak calls.

---

## Component Diagram

```mermaid
C4Component
    title Component Diagram — OTel OAuth2 Export

    Container_Boundary(otel, "OTLP Export (Spring Boot autoconfiguration)") {
        Component(exporters, "OTLP Span/LogRecord Exporters", "OTel SDK (Spring-managed)", "Built by Spring Boot from management.opentelemetry.* properties")
        Component(exportCfg, "OtelOAuthExportConfig", "@Configuration", "Registers exporter builder customizers; active only when application.otel.oauth2.enabled=true")
    }

    Container_Boundary(auth, "OTel OAuth2 Authentication") {
        Component(cache, "OtelTokenCacheServiceImpl", "Service", "Caffeine-backed cache; reactive refresh on cache miss; evicts on failure")
        Component(tokenSvc, "OtelOAuth2TokenServiceImpl", "Service", "client_credentials POST to Keycloak; Retry + CircuitBreaker 'otel-oauth2'")
    }

    Component(cacheCfg, "CacheConfig", "Configuration", "Defines OTEL_TOKEN_CACHE (Caffeine, variable per-entry expiry = token's own expires_in)")

    System_Ext(idp, "Keycloak", "dpn-service-client realm, client_credentials grant")
    System_Ext(collector, "OTel Collector", "OTLP/HTTP receiver, port 4318")

    Rel(exportCfg, exporters, "setHeaders(() -> Bearer <token>)")
    Rel(exportCfg, cache, "getToken()")
    Rel(cache, tokenSvc, "getAccessToken()")
    Rel(cache, cacheCfg, "cacheManager.getCache(OTEL_TOKEN_CACHE)")
    Rel(tokenSvc, idp, "POST /realms/dpn-realm/protocol/openid-connect/token", "client_credentials, plain HTTPS")
    Rel(exporters, collector, "POST /v1/traces, /v1/logs", "HTTPS + Bearer token")
```

---

## Sequence: Export with Token Refresh

```mermaid
sequenceDiagram
    participant SDK as OTLP Exporter (OTel SDK)
    participant Cfg as OtelOAuthExportConfig
    participant Cache as OtelTokenCacheServiceImpl
    participant Token as OtelOAuth2TokenServiceImpl
    participant KC as Keycloak
    participant Col as OTel Collector

    SDK->>Cfg: build request, evaluate headers supplier
    Cfg->>Cache: getToken()
    alt entry present (not yet expired)
        Cache-->>Cfg: cached access token
    else cache miss (missing, or Caffeine already evicted it)
        Cache->>Token: getAccessToken()
        Token->>KC: POST /token (grant_type=client_credentials)
        KC-->>Token: access_token, expires_in
        Token-->>Cache: TokenResponse
        Cache->>Cache: cache.put(currentToken, response)
        Cache-->>Cfg: new access token
    end
    Cfg-->>SDK: Authorization: Bearer <token>
    SDK->>Col: POST /v1/traces or /v1/logs (Bearer token)
    Col-->>SDK: 200 OK
```

**Cache expiry design — reactive, no proactive refresh margin.** `CacheConfig` gives
`OTEL_TOKEN_CACHE` a Caffeine `Expiry` policy (not a fixed `expireAfterWrite`) that expires
each entry at exactly the wall-clock instant the cached `TokenResponse` itself expires
(`TokenResponse.expiryInstant`, derived from Keycloak's own `expires_in`). There is no
separate "refresh N seconds before expiry" check in `OtelTokenCacheServiceImpl` — a cache
miss (nothing cached yet, or Caffeine already evicted an expired entry) is what triggers a
fresh fetch. This deliberately mirrors how `dpn-federator-gateway` caches this same
`dpn-service-client` token as a Redis key whose TTL is set to the raw `expires_in`, with no
early-refresh buffer either.

An earlier version of this cache used a fixed proactive-refresh margin
(`REFRESH_BEFORE_EXPIRY_SECONDS`). That was replaced after a production incident: the
margin (300s) happened to equal the actual token lifespan Keycloak issues for
`dpn-service-client` in this environment (also 300s), so every single `getToken()` call
saw the token as "already expiring" and re-authenticated with Keycloak on every export —
defeating the cache entirely. The variable-expiry design removes that whole class of
margin-vs-lifespan mismatch, at the cost of a small window (shared with the gateway's
design) where a token could theoretically expire between being read from the cache and
being used on the wire — acceptable here since a dropped telemetry export is low-stakes
and gets retried on the next batch.

On token fetch failure, `OtelTokenCacheServiceImpl.refreshToken()` evicts the cache
entry (so the next export attempt tries again rather than reusing a known-bad state)
and rethrows; `OtelOAuth2TokenServiceImpl` is additionally guarded by a Resilience4j
`Retry` + `CircuitBreaker` pair (instance name `otel-oauth2`) so repeated Keycloak
failures don't retry indefinitely or block the exporter thread.

---

## Classes

| Class | Package | Responsibility |
|---|---|---|
| `OtelOAuth2TokenService` / `Impl` | `service.idp` | Fetches a fresh access token from Keycloak via `client_credentials`. Active only when `application.otel.oauth2.enabled=true`. |
| `OtelTokenCacheService` / `Impl` | `service.idp` | Caches the token in `CacheConfig.OTEL_TOKEN_CACHE`; refreshes reactively on a cache miss (nothing else to decide - Caffeine's `Expiry` policy handles the "is it still valid" question); evicts on failure. |
| `OtelOAuthExportConfig` | `config.telemetry` | Registers `OtlpHttpSpanExporterBuilderCustomizer` and `OtlpHttpLogRecordExporterBuilderCustomizer` beans that attach the Bearer header. |
| `CacheConfig` | `config` | Extended with `OTEL_TOKEN_CACHE` — its own `CaffeineCache` (not sharing a builder with the pre-existing Management Node `TOKEN_CACHE`) using a custom `Expiry` keyed to each token's own `expires_in`. |

---

## Configuration Reference

### Application properties (`application.yml`)

| Environment Variable | Property Path | Default | Description |
|---|---|---|---|
| `OTEL_EXPORTER_OTLP_OAUTH_ENABLED` | `application.otel.oauth2.enabled` | `false` | Master switch. When `false`, none of the OAuth2 beans exist and OTLP export is unauthenticated (previous behaviour, unchanged). |
| `OTEL_OAUTH2_TOKEN_URI` | `application.otel.oauth2.token-uri` | _(empty)_ | Keycloak token endpoint, e.g. `https://keycloak/realms/dpn-realm/protocol/openid-connect/token`. |
| `OTEL_OAUTH2_CLIENT_ID` | `application.otel.oauth2.client-id` | `dpn-service-client` | Keycloak client id — the same client `dpn-federator-gateway` uses for Redis/Kafka/OTel auth. |
| `OTEL_OAUTH2_CLIENT_SECRET` | `application.otel.oauth2.client-secret` | _(empty)_ | Client secret for the `client_credentials` grant. |
| `OTEL_OAUTH2_TRUSTSTORE_LOCATION` | `application.otel.oauth2.truststore-location` | _(empty)_ | Spring resource location (`file:...` / `classpath:...`) of a PKCS12 truststore for validating **Keycloak's** TLS certificate. Blank means "trust whatever the JVM default `cacerts` already trusts." |
| `OTEL_OAUTH2_TRUSTSTORE_PASSWORD` | `application.otel.oauth2.truststore-password` | _(empty)_ | Password for the truststore above. |

### Resilience4j (`otel-oauth2` instance)

| Environment Variable | Default | Description |
|---|---|---|
| `RESILIENCE4J_OTEL_OAUTH2_RETRY_MAX_ATTEMPTS` | `3` | Max attempts before failing. |
| `RESILIENCE4J_OTEL_OAUTH2_RETRY_WAIT` | `500ms` | Initial backoff, exponential (×`RESILIENCE4J_OTEL_OAUTH2_RETRY_MULTIPLIER`, default `2`). |
| `RESILIENCE4J_OTEL_OAUTH2_CB_FAILURE_RATE` | `50` | Circuit-breaker trip threshold (%), count-based window of `RESILIENCE4J_OTEL_OAUTH2_CB_WINDOW_SIZE` (`10`) calls. |
| `RESILIENCE4J_OTEL_OAUTH2_CB_WAIT_OPEN` | `10s` | Time the breaker stays open before allowing a half-open trial. |

### Helm chart

| Value | Purpose |
|---|---|
| `otel.oauth2.enabled` | Sets `OTEL_EXPORTER_OTLP_OAUTH_ENABLED` in the ConfigMap. |
| `otel.oauth2.tokenUri` | Sets `OTEL_OAUTH2_TOKEN_URI`. |
| `otel.oauth2.clientId` | Sets `OTEL_OAUTH2_CLIENT_ID` (default `dpn-service-client`). |
| _(secret, not a values.yaml key)_ | `OTEL_OAUTH2_CLIENT_SECRET` is injected from the existing `dpn-keycloak-secrets` K8s Secret (`KC_SERVICE_CLIENT_SECRET` key) — the same Secret `dpn-federator-gateway` already reads for this client. No new Secret is provisioned. |

---

## Testing

| Class | Coverage |
|---|---|
| `OtelOAuth2TokenServiceImplTest` | Token fetch success/failure paths, missing/null `access_token`, malformed responses, exception passthrough (no double-wrapping), and `buildRestClient()`'s truststore-vs-JVM-default branching (blank location, valid PKCS12 truststore, invalid/missing truststore path). |
| `OtelTokenCacheServiceImplTest` | Cache hit, cache miss/refresh, forced refresh, eviction on failure, missing-cache fallback. |
| `CacheConfigTest` | `TOKEN_CACHE` round-trip; `OTEL_TOKEN_CACHE` retains a not-yet-expired entry and evicts one whose `TokenResponse.expiresIn` has already elapsed - verifies the custom `Expiry` policy actually works, not just that it's wired up. |
| `OtelOAuthExportConfigTest` | Smoke tests confirming both exporter customizer beans apply a header without throwing. |

No Spring-context integration test currently exercises the full chain
(`application.otel.oauth2.enabled=true` → bean conditional creation → exporter
customization → live token fetch) end-to-end; this was instead verified manually — see
[Local Verification](#local-verification) below.

---

## Local Verification

Confirmed working end-to-end in local testing: `OtelOAuth2TokenServiceImpl` fetches a
token from a local Keycloak, `OtelOAuthExportConfig` attaches it, and the OTel
Collector's `debug` exporter shows `certificate-manager`-sourced log records and spans
arriving successfully — proof the Bearer token was both sent and accepted (a rejected
token would have failed at the Collector's receiver before reaching its exporters).

Key points for reproducing this locally:

- The Keycloak-facing `RestClient` (unlike the Vault or Collector connections) has **no
  truststore configured by default** — a self-signed local Keycloak certificate will
  fail with `PKIX path building failed` unless `OTEL_OAUTH2_TRUSTSTORE_LOCATION`/
  `OTEL_OAUTH2_TRUSTSTORE_PASSWORD` are set to a truststore that trusts it.
- `OtelHeartbeatEmitter` fires a log export immediately on startup (and every
  `OTEL_HEARTBEAT_INTERVAL_SECONDS`, default 900s), so no manual action is needed to
  trigger a log export attempt.
- A trace export can be triggered via any inbound HTTP request, e.g.
  `GET /actuator/health` (the app has no application-level REST endpoints of its own).

---

© Crown Copyright 2026. This work has been developed by the National Digital Twin Programme and is legally attributed to the Department for Business and Trade (UK) as the governing entity.

Licensed under the Open Government Licence v3.0.
