/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

package org.apache.plc4x.java.ctrlx.readwrite.utils;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.apache.plc4x.java.api.exceptions.PlcConnectionException;
import org.apache.plc4x.java.ctrlx.readwrite.configuration.CtrlXConfiguration;
import org.apache.plc4x.java.ctrlx.readwrite.rest.CtrlXRestClient;
import org.apache.plc4x.java.ctrlx.readwrite.rest.CtrlXRestException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import javax.net.ssl.*;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(30)
class CtrlXHttpsTrustContractTest {
    private static final char[] STORE_PASSWORD = "test-only-store-password".toCharArray();
    private static Material wrongName;
    private static Material otherKey;
    private static Material correctName;

    private record Material(KeyStore keys, Path certificate) { }

    @BeforeAll
    static void createTestCertificates() throws Exception {
        Files.createDirectories(Path.of("target"));
        Path directory = Files.createTempDirectory(Path.of("target"), "ctrlx-https-contract-");
        // Test-only keys stay under this private build's target for review. No real CA or device is used.
        wrongName = generate(directory, "wrong-name", "dns:other-device.invalid");
        otherKey = generate(directory, "other-key", "dns:other-device.invalid");
        correctName = generate(directory, "correct-name", "ip:127.0.0.1");
        Files.writeString(directory.resolve("fixture-scope.txt"),
            "Fresh test-only keys;local loopback HTTPS;no actual device/CA/credentials.\n");
    }

    private static Material generate(Path directory, String name, String san) throws Exception {
        Path store = directory.resolve(name + ".p12");
        Path keytool = Path.of(System.getProperty("java.home"), "bin", "keytool");
        var command = List.of(keytool.toString(), "-genkeypair", "-noprompt", "-alias", "server",
            "-keyalg", "RSA", "-keysize", "2048", "-sigalg", "SHA256withRSA", "-validity", "2",
            "-dname", "CN=other-device.invalid", "-ext", "SAN=" + san,
            "-ext", "EKU=serverAuth", "-ext", "KU=digitalSignature,keyEncipherment",
            "-storetype", "PKCS12", "-keystore", store.toString(),
            "-storepass", new String(STORE_PASSWORD), "-keypass", new String(STORE_PASSWORD));
        var process = new ProcessBuilder(command).redirectErrorStream(true)
            .redirectOutput(directory.resolve(name + "-keytool.log").toFile()).start();
        if (!process.waitFor(20, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            fail("Test certificate generation timed out");
        }
        assertEquals(0, process.exitValue());
        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(store)) { keys.load(input, STORE_PASSWORD); }
        String pem = "-----BEGIN CERTIFICATE-----\n"
            + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(keys.getCertificate("server").getEncoded())
            + "\n-----END CERTIFICATE-----\n";
        Path certificate = directory.resolve(name + ".pem");
        Files.writeString(certificate, pem);
        return new Material(keys, certificate);
    }

    private static final class Device implements AutoCloseable {
        final HttpsServer server;
        final AtomicInteger httpRequests = new AtomicInteger();
        volatile String version;

        Device(Material material) throws Exception {
            KeyManagerFactory keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            keyManagers.init(material.keys(), STORE_PASSWORD);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(keyManagers.getKeyManagers(), null, null);
            server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setHttpsConfigurator(new HttpsConfigurator(context));
            server.createContext("/", exchange -> {
                httpRequests.incrementAndGet();
                version = exchange.getProtocol();
                String answer = exchange.getRequestURI().getPath().endsWith("/auth/token")
                    ? "{\"access_token\":\"test-only-token\"}" : "{\"value\":[\"leaf\"]}";
                exchange.getRequestBody().readAllBytes();
                byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                try (var output = exchange.getResponseBody()) { output.write(bytes); }
            });
            server.start();
        }

        String url() { return "https://127.0.0.1:" + server.getAddress().getPort(); }
        @Override public void close() { server.stop(0); }
    }

    private static CtrlXConfiguration configuration(Material pin, boolean ignoreName) {
        var configuration = new CtrlXConfiguration();
        configuration.serverCertificateFile = pin.certificate().toAbsolutePath().toString();
        configuration.ignoreCommonName = ignoreName;
        return configuration;
    }

    @Test
    void pinnedButWrongHostnameRejectsBeforeCredentialsReachHttp() throws Exception {
        try (var device = new Device(wrongName)) {
            assertThrows(PlcConnectionException.class,
                () -> ApiClientFactory.getApiClient(device.url(), "test-user", "test-password", configuration(wrongName, false)));
            assertEquals(0, device.httpRequests.get());
        }
    }

