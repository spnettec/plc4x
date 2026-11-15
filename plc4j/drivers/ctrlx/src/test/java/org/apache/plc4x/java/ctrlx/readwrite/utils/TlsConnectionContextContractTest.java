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

import org.junit.jupiter.api.Test;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.X509ExtendedTrustManager;
import javax.net.ssl.X509TrustManager;
import java.net.Socket;
import java.security.AlgorithmConstraints;
import java.security.AlgorithmParameters;
import java.security.CryptoPrimitive;
import java.security.Key;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class TlsConnectionContextContractTest {
    private static final String VETO = "connection-policy-veto";

    private static X509Certificate[] chain() throws Exception {
        try (var input = TlsConnectionContextContractTest.class.getClassLoader()
                .getResourceAsStream("certs/webserver_cert.pem")) {
            assertNotNull(input);
            return new X509Certificate[]{(X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(input)};
        }
    }

    private static final class Constraints implements AlgorithmConstraints {
        @Override public boolean permits(Set<CryptoPrimitive> p, String algorithm, AlgorithmParameters parameters) { return false; }
        @Override public boolean permits(Set<CryptoPrimitive> p, Key key) { return false; }
        @Override public boolean permits(Set<CryptoPrimitive> p, String algorithm, Key key, AlgorithmParameters parameters) { return false; }
    }

    private static final class ConnectionPolicy extends X509ExtendedTrustManager {
        SSLEngine original;
        Socket socket;
        int contextCalls;
        // Accepting a chain without connection context must not bypass a connection-level veto.
        @Override public void checkServerTrusted(X509Certificate[] chain, String type) { }
        @Override public void checkClientTrusted(X509Certificate[] chain, String type) { }
        @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String type, SSLEngine engine) throws CertificateException {
            contextCalls++;
            assertNotNull(engine);
            assertSame(original.getSSLParameters().getAlgorithmConstraints(), engine.getSSLParameters().getAlgorithmConstraints());
            assertSame(original.getHandshakeSession(), engine.getHandshakeSession());
            assertSame(original.getSession(), engine.getSession());
            assertEquals(original.getPeerHost(), engine.getPeerHost());
            assertEquals(original.getPeerPort(), engine.getPeerPort());
            assertArrayEquals(original.getEnabledProtocols(), engine.getEnabledProtocols());
            assertArrayEquals(original.getSupportedProtocols(), engine.getSupportedProtocols());
            assertArrayEquals(original.getEnabledCipherSuites(), engine.getEnabledCipherSuites());
            assertArrayEquals(original.getSupportedCipherSuites(), engine.getSupportedCipherSuites());
            assertEquals(original.getUseClientMode(), engine.getUseClientMode());
            assertEquals(original.getNeedClientAuth(), engine.getNeedClientAuth());
            assertEquals(original.getWantClientAuth(), engine.getWantClientAuth());
            assertEquals(original.getEnableSessionCreation(), engine.getEnableSessionCreation());
            assertEquals(original.getHandshakeStatus(), engine.getHandshakeStatus());
            assertEquals(original.getApplicationProtocol(), engine.getApplicationProtocol());
            assertEquals(original.getHandshakeApplicationProtocol(), engine.getHandshakeApplicationProtocol());
            assertSame(original.getHandshakeApplicationProtocolSelector(), engine.getHandshakeApplicationProtocolSelector());
            String endpoint = engine.getSSLParameters().getEndpointIdentificationAlgorithm();
            assertTrue(endpoint == null || endpoint.isEmpty(), "only the endpoint identification is suppressed");
            throw new CertificateException(VETO);
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String type, SSLEngine engine) throws CertificateException {
            contextCalls++;
            assertSame(original, engine, "client checks keep the original context");
            throw new CertificateException(VETO);
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String type, Socket context) throws CertificateException {
            contextCalls++;
            assertSame(socket, context);
            throw new CertificateException(VETO);
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String type, Socket context) throws CertificateException {
            contextCalls++;
            assertSame(socket, context);
            throw new CertificateException(VETO);
        }
    }

    @Test
    void serverEngineRetainsConnectionPolicyAndSessionWhileOnlyHostnameIsSuppressed() throws Exception {
        var policy = new ConnectionPolicy();
        policy.original = SSLContext.getDefault().createSSLEngine("unit-test.invalid", 443);
        var parameters = policy.original.getSSLParameters();
        parameters.setEndpointIdentificationAlgorithm("HTTPS");
        parameters.setAlgorithmConstraints(new Constraints());
        policy.original.setSSLParameters(parameters);
        var manager = new NoHostnameCheckTrustManager(policy);
        var chain = chain();
        var failure = assertThrows(CertificateException.class,
            () -> manager.checkServerTrusted(chain, "RSA", policy.original));
        assertEquals(VETO, failure.getMessage());
        assertEquals(1, policy.contextCalls);
        assertEquals("HTTPS", policy.original.getSSLParameters().getEndpointIdentificationAlgorithm(),
            "checking trust must not mutate the active engine");
    }

    @Test
    void clientEnginePolicyCannotBeDowngradedToTheContextFreeOverload() throws Exception {
        var policy = new ConnectionPolicy();
        policy.original = SSLContext.getDefault().createSSLEngine();
        var manager = new NoHostnameCheckTrustManager(policy);
        var chain = chain();
        assertEquals(VETO, assertThrows(CertificateException.class,
            () -> manager.checkClientTrusted(chain, "RSA", policy.original)).getMessage());
        assertEquals(1, policy.contextCalls);
    }

    @Test
    void socketPoliciesRemainContextAwareForClientAndServerChecks() throws Exception {
        var policy = new ConnectionPolicy();
        try (var socket = new Socket()) {
            policy.socket = socket;
            var manager = new NoHostnameCheckTrustManager(policy);
            var chain = chain();
            assertThrows(CertificateException.class, () -> manager.checkServerTrusted(chain, "RSA", socket));
            assertThrows(CertificateException.class, () -> manager.checkClientTrusted(chain, "RSA", socket));
            assertEquals(2, policy.contextCalls);
        }
    }

    @Test
    void basicOnlyTrustManagersCannotSilentlyDiscardConnectionPolicy() throws Exception {
        X509TrustManager basic = new X509TrustManager() {
            @Override public void checkServerTrusted(X509Certificate[] chain, String type) throws CertificateException { throw new CertificateException(VETO); }
            @Override public void checkClientTrusted(X509Certificate[] chain, String type) throws CertificateException { throw new CertificateException(VETO); }
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        };
        var manager = new NoHostnameCheckTrustManager(basic);
        var chain = chain();
        assertTrue(assertThrows(CertificateException.class,
            () -> manager.checkClientTrusted(chain, "RSA", SSLContext.getDefault().createSSLEngine()))
            .getMessage().contains("X509ExtendedTrustManager"));
        try (var socket = new Socket()) {
            assertTrue(assertThrows(CertificateException.class,
                () -> manager.checkServerTrusted(chain, "RSA", socket)).getMessage().contains("X509ExtendedTrustManager"));
            assertTrue(assertThrows(CertificateException.class,
                () -> manager.checkClientTrusted(chain, "RSA", socket)).getMessage().contains("X509ExtendedTrustManager"));
        }
        assertEquals(VETO, assertThrows(CertificateException.class,
            () -> manager.checkServerTrusted(chain, "RSA", (SSLEngine) null)).getMessage());
        assertEquals(VETO, assertThrows(CertificateException.class,
            () -> manager.checkClientTrusted(chain, "RSA", (SSLEngine) null)).getMessage());
        assertEquals(VETO, assertThrows(CertificateException.class,
            () -> manager.checkServerTrusted(chain, "RSA", (Socket) null)).getMessage());
        assertEquals(VETO, assertThrows(CertificateException.class,
            () -> manager.checkClientTrusted(chain, "RSA", (Socket) null)).getMessage());
        assertTrue(assertThrows(CertificateException.class,
            () -> manager.checkServerTrusted(chain, "RSA", SSLContext.getDefault().createSSLEngine()))
            .getMessage().contains("X509ExtendedTrustManager"));
        assertEquals(VETO, assertThrows(CertificateException.class,
            () -> manager.checkServerTrusted(chain, "RSA")).getMessage());
    }
}
