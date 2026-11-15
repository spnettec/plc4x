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

import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import javax.net.ssl.X509ExtendedTrustManager;
import javax.net.ssl.X509TrustManager;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.function.BiFunction;

/**
 * Suppresses only server endpoint identification on the JDK HTTP client's SSLEngine path.
 * The connection's constraints, negotiated algorithms and stapled status responses still
 * reach the extended trust manager. Client and socket callbacks retain their normal checks.
 */
final class NoHostnameCheckTrustManager extends X509ExtendedTrustManager {
    private final X509TrustManager delegate;

    NoHostnameCheckTrustManager(X509TrustManager delegate) {
        this.delegate = delegate;
    }

    @Override
    public void checkServerTrusted(X509Certificate[] chain, String type) throws CertificateException {
        delegate.checkServerTrusted(chain, type);
    }

    @Override
    public void checkServerTrusted(X509Certificate[] chain, String type, Socket socket) throws CertificateException {
        if (delegate instanceof X509ExtendedTrustManager extended) {
            extended.checkServerTrusted(chain, type, socket);
        } else {
            requireNoContext(socket);
            delegate.checkServerTrusted(chain, type);
        }
    }

    @Override
    public void checkServerTrusted(X509Certificate[] chain, String type, SSLEngine engine) throws CertificateException {
        if (delegate instanceof X509ExtendedTrustManager extended) {
            extended.checkServerTrusted(chain, type, engine == null ? null : new HostnameUncheckedEngine(engine));
        } else {
            requireNoContext(engine);
            delegate.checkServerTrusted(chain, type);
        }
    }

    @Override
    public void checkClientTrusted(X509Certificate[] chain, String type) throws CertificateException {
        delegate.checkClientTrusted(chain, type);
    }

    @Override
    public void checkClientTrusted(X509Certificate[] chain, String type, Socket socket) throws CertificateException {
        if (delegate instanceof X509ExtendedTrustManager extended) {
            extended.checkClientTrusted(chain, type, socket);
        } else {
            requireNoContext(socket);
            delegate.checkClientTrusted(chain, type);
        }
    }

    @Override
    public void checkClientTrusted(X509Certificate[] chain, String type, SSLEngine engine) throws CertificateException {
        if (delegate instanceof X509ExtendedTrustManager extended) {
            extended.checkClientTrusted(chain, type, engine);
        } else {
            requireNoContext(engine);
            delegate.checkClientTrusted(chain, type);
        }
    }

    private static void requireNoContext(Object context) throws CertificateException {
        if (context != null) {
            throw new CertificateException("Hostname override requires an X509ExtendedTrustManager to preserve connection policy");
        }
    }

    @Override
    public X509Certificate[] getAcceptedIssuers() {
        return delegate.getAcceptedIssuers();
    }

    /** A context view for trust evaluation; the active engine is never reconfigured. */
    private static final class HostnameUncheckedEngine extends SSLEngine {
        private final SSLEngine engine;

        HostnameUncheckedEngine(SSLEngine engine) {
            super(engine.getPeerHost(), engine.getPeerPort());
            this.engine = engine;
        }

        @Override
        public SSLParameters getSSLParameters() {
            SSLParameters parameters = engine.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm(null);
            return parameters;
        }

        @Override public String getPeerHost() { return engine.getPeerHost(); }
        @Override public int getPeerPort() { return engine.getPeerPort(); }
        @Override public SSLSession getHandshakeSession() { return engine.getHandshakeSession(); }
        @Override public SSLSession getSession() { return engine.getSession(); }
        @Override public String[] getSupportedCipherSuites() { return engine.getSupportedCipherSuites(); }
        @Override public String[] getEnabledCipherSuites() { return engine.getEnabledCipherSuites(); }
        @Override public void setEnabledCipherSuites(String[] suites) { engine.setEnabledCipherSuites(suites); }
        @Override public String[] getSupportedProtocols() { return engine.getSupportedProtocols(); }
        @Override public String[] getEnabledProtocols() { return engine.getEnabledProtocols(); }
        @Override public void setEnabledProtocols(String[] protocols) { engine.setEnabledProtocols(protocols); }
        @Override public void beginHandshake() throws SSLException { engine.beginHandshake(); }
        @Override public SSLEngineResult.HandshakeStatus getHandshakeStatus() { return engine.getHandshakeStatus(); }
        @Override public Runnable getDelegatedTask() { return engine.getDelegatedTask(); }
        @Override public void closeInbound() throws SSLException { engine.closeInbound(); }
        @Override public boolean isInboundDone() { return engine.isInboundDone(); }
        @Override public void closeOutbound() { engine.closeOutbound(); }
        @Override public boolean isOutboundDone() { return engine.isOutboundDone(); }
        @Override public void setUseClientMode(boolean value) { engine.setUseClientMode(value); }
        @Override public boolean getUseClientMode() { return engine.getUseClientMode(); }
        @Override public void setNeedClientAuth(boolean value) { engine.setNeedClientAuth(value); }
        @Override public boolean getNeedClientAuth() { return engine.getNeedClientAuth(); }
        @Override public void setWantClientAuth(boolean value) { engine.setWantClientAuth(value); }
        @Override public boolean getWantClientAuth() { return engine.getWantClientAuth(); }
        @Override public void setEnableSessionCreation(boolean value) { engine.setEnableSessionCreation(value); }
        @Override public boolean getEnableSessionCreation() { return engine.getEnableSessionCreation(); }
        @Override public void setSSLParameters(SSLParameters parameters) { engine.setSSLParameters(parameters); }
        @Override public String getApplicationProtocol() { return engine.getApplicationProtocol(); }
        @Override public String getHandshakeApplicationProtocol() { return engine.getHandshakeApplicationProtocol(); }
        @Override public void setHandshakeApplicationProtocolSelector(BiFunction<SSLEngine, List<String>, String> selector) {
            engine.setHandshakeApplicationProtocolSelector(selector);
        }
        @Override public BiFunction<SSLEngine, List<String>, String> getHandshakeApplicationProtocolSelector() {
            return engine.getHandshakeApplicationProtocolSelector();
        }
        @Override public SSLEngineResult wrap(ByteBuffer[] source, int offset, int length, ByteBuffer destination) throws SSLException {
            return engine.wrap(source, offset, length, destination);
        }
        @Override public SSLEngineResult unwrap(ByteBuffer source, ByteBuffer[] destination, int offset, int length) throws SSLException {
            return engine.unwrap(source, destination, offset, length);
        }
    }
}