    @Test
    void explicitNameOverrideKeepsThePinAndUsesHttp11() throws Exception {
        try (var device = new Device(wrongName);
             var client = ApiClientFactory.getApiClient(device.url(), "test-user", "test-password", configuration(wrongName, true))) {
            assertEquals(List.of("leaf"), client.getNodeNames());
            assertEquals("HTTP/1.1", device.version);
            assertEquals(2, device.httpRequests.get());
        }
    }

    @Test
    void nameOverrideNeverAcceptsAnotherKeyWithTheSameName() throws Exception {
        try (var device = new Device(otherKey)) {
            assertThrows(PlcConnectionException.class,
                () -> ApiClientFactory.getApiClient(device.url(), "test-user", "test-password", configuration(wrongName, true)));
            assertEquals(0, device.httpRequests.get());
        }
    }

    @Test
    void normalPinnedMatchingCertificateWorksWithoutAnyOverride() throws Exception {
        try (var device = new Device(correctName);
             var client = ApiClientFactory.getApiClient(device.url(), "test-user", "test-password", configuration(correctName, false))) {
            assertEquals(List.of("leaf"), client.getNodeNames());
            assertEquals("HTTP/1.1", device.version);
        }
    }

    @Test
    void missingLoginCredentialsFailBeforeHttpAndRemainAConnectionError() throws Exception {
        try (var device = new Device(wrongName)) {
            assertThrows(PlcConnectionException.class,
                () -> ApiClientFactory.getApiClient(device.url(), null, "test-password", configuration(wrongName, true)));
            assertThrows(PlcConnectionException.class,
                () -> ApiClientFactory.getApiClient(device.url(), "test-user", null, configuration(wrongName, true)));
            assertEquals(0, device.httpRequests.get());
        }
    }

    private static final class VetoAfterChainValidation extends X509ExtendedTrustManager {
        final X509ExtendedTrustManager delegate;
        final AtomicInteger engineChecks = new AtomicInteger();
        VetoAfterChainValidation(X509ExtendedTrustManager delegate) { this.delegate = delegate; }
        @Override public X509Certificate[] getAcceptedIssuers() { return delegate.getAcceptedIssuers(); }
        @Override public void checkServerTrusted(X509Certificate[] chain, String type) throws CertificateException {
            delegate.checkServerTrusted(chain, type);
        }
        @Override public void checkClientTrusted(X509Certificate[] chain, String type) throws CertificateException {
            delegate.checkClientTrusted(chain, type);
        }
        @Override public void checkServerTrusted(X509Certificate[] chain, String type, Socket socket) throws CertificateException {
            delegate.checkServerTrusted(chain, type, socket);
        }
        @Override public void checkClientTrusted(X509Certificate[] chain, String type, Socket socket) throws CertificateException {
            delegate.checkClientTrusted(chain, type, socket);
        }
        @Override public void checkClientTrusted(X509Certificate[] chain, String type, SSLEngine engine) throws CertificateException {
            delegate.checkClientTrusted(chain, type, engine);
        }
        @Override public void checkServerTrusted(X509Certificate[] chain, String type, SSLEngine engine) throws CertificateException {
            engineChecks.incrementAndGet();
            assertNotNull(engine.getHandshakeSession(), "actual handshake context reaches policy");
            delegate.checkServerTrusted(chain, type, engine);
            throw new CertificateException("test-only-connection-policy-veto");
        }
    }

    @Test
    void anExtendedConnectionVetoStillBlocksAnOtherwisePinnedHttpsConnection() throws Exception {
        KeyStore trust = KeyStore.getInstance(KeyStore.getDefaultType());
        trust.load(null, null);
        trust.setCertificateEntry("server", wrongName.keys().getCertificate("server"));
        TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(trust);
        var delegate = assertInstanceOf(X509ExtendedTrustManager.class, factory.getTrustManagers()[0]);
        var policy = new VetoAfterChainValidation(delegate);
        SSLContext ssl = SSLContext.getInstance("TLS");
        ssl.init(null, ApiClientFactory.withoutHostnameCheck(new TrustManager[]{policy}), null);
        try (var device = new Device(wrongName);
             var http = HttpClient.newBuilder().sslContext(ssl).connectTimeout(Duration.ofSeconds(3))
                 .version(HttpClient.Version.HTTP_1_1).build()) {
            assertThrows(CtrlXRestException.class,
                () -> CtrlXRestClient.login(http, device.url(), "test-user", "test-password"));
            assertTrue(policy.engineChecks.get() > 0);
            assertEquals(0, device.httpRequests.get(), "credentials never reach HTTP after policy rejection");
        }
    }
}
