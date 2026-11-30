// SPDX-License-Identifier: Apache-2.0
// © Crown Copyright 2026. This work has been developed by the National Digital Twin Programme
// and is legally attributed to the Department for Business and Trade (UK) as the governing entity.
package uk.gov.dbt.ndtp.federator.certificate.manager.config.logging;

import java.util.Arrays;

/**
 * Resolves the "component.name" shown in Log Analytics (console prefix) and stamped on exported OTLP
 * records (shown as log.component in OpenSearch), so both systems agree on one identifier.
 *
 * <p>It is the fixed part of the pod's HOSTNAME: Kubernetes names a Deployment-managed pod
 * "&lt;deployment&gt;-&lt;replicaset-hash&gt;-&lt;pod-hash&gt;", so dropping the last two
 * hyphen-separated segments leaves the stable Deployment name. Falls back to {@link #SERVICE_NAME}
 * when HOSTNAME is unset or not Kubernetes-shaped (local runs, tests).
 */
public final class ComponentNameResolver {

    public static final String SERVICE_NAME = "dpn-federator-certificate-manager";

    private static final String COMPONENT_NAME = resolve(System.getenv("HOSTNAME"));

    private ComponentNameResolver() {}

    public static String componentName() {
        return COMPONENT_NAME;
    }

    static String resolve(String hostname) {
        if (hostname == null || hostname.isBlank() || "null".equalsIgnoreCase(hostname.trim())) {
            return SERVICE_NAME;
        }
        String[] segments = hostname.trim().split("-");
        if (segments.length <= 2) {
            return SERVICE_NAME;
        }
        return String.join("-", Arrays.copyOfRange(segments, 0, segments.length - 2));
    }
}
