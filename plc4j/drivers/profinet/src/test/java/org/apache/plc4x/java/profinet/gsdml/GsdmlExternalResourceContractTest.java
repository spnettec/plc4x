/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.plc4x.java.profinet.gsdml;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(5)
class GsdmlExternalResourceContractTest {
    private static ProfinetISO15745Profile parse(String xml) throws IOException {
        return ProfinetISO15745Profile.parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    private static HttpServer server(AtomicInteger requests) throws IOException {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            byte[] response = "<ISO15745Profile/>".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            try (var body = exchange.getResponseBody()) {
                body.write(response);
            }
        });
        server.start();
        return server;
    }

    @Test
    void externalDtdAndEntityDeclarationsRejectBeforeAnyHttpRequest() throws Exception {
        var requests = new AtomicInteger();
        var server = server(requests);
        try {
            String uri = "http://127.0.0.1:" + server.getAddress().getPort() + "/metadata";
            for (String declaration : List.of(
                    "<!DOCTYPE ISO15745Profile SYSTEM \"" + uri + "\">",
                    "<!DOCTYPE ISO15745Profile [<!ENTITY remote SYSTEM \"" + uri + "\">]>",
                    "<!DOCTYPE ISO15745Profile [<!ENTITY % remote SYSTEM \"" + uri + "\">%remote;]>")) {
                assertThrows(IOException.class, () -> parse(declaration + "<ISO15745Profile/>"));
            }
            assertEquals(0, requests.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void schemaAndXincludeMetadataDoNotFetchExternalResources() throws Exception {
        var requests = new AtomicInteger();
        var server = server(requests);
        try {
            String uri = "http://127.0.0.1:" + server.getAddress().getPort() + "/metadata";
            var profile = parse("<ISO15745Profile xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\""
                + " xmlns:xi=\"http://www.w3.org/2001/XInclude\" xsi:schemaLocation=\"urn:vendor " + uri + "\">"
                + "<ProfileHeader ProfileClassID=\"Device\"/><xi:include href=\"" + uri + "\"/>"
                + "</ISO15745Profile>");
            assertEquals("Device", profile.getProfileHeader().getProfileClassID());
            assertEquals(0, requests.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void pathParsingHonorsBomAndXmlDeclaredEncoding(@TempDir Path directory) throws IOException {
        var file = directory.resolve("vendor-utf16.xml");
        Files.writeString(file, "<?xml version=\"1.0\" encoding=\"UTF-16\"?>"
            + "<ISO15745Profile><ProfileHeader><ProfileIdentification>设备&amp;扩展</ProfileIdentification>"
            + "</ProfileHeader></ISO15745Profile>", StandardCharsets.UTF_16);
        assertEquals("设备&扩展", ProfinetISO15745Profile.parse(file).getProfileHeader().getProfileIdentification());
    }
}
