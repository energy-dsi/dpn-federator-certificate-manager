/*
 * SPDX-License-Identifier: Apache-2.0
 * © Crown Copyright 2026. This work has been developed by the National Digital Twin Programme and is legally
 * attributed to the Department for Business and Trade (UK) as the governing entity.
 */

package uk.gov.dbt.ndtp.federator.certificate.manager.service.idp;

import uk.gov.dbt.ndtp.federator.certificate.manager.exception.OAuth2TokenException;

/**
 * Contract for obtaining OAuth2 access tokens for the {@code dpn-service-client} Keycloak
 * client used to authenticate OTLP export to the OTel Collector. Deliberately separate from
 * {@link OAuth2TokenService}, which authenticates as a different client (the Management Node's
 * {@code MANAGEMENT_NODE_CLIENT}) for a different purpose.
 */
public interface OtelOAuth2TokenService {

    /**
     * Requests a new OAuth2 access token using the client_credentials grant.
     *
     * @return a {@link TokenResponse} containing the access token and its expiration time in seconds
     * @throws OAuth2TokenException if the token request fails or the response is invalid
     */
    TokenResponse getAccessToken();
}
