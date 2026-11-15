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

package org.apache.plc4x.java.utils.auditlog.impl;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.annotation.JsonValue;
import org.apache.plc4x.java.spi.config.annotations.Secret;
import org.apache.plc4x.java.utils.auditlog.api.AuditLogEventType;
import org.apache.plc4x.java.utils.auditlog.api.config.AuditLogConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class AuditLogPayloadContractTest {
    private static final String PRIVATE = "test-only-private-credential-sentinel";
    @TempDir Path directory;

    private String write(Object payload) throws Exception {
        var file = directory.resolve("audit.log");
        var config = new AuditLogConfiguration();
        config.auditLogFile = file.toString();
        var log = new AuditLogImpl(config, "payload-contract");
        try {
            log.write(AuditLogEventType.SYSTEM, "Payload", payload);
        } finally {
            log.close();
        }
        var lines = Files.readAllLines(file);
        assertEquals(1, lines.size());
        assertTrue(lines.get(0).contains("[SYSTEM] [payload-contract] Payload: "));
        return lines.get(0).split("Payload: ", 2)[1];
    }

    private JsonNode tree(Object payload) throws Exception {
        return JsonMapper.builder().build().readTree(write(payload));
    }

    public static class TransportFields {
        public int connectTimeout = 5000;
        public boolean verifySsl = true;
        public String pskIdentity = "diagnostic-identity";
        @Secret public String trustStorePassword = PRIVATE;
    }

    @Test
    void publicTransportFieldsRemainUsefulButSecretsNeverReachJson() throws Exception {
        var value = new TransportFields();
        String json = write(value);
        assertFalse(json.contains(PRIVATE));
        assertTrue(json.contains("5000"));
        assertTrue(json.contains("diagnostic-identity"));
        assertTrue(json.contains("verifySsl"));
        assertEquals(PRIVATE, value.trustStorePassword);
    }

    public static class SecretParent {
        @Secret protected String password = PRIVATE;
    }

    public static class RenamedSecret extends SecretParent {
        int secretReads;
        @JsonProperty("credentials")
        public String getPassword() {
            secretReads++;
            return password;
        }
        public String getEndpoint() {
            return "safe-endpoint";
        }
    }

    @Test
    void inheritedSecretGetterIsRedactedBeforeInvocationEvenWithAJsonAlias() throws Exception {
        var value = new RenamedSecret();
        var result = tree(value);
        assertEquals("<redacted>", result.get("credentials").stringValue());
        assertEquals(0, value.secretReads);
        assertEquals("safe-endpoint", result.get("endpoint").stringValue());
    }

    public static class DerivedSecret {
        int reads;
        @Secret
        public byte[] getPskKeyBytes() {
            reads++;
            return PRIVATE.getBytes(StandardCharsets.UTF_8);
        }
        public String getPskIdentity() {
            return "diagnostic-identity";
        }
    }

    @Test
    void markedDerivedBinaryAccessorsAreMaskedBeforeInvocation() throws Exception {
        var value = new DerivedSecret();
        var result = tree(value);
        assertEquals("<redacted>", result.get("pskKeyBytes").stringValue());
        assertEquals(0, value.reads);
        assertEquals("diagnostic-identity", result.get("pskIdentity").stringValue());
    }

    public static class SecretValue {
        @Secret private String password = PRIVATE;
        int reads;
        @JsonValue
        public String getEncodedSecret() {
            reads++;
            return password;
        }
    }

    @Test
    void scalarProjectionOfASecretBearingBeanIsMaskedWithoutReadingTheAccessor() throws Exception {
        var value = new SecretValue();
        assertEquals("<redacted>", tree(value).stringValue());
        assertEquals(0, value.reads);
    }

    public static class MarkedValue {
        int reads;
        @Secret @JsonValue
        public String value() {
            reads++;
            return PRIVATE;
        }
    }

    @Test
    void markedScalarAccessorIsMaskedEvenWithoutASecretField() throws Exception {
        var value = new MarkedValue();
        assertEquals("<redacted>", tree(value).stringValue());
        assertEquals(0, value.reads);
    }

    @JsonFormat(shape = JsonFormat.Shape.ARRAY)
    @JsonPropertyOrder({"endpoint", "password"})
    public static class ArraySecret extends SecretParent {
        int reads;
        public String getEndpoint() {
            return "plc.example";
        }
        public String getPassword() {
            reads++;
            return password;
        }
    }

    @Test
    void redactionPreservesAnnotatedArrayPositionsWithoutInvokingTheSecretGetter() throws Exception {
        var value = new ArraySecret();
        var result = tree(value);
        assertEquals(2, result.size());
        assertEquals("plc.example", result.get(0).stringValue());
        assertEquals("<redacted>", result.get(1).stringValue());
        assertEquals(0, value.reads);
    }

    public static class AnnotatedBean {
        @JsonIgnore public String ignored = "ignored-marker";
        @JsonProperty("endpoint")
        public String getHost() {
            return "plc.example";
        }
    }

    public static class AsValue {
        @JsonValue
        public String value() {
            return "scalar-value";
        }
    }

    @Test
    void legacyJacksonAnnotationsAndNonSecretScalarValuesRemain() throws Exception {
        var result = tree(Map.of("bean", new AnnotatedBean(), "value", new AsValue()));
        assertEquals("plc.example", result.get("bean").get("endpoint").stringValue());
        assertFalse(result.get("bean").has("ignored"));
        assertEquals("scalar-value", result.get("value").stringValue());
    }

    @Test
    void exactNumbersBinaryTimeAndNestedRecordsRemainData() throws Exception {
        record Packet(BigInteger integer, BigDecimal decimal, byte[] bytes, Instant time, UUID id) { }
        var data = new Packet(new BigInteger("123456789012345678901234567890"),
            new BigDecimal("1.123456789012345678901234567890"), new byte[]{1, 2, 3},
            Instant.EPOCH, UUID.fromString("12345678-1234-4123-8123-123456789abc"));
        String json = write(List.of(data));
        assertTrue(json.contains(data.integer().toString()));
        assertTrue(json.contains(data.decimal().toString()));
        assertTrue(json.contains("AQID"));
        assertTrue(json.contains(data.id().toString()));
        assertEquals(Instant.EPOCH.toString(), JsonMapper.builder().build().readTree(json).get(0).get("time").stringValue());
    }

    public static class ThrowingBean {
        public String getData() {
            throw new IllegalStateException(PRIVATE);
        }
        @Override
        public String toString() {
            return PRIVATE;
        }
    }

    @Test
    void failedGettersNeverFallBackToArbitraryToStringOrExceptionPayload() throws Exception {
        String json = write(new ThrowingBean());
        assertFalse(json.contains(PRIVATE));
        assertEquals("<serialization-failed>", JsonMapper.builder().build().readTree(json).stringValue());
    }

    @Test
    void cyclesKeepAValidFailureEntryWithoutReenteringTheObject() throws Exception {
        var value = new LinkedHashMap<String, Object>();
        value.put("self", value);
        assertEquals("<serialization-failed>", tree(value).stringValue());
    }
}
