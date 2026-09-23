/*
 * SPDX-License-Identifier: Apache-2.0
 * © Crown Copyright 2026. This work has been developed by the National Digital Twin Programme and is legally
 * attributed to the Department for Business and Trade (UK) as the governing entity.
 */

package uk.gov.dbt.ndtp.federator.certificate.manager.config.telemetry;

import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.otlp.OtlpHttpSpanExporterBuilderCustomizer;
import org.springframework.boot.opentelemetry.autoconfigure.logging.otlp.OtlpHttpLogRecordExporterBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import uk.gov.dbt.ndtp.federator.certificate.manager.service.idp.OtelTokenCacheService;

/**
 * Attaches an {@code Authorization: Bearer <token>} header to OTLP export (traces and logs),
 * using the {@code dpn-service-client} OAuth2 token from {@link OtelTokenCacheService}.
 *
 * <p>Uses Spring Boot 4.1's own extension points for its native OTLP autoconfiguration -
 * {@link OtlpHttpSpanExporterBuilderCustomizer} and {@link OtlpHttpLogRecordExporterBuilderCustomizer}
 * - rather than building/replacing the exporters ourselves. Any bean of either type is picked
 * up automatically before the corresponding exporter is built (see
 * {@code OtlpTracingConfigurations.Exporters} / {@code OtlpLoggingConfigurations.Exporters}),
 * so the TLS/SSL-bundle configuration already applied to those exporters is preserved unchanged
 * - this only adds a header.
 *
 * <p>Active only when {@code application.otel.oauth2.enabled=true}. When false/unset, this
 * class (and the token-service beans it depends on) simply doesn't exist, so OTLP export
 * continues exactly as it does today - HTTPS, but unauthenticated.
 */
@Configuration
@ConditionalOnProperty(name = "application.otel.oauth2.enabled", havingValue = "true")
public class OtelOAuthExportConfig {

    private static final String AUTHORIZATION = "Authorization";

    @Bean
    public OtlpHttpSpanExporterBuilderCustomizer otelOAuthSpanExporterCustomizer(OtelTokenCacheService tokenCacheService) {
        return builder -> builder.setHeaders(() -> Map.of(AUTHORIZATION, "Bearer " + tokenCacheService.getToken()));
    }

    @Bean
    public OtlpHttpLogRecordExporterBuilderCustomizer otelOAuthLogExporterCustomizer(
            OtelTokenCacheService tokenCacheService) {
        return builder -> builder.setHeaders(() -> Map.of(AUTHORIZATION, "Bearer " + tokenCacheService.getToken()));
    }
}
