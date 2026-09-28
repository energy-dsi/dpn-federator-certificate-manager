/*
 * SPDX-License-Identifier: Apache-2.0
 * © Crown Copyright 2026. This work has been developed by the National Digital Twin Programme and is legally
 * attributed to the Department for Business and Trade (UK) as the governing entity.
 */

package uk.gov.dbt.ndtp.federator.certificate.manager.config.telemetry;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.opentelemetry.exporter.otlp.http.logs.OtlpHttpLogRecordExporter;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import org.junit.jupiter.api.Test;
import org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.otlp.OtlpHttpSpanExporterBuilderCustomizer;
import org.springframework.boot.opentelemetry.autoconfigure.logging.otlp.OtlpHttpLogRecordExporterBuilderCustomizer;
import uk.gov.dbt.ndtp.federator.certificate.manager.service.idp.OtelTokenCacheService;

/**
 * Unit tests for OtelOAuthExportConfig. Since Spring Boot's OTLP autoconfiguration doesn't
 * expose the configured headers supplier for inspection, these are smoke tests confirming the
 * customizer beans apply {@code setHeaders(...)} to real exporter builders without throwing,
 * mirroring the equivalent test style in the sibling dpn-federator-gateway repo's
 * OtlpOAuthSupportTest.
 */
class OtelOAuthExportConfigTest {

    private final OtelOAuthExportConfig config = new OtelOAuthExportConfig();

    @Test
    void spanExporterCustomizer_appliesHeadersSupplier_withoutThrowing() {
        OtelTokenCacheService tokenCacheService = mock(OtelTokenCacheService.class);
        when(tokenCacheService.getToken()).thenReturn("test-token");

        OtlpHttpSpanExporterBuilderCustomizer customizer = config.otelOAuthSpanExporterCustomizer(tokenCacheService);

        assertDoesNotThrow(() -> customizer.customize(OtlpHttpSpanExporter.builder()));
    }

    @Test
    void logExporterCustomizer_appliesHeadersSupplier_withoutThrowing() {
        OtelTokenCacheService tokenCacheService = mock(OtelTokenCacheService.class);
        when(tokenCacheService.getToken()).thenReturn("test-token");

        OtlpHttpLogRecordExporterBuilderCustomizer customizer =
                config.otelOAuthLogExporterCustomizer(tokenCacheService);

        assertDoesNotThrow(() -> customizer.customize(OtlpHttpLogRecordExporter.builder()));
    }
}
