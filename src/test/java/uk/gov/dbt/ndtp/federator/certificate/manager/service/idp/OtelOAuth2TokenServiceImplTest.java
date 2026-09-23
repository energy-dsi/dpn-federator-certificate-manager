/*
 * SPDX-License-Identifier: Apache-2.0
 * © Crown Copyright 2026. This work has been developed by the National Digital Twin Programme and is legally
 * attributed to the Department for Business and Trade (UK) as the governing entity.
 */

package uk.gov.dbt.ndtp.federator.certificate.manager.service.idp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.math.BigInteger;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.X509v3CertificateBuilder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.ContentSigner;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import uk.gov.dbt.ndtp.federator.certificate.manager.exception.OAuth2TokenException;

@ExtendWith(MockitoExtension.class)
class OtelOAuth2TokenServiceImplTest {

    @Test
    void getAccessToken_returnsTokenResponse() {
        RestClient restClient = mock(RestClient.class, RETURNS_DEEP_STUBS);

        Map<String, Object> payload = new HashMap<>();
        payload.put("access_token", "otel-token");
        payload.put("expires_in", 900);

        when(restClient
                .post()
                .uri(anyString())
                .contentType(any(MediaType.class))
                .body(any(MultiValueMap.class))
                .retrieve()
                .body(any(ParameterizedTypeReference.class)))
                .thenReturn(payload);

        OtelOAuth2TokenServiceImpl service =
                new OtelOAuth2TokenServiceImpl(
                        "https://example/token", "dpn-service-client", "secret", "", "");
        service = spy(service);
        doReturn(restClient).when(service).buildRestClient();

        TokenResponse response = service.getAccessToken();

        assertEquals("otel-token", response.getAccessToken());
        assertEquals(900, response.getExpiresIn());
    }

    @Test
    void getAccessToken_throwsExceptionWhenAccessTokenMissing() {
        RestClient restClient = mock(RestClient.class, RETURNS_DEEP_STUBS);

        when(restClient
                .post()
                .uri(anyString())
                .contentType(any(MediaType.class))
                .body(any(MultiValueMap.class))
                .retrieve()
                .body(any(ParameterizedTypeReference.class)))
                .thenReturn(Collections.emptyMap());

        OtelOAuth2TokenServiceImpl service =
                new OtelOAuth2TokenServiceImpl(
                        "https://example/token", "dpn-service-client", "secret", "", "");
        service = spy(service);
        doReturn(restClient).when(service).buildRestClient();

        assertThrows(OAuth2TokenException.class, service::getAccessToken);
    }

    @Test
    void getAccessToken_throwsExceptionWhenResponseIsNull() {
        RestClient restClient = mock(RestClient.class, RETURNS_DEEP_STUBS);

        when(restClient
                .post()
                .uri(anyString())
                .contentType(any(MediaType.class))
                .body(any(MultiValueMap.class))
                .retrieve()
                .body(any(ParameterizedTypeReference.class)))
                .thenReturn(null);

        OtelOAuth2TokenServiceImpl service =
                new OtelOAuth2TokenServiceImpl(
                        "https://example/token", "dpn-service-client", "secret", "", "");
        service = spy(service);
        doReturn(restClient).when(service).buildRestClient();

        assertThrows(OAuth2TokenException.class, service::getAccessToken);
    }

    @Test
    void getAccessToken_throwsExceptionWhenRestClientFails() {
        RestClient restClient = mock(RestClient.class, RETURNS_DEEP_STUBS);

        when(restClient
                .post()
                .uri(anyString())
                .contentType(any(MediaType.class))
                .body(any(MultiValueMap.class))
                .retrieve()
                .body(any(ParameterizedTypeReference.class)))
                .thenThrow(new RuntimeException("Network error"));

        OtelOAuth2TokenServiceImpl service =
                new OtelOAuth2TokenServiceImpl(
                        "https://example/token", "dpn-service-client", "secret", "", "");
        service = spy(service);
        doReturn(restClient).when(service).buildRestClient();

        assertThrows(OAuth2TokenException.class, service::getAccessToken);
    }

    @Test
    void getAccessToken_sendsCorrectFormFields() {
        Map<String, Object> payload = new HashMap<>();
        payload.put("access_token", "tok");
        payload.put("expires_in", 60);

        OtelOAuth2TokenServiceImpl service =
                new OtelOAuth2TokenServiceImpl(
                        "https://example/token",
                        "dpn-service-client",
                        "my-secret",
                        "",
                        "");
        service = spy(service);

        org.mockito.ArgumentCaptor<MultiValueMap<String, String>> bodyCaptor =
                org.mockito.ArgumentCaptor.forClass(MultiValueMap.class);

        RestClient capturingRestClient = mock(RestClient.class, RETURNS_DEEP_STUBS);
        when(capturingRestClient
                .post()
                .uri(anyString())
                .contentType(any(MediaType.class))
                .body(bodyCaptor.capture())
                .retrieve()
                .body(any(ParameterizedTypeReference.class)))
                .thenReturn(payload);

        doReturn(capturingRestClient).when(service).buildRestClient();

        service.getAccessToken();

        MultiValueMap<String, String> form = bodyCaptor.getValue();
        assertEquals("client_credentials", form.getFirst("grant_type"));
        assertEquals("dpn-service-client", form.getFirst("client_id"));
        assertEquals("my-secret", form.getFirst("client_secret"));
    }

