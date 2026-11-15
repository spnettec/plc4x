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

package org.apache.plc4x.java.ctrlx.readwrite.rest;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(20)
class CtrlXClientLifecycleContractTest {
    private static void answer(HttpExchange exchange, String response) throws IOException {
        byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (var body = exchange.getResponseBody()) { body.write(bytes); }
    }

    @Test
    void closingCancelsAnOwnedReadWithoutWaitingForTheDeviceToReply() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var readRequests = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            if (exchange.getRequestURI().getPath().endsWith("/auth/token")) {
                answer(exchange, "{\"access_token\":\"test-only-token\"}");
            } else {
                readRequests.incrementAndGet();
                entered.countDown();
                try { release.await(10, TimeUnit.SECONDS); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                answer(exchange, "{\"value\":[\"leaf\"]}");
            }
        });
        server.start();
        var http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        var reader = Executors.newSingleThreadExecutor();
        var closer = Executors.newSingleThreadExecutor();
        CtrlXRestClient client = null;
        try {
            client = CtrlXRestClient.login(http, "http://127.0.0.1:" + server.getAddress().getPort(), "test-user", "test-password");
            CtrlXRestClient owned = client;
            var reading = reader.submit(owned::getNodeNames);
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            var closing = closer.submit(owned::close);
            // The device deliberately has not replied. Closing the owning connection must not wait for it.
            closing.get(1, TimeUnit.SECONDS);
            assertEquals(1, release.getCount());
            var failure = assertThrows(ExecutionException.class, () -> reading.get(2, TimeUnit.SECONDS));
            assertInstanceOf(CtrlXRestException.class, failure.getCause());
            assertEquals(1, readRequests.get(), "shutdown does not redispatch the read");
        } finally {
            release.countDown();
            http.shutdownNow();
            if (client != null) client.close();
            reader.shutdownNow();
            closer.shutdownNow();
            server.stop(0);
        }
    }
}
