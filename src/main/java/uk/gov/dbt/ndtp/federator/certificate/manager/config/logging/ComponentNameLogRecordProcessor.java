// SPDX-License-Identifier: Apache-2.0
// © Crown Copyright 2026. This work has been developed by the National Digital Twin Programme
// and is legally attributed to the Department for Business and Trade (UK) as the governing entity.
package uk.gov.dbt.ndtp.federator.certificate.manager.config.logging;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.logs.LogRecordProcessor;
import io.opentelemetry.sdk.logs.ReadWriteLogRecord;
import org.springframework.stereotype.Component;

/**
 * Stamps "component.name" (the {@link ComponentNameResolver} value) onto every exported log record,
 * so Data Prepper's component.name -> log.component mapping gives OpenSearch the same value Log
 * Analytics shows as component.name. Spring Boot's OpenTelemetry logging autoconfiguration
 * registers any {@link LogRecordProcessor} bean on the SDK logger provider.
 */
@Component
public class ComponentNameLogRecordProcessor implements LogRecordProcessor {

    private static final AttributeKey<String> COMPONENT_NAME = AttributeKey.stringKey("component.name");

    @Override
    public void onEmit(Context context, ReadWriteLogRecord logRecord) {
        logRecord.setAttribute(COMPONENT_NAME, ComponentNameResolver.componentName());
    }
}
