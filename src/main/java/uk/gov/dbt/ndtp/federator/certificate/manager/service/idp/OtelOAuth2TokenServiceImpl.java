/*
 * SPDX-License-Identifier: Apache-2.0
 * © Crown Copyright 2026. This work has been developed by the National Digital Twin Programme and is legally
 * attributed to the Department for Business and Trade (UK) as the governing entity.
 */

package uk.gov.dbt.ndtp.federator.certificate.manager.service.idp;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.security.KeyStore;
import java.util.Map;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.io.ApplicationResourceLoader;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import uk.gov.dbt.ndtp.federator.certificate.manager.exception.OAuth2TokenException;

/**
 * Fetches an OAuth2 access token for the {@code dpn-service-client} Keycloak client using a
 * plain client_credentials grant - no mTLS, matching how the sibling dpn-federator-gateway
 * repo already authenticates as this same client (its {@code redis.idp.mtls.enabled=false}).
 * This is a completely separate client/flow from {@link OAuth2TokenServiceImpl}, which
 * authenticates as the Management Node's {@code MANAGEMENT_NODE_CLIENT}.
 *
 * <p>Active only when {@code application.otel.oauth2.enabled=true} - see
 * {@code config.telemetry.OtelOAuthExportConfig} for how the resulting token is attached to
 * OTLP export.
 */
@Slf4j
@Service
@ConditionalOnProperty(name = "application.otel.oauth2.enabled", havingValue = "true")
public class OtelOAuth2TokenServiceImpl implements OtelOAuth2TokenService {
    public static final String GRANT_TYPE = "grant_type";
    public static final String CLIENT_CREDENTIALS = "client_credentials";
    public static final String CLIENT_ID = "client_id";
    public static final String CLIENT_SECRET = "client_secret";
    public static final String ACCESS_TOKEN = "access_token";
    public static final String EXPIRES_IN = "expires_in";

    private final String tokenUri;
    private final String clientId;
    private final String clientSecret;
    private final String truststoreLocation;
    private final String truststorePassword;

    /**
     * Resolves truststoreLocation the same way Spring Boot's own SSL bundles resolve their
     * {@code location} properties (e.g. {@code OTEL_TRUSTSTORE_LOCATION}): a bare absolute path
     * with no {@code classpath:}/{@code file:} prefix is treated as a filesystem path, not a
     * classpath resource. The generic, injected {@link ResourceLoader} (the application context
     * itself) does the opposite for bare paths, which silently breaks this property when reusing
     * the same unprefixed value as an existing truststore location.
     */
    private static final ResourceLoader RESOURCE_LOADER = new ApplicationResourceLoader();

    /**
     * Constructs the OtelOAuth2TokenServiceImpl.
     *
     * @param tokenUri the Keycloak token endpoint URI
     * @param clientId the OAuth2 client identifier (dpn-service-client)
     * @param clientSecret the OAuth2 client secret
     * @param truststoreLocation resource location (e.g. classpath:/file:/a bare absolute path) of
     *     a PKCS12 truststore to trust Keycloak's TLS certificate; blank means "use the JVM
     *     default trust store" (the previous behaviour), for environments where Keycloak's cert
     *     is already publicly trusted or otherwise present in cacerts
     * @param truststorePassword password for the truststore above
     */
    public OtelOAuth2TokenServiceImpl(
            @Value("${application.otel.oauth2.token-uri}") String tokenUri,
            @Value("${application.otel.oauth2.client-id}") String clientId,
            @Value("${application.otel.oauth2.client-secret}") String clientSecret,
            @Value("${application.otel.oauth2.truststore-location:}") String truststoreLocation,
            @Value("${application.otel.oauth2.truststore-password:}") String truststorePassword) {
        this.tokenUri = tokenUri;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.truststoreLocation = truststoreLocation;
        this.truststorePassword = truststorePassword;
    }

    /**
     * Requests a new OAuth2 access token using client credentials.
     *
     * @return a TokenResponse containing the access token and expiration time
     * @throws OAuth2TokenException if the token request fails or the response is invalid
     */
    @Retry(name = "otel-oauth2")
    @CircuitBreaker(name = "otel-oauth2")
    @Override
    public TokenResponse getAccessToken() {
        log.debug("Requesting OTEL OAuth2 token from {}", tokenUri);
        MultiValueMap<String, String> formData = new LinkedMultiValueMap<>();
        formData.add(GRANT_TYPE, CLIENT_CREDENTIALS);
        formData.add(CLIENT_ID, clientId);
        formData.add(CLIENT_SECRET, clientSecret);

        try {
            RestClient restClient = buildRestClient();
            Map<String, Object> response = restClient
                    .post()
                    .uri(tokenUri)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(formData)
                    .retrieve()
                    .body(new ParameterizedTypeReference<Map<String, Object>>() {});

            if (response != null && response.containsKey(ACCESS_TOKEN)) {
                String token = (String) response.get(ACCESS_TOKEN);
                long expiresIn = ((Number) response.getOrDefault(EXPIRES_IN, 0)).longValue();
                log.debug("Successfully retrieved OTEL OAuth2 access token, expires in {} seconds", expiresIn);
                return new TokenResponse(token, expiresIn);
            } else {
                log.error(
                        "OTEL OAuth2 token response did not contain access_token: {}",
                        response != null ? response.keySet() : "null");
                throw new OAuth2TokenException("Failed to retrieve access token. Missing access_token in response.");
            }
        } catch (OAuth2TokenException e) {
            throw e;
        } catch (Exception e) {
            log.error("Error retrieving OTEL OAuth2 token", e);
            throw new OAuth2TokenException("Error retrieving OTEL OAuth2 token", e);
        }
    }

    /**
     * Creates a plain (non-mTLS) {@link RestClient} for the client_credentials request. Trusts
     * Keycloak's TLS certificate via {@code truststoreLocation}/{@code truststorePassword} when
     * configured, otherwise falls back to the JVM default trust store.
     *
     * @return an instance of {@link RestClient}
     */
    protected RestClient buildRestClient() {
        if (truststoreLocation == null || truststoreLocation.isBlank()) {
            return RestClient.create();
        }
        HttpClient httpClient = HttpClient.newBuilder().sslContext(buildTruststoreSslContext()).build();
        return RestClient.builder().requestFactory(new JdkClientHttpRequestFactory(httpClient)).build();
    }

    /**
     * Builds a trust-only {@link SSLContext} from the configured truststore, so Keycloak's TLS
     * certificate does not need to already be present in the JVM's default cacerts.
     */
    private SSLContext buildTruststoreSslContext() {
        try {
            KeyStore trustStore = KeyStore.getInstance("PKCS12");
            Resource resource = RESOURCE_LOADER.getResource(truststoreLocation);
            try (InputStream inputStream = resource.getInputStream()) {
                trustStore.load(
                        inputStream, truststorePassword == null ? null : truststorePassword.toCharArray());
            }
            TrustManagerFactory trustManagerFactory =
                    TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trustManagerFactory.init(trustStore);
            SSLContext sslContext = SSLContext.getInstance("TLS");
            sslContext.init(null, trustManagerFactory.getTrustManagers(), null);
            return sslContext;
        } catch (Exception e) {
            throw new OAuth2TokenException(
                    "Failed to build SSL context from OTEL OAuth2 truststore: " + truststoreLocation, e);
        }
    }
}