    @Test
    void getAccessToken_defaultsExpiresInToZero_whenAbsentFromResponse() {
        RestClient restClient = mock(RestClient.class, RETURNS_DEEP_STUBS);

        Map<String, Object> payload = new HashMap<>();
        payload.put("access_token", "no-expiry-token");
        // expires_in deliberately absent

        when(restClient
                .post()
                .uri(anyString())
                .contentType(any(MediaType.class))
                .body(any(MultiValueMap.class))
                .retrieve()
                .body(any(ParameterizedTypeReference.class)))
                .thenReturn(payload);

        OtelOAuth2TokenServiceImpl service =
                new OtelOAuth2TokenServiceImpl(
                        "https://example/token", "dpn-service-client", "secret", "", "");
        service = spy(service);
        doReturn(restClient).when(service).buildRestClient();

        TokenResponse response = service.getAccessToken();

        assertEquals("no-expiry-token", response.getAccessToken());
        assertEquals(0L, response.getExpiresIn());
    }

    @Test
    void getAccessToken_rethrowsOAuth2TokenException_withoutDoubleWrapping() {
        RestClient restClient = mock(RestClient.class, RETURNS_DEEP_STUBS);

        OAuth2TokenException original = new OAuth2TokenException("upstream error");

        when(restClient
                .post()
                .uri(anyString())
                .contentType(any(MediaType.class))
                .body(any(MultiValueMap.class))
                .retrieve()
                .body(any(ParameterizedTypeReference.class)))
                .thenThrow(original);

        OtelOAuth2TokenServiceImpl service =
                new OtelOAuth2TokenServiceImpl(
                        "https://example/token", "dpn-service-client", "secret", "", "");
        service = spy(service);
        doReturn(restClient).when(service).buildRestClient();

        OAuth2TokenException ex = assertThrows(OAuth2TokenException.class, service::getAccessToken);
        assertSame(original, ex);
    }

    @Test
    void buildRestClient_returnsRestClient_whenTruststoreLocationBlank() {
        OtelOAuth2TokenServiceImpl service = new OtelOAuth2TokenServiceImpl(
                "https://example/token", "dpn-service-client", "secret", "", "");

        assertNotNull(service.buildRestClient());
    }

    @Test
    void buildRestClient_buildsSuccessfully_whenTruststoreConfigured(@TempDir Path tempDir) throws Exception {
        Path truststorePath = tempDir.resolve("truststore.p12");
        writeSelfSignedTruststore(truststorePath, "changeit");

        OtelOAuth2TokenServiceImpl service = new OtelOAuth2TokenServiceImpl(
                "https://example/token",
                "dpn-service-client",
                "secret",
                "file:" + truststorePath,
                "changeit");

        assertNotNull(service.buildRestClient());
    }

    @Test
    void buildRestClient_buildsSuccessfully_whenTruststoreLocationIsBareAbsolutePath(@TempDir Path tempDir)
            throws Exception {
        Path truststorePath = tempDir.resolve("truststore.p12");
        writeSelfSignedTruststore(truststorePath, "changeit");

        // No "file:"/"classpath:" prefix - matches how existing OTEL_TRUSTSTORE_LOCATION values
        // (e.g. "/app/truststore/truststore.jks") are configured in the Helm chart. Must resolve
        // as a filesystem path, not a classpath lookup.
        OtelOAuth2TokenServiceImpl service = new OtelOAuth2TokenServiceImpl(
                "https://example/token", "dpn-service-client", "secret", truststorePath.toString(), "changeit");

        assertNotNull(service.buildRestClient());
    }

    @Test
    void buildRestClient_throwsOAuth2TokenException_whenTruststoreLocationInvalid() {
        OtelOAuth2TokenServiceImpl service = new OtelOAuth2TokenServiceImpl(
                "https://example/token",
                "dpn-service-client",
                "secret",
                "file:/does/not/exist-truststore.p12",
                "changeit");

        assertThrows(OAuth2TokenException.class, service::buildRestClient);
    }

    private void writeSelfSignedTruststore(Path path, String password) throws Exception {
        KeyPairGenerator keyPairGenerator = KeyPairGenerator.getInstance("RSA");
        keyPairGenerator.initialize(2048);
        KeyPair keyPair = keyPairGenerator.generateKeyPair();

        X500Name name = new X500Name("CN=test-ca");
        long now = System.currentTimeMillis();
        ContentSigner signer = new JcaContentSignerBuilder("SHA256withRSA").build(keyPair.getPrivate());
        X509v3CertificateBuilder builder = new JcaX509v3CertificateBuilder(
                name,
                BigInteger.valueOf(now),
                new Date(now),
                new Date(now + 1_000_000),
                name,
                keyPair.getPublic());
        X509Certificate certificate = new JcaX509CertificateConverter().getCertificate(builder.build(signer));

        KeyStore trustStore = KeyStore.getInstance("PKCS12");
        trustStore.load(null, null);
        trustStore.setCertificateEntry("test-ca", certificate);
        try (var outputStream = java.nio.file.Files.newOutputStream(path)) {
            trustStore.store(outputStream, password.toCharArray());
        }
    }
}
