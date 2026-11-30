// SPDX-License-Identifier: Apache-2.0
// © Crown Copyright 2026. This work has been developed by the National Digital Twin Programme
// and is legally attributed to the Department for Business and Trade (UK) as the governing entity.
package uk.gov.dbt.ndtp.federator.certificate.manager.config.logging;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ComponentNameResolverTest {

    @Test
    void dropsReplicaSetAndPodHashFromHostname() {
        assertEquals(
                "dpn-certificate-manager-2",
                ComponentNameResolver.resolve("dpn-certificate-manager-2-7d9f8b6c5d-xk2pq"));
    }

    @Test
    void fallsBackToServiceNameWhenHostnameUnusable() {
        assertEquals(ComponentNameResolver.SERVICE_NAME, ComponentNameResolver.resolve(null));
        assertEquals(ComponentNameResolver.SERVICE_NAME, ComponentNameResolver.resolve("  "));
        assertEquals(ComponentNameResolver.SERVICE_NAME, ComponentNameResolver.resolve("null"));
        assertEquals(ComponentNameResolver.SERVICE_NAME, ComponentNameResolver.resolve("my-laptop"));
        assertEquals(ComponentNameResolver.SERVICE_NAME, ComponentNameResolver.resolve("localhost"));
    }
}
