// SPDX-License-Identifier: Apache-2.0
// © Crown Copyright 2026. This work has been developed by the National Digital Twin Programme
// and is legally attributed to the Department for Business and Trade (UK) as the governing entity.
package uk.gov.dbt.ndtp.federator.certificate.manager.config.logging;

import ch.qos.logback.classic.pattern.ClassicConverter;
import ch.qos.logback.classic.spi.ILoggingEvent;

/** Logback {@code %component} conversion word: renders {@link ComponentNameResolver#componentName()}. */
public final class ComponentConverter extends ClassicConverter {

    @Override
    public String convert(ILoggingEvent event) {
        return ComponentNameResolver.componentName();
    }
}
