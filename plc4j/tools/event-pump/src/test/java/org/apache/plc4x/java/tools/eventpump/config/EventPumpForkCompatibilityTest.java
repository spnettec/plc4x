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

package org.apache.plc4x.java.tools.eventpump.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class EventPumpForkCompatibilityTest {
    private static final String CONFIG = """
        {"connections":[{"id":"device-A","url":"mock://device?x=1&y=2"}],
         "batches":[{"id":"batch-A","connectionId":"device-A","fetchTimeoutMs":9223372036854775807,
          "tags":{"温度":"%DB1:REAL"},"trigger":{"type":"timer","intervalMillis":250}}]}
        """;
    @TempDir Path directory;

    private static ByteArrayInputStream stream(String value) {
        return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8));
    }

    private static void assertConfiguration(EventPumpConfiguration config) {
        assertEquals("device-A", config.getConnections().get(0).getId());
        assertEquals("mock://device?x=1&y=2", config.getConnections().get(0).getUrl());
        var batch = config.getBatches().get(0);
        assertEquals(Long.MAX_VALUE, batch.getFetchTimeoutMs());
        assertEquals("%DB1:REAL", batch.getTags().get("温度").getAddress());
        assertEquals(250L, batch.getTrigger().getIntervalMillis());
    }

    @Test
    void oldJsonEncodingsRemainReadableFromBothStreamsAndFiles() throws IOException {
        record Encoding(String charset, byte[] bom) { }
        var encodings = List.of(new Encoding("UTF-8", new byte[0]),
            new Encoding("UTF-8", new byte[]{(byte) 0xef, (byte) 0xbb, (byte) 0xbf}),
            new Encoding("UTF-16LE", new byte[0]), new Encoding("UTF-16BE", new byte[0]),
            new Encoding("UTF-16LE", new byte[]{(byte) 0xff, (byte) 0xfe}),
            new Encoding("UTF-16BE", new byte[]{(byte) 0xfe, (byte) 0xff}),
            new Encoding("UTF-32LE", new byte[0]), new Encoding("UTF-32BE", new byte[0]),
            new Encoding("UTF-32LE", new byte[]{(byte) 0xff, (byte) 0xfe, 0, 0}),
            new Encoding("UTF-32BE", new byte[]{0, 0, (byte) 0xfe, (byte) 0xff}));
        int index = 0;
        for (var encoding : encodings) {
            byte[] data = CONFIG.getBytes(Charset.forName(encoding.charset()));
            byte[] withBom = new byte[encoding.bom().length + data.length];
            System.arraycopy(encoding.bom(), 0, withBom, 0, encoding.bom().length);
            System.arraycopy(data, 0, withBom, encoding.bom().length, data.length);
            assertConfiguration(EventPumpConfiguration.fromJson(new ByteArrayInputStream(withBom)));
            var file = directory.resolve("config-" + index++ + ".json");
            Files.write(file, withBom);
            assertConfiguration(EventPumpConfiguration.fromJson(file.toFile()));
        }
    }

    @Test
    void malformedEncodedBytesAreRejectedRatherThanSilentlyReplaced() {
        byte[] input = new byte[]{'{', '"', 'i', 'd', '"', ':', '"', (byte) 0xc3, '(', '"', '}'};
        assertThrows(IOException.class,
            () -> EventPumpConfiguration.fromJson(new ByteArrayInputStream(input)));
    }

    @Test
    void jackson3UnknownPropertiesStayIgnoredAtEveryConfigurationLevel() throws IOException {
        var config = EventPumpConfiguration.fromJson(stream("""
            {"extra":{"future":true},"connections":[{"id":"c","url":"mock://c","extra":"allowed"}],
             "batches":[{"id":"b","extra":false,"tags":{"温度":{"address":"a","extra":1}},
              "trigger":{"type":"timer","intervalMillis":25,"extra":[]}}]}
            """));
        assertEquals("c", config.getConnections().get(0).getId());
        assertEquals("b", config.getBatches().get(0).getId());
        assertEquals("a", config.getBatches().get(0).getTags().get("温度").getAddress());
        assertEquals(25L, config.getBatches().get(0).getTrigger().getIntervalMillis());
    }

    @Test
    void chineseTagNamesAndKnownFieldsRoundTripAcrossAllThreeFormats() throws IOException {
        var config = EventPumpConfiguration.fromJson(stream(CONFIG));
        var json = directory.resolve("config.json").toFile();
        var yaml = directory.resolve("config.yaml").toFile();
        var xml = directory.resolve("config.xml").toFile();
        config.toJson(json);
        config.toYaml(yaml);
        config.toXml(xml);
        assertConfiguration(EventPumpConfiguration.fromJson(json));
        assertConfiguration(EventPumpConfiguration.fromYaml(yaml));
        assertConfiguration(EventPumpConfiguration.fromXml(xml));
    }

    @Test
    void invalidXmlNamesNeverReplaceAnExistingDestination() throws IOException {
        var config = EventPumpConfiguration.fromJson(stream(CONFIG));
        config.getBatches().get(0).getTags().put("undeclared:tag", new TagConfiguration("a"));
        var destination = directory.resolve("config.xml");
        Files.writeString(destination, "preserved-file");
        assertThrows(IOException.class, () -> config.toXml(destination.toFile()));
        assertEquals("preserved-file", Files.readString(destination));
    }

    @Test
    void emptyXmlListEntriesRemainEmptyConfigurationBeans() throws IOException {
        var config = EventPumpConfiguration.fromXml(stream("""
            <EventPumpConfiguration><connections><connections/></connections>
            <batches><batches/></batches></EventPumpConfiguration>
            """));
        assertEquals(1, config.getConnections().size());
        assertNotNull(config.getConnections().get(0));
        assertNull(config.getConnections().get(0).getId());
        assertEquals(1, config.getBatches().size());
        assertTrue(config.getBatches().get(0).getTags().isEmpty());
    }

    @Test
    void formattedEmptyXmlListsAndBeansKeepTheLegacyShape() throws IOException {
        var wrappers = EventPumpConfiguration.fromXml(stream("""
            <EventPumpConfiguration><connections>
            </connections><batches>
            </batches></EventPumpConfiguration>
            """));
        assertTrue(wrappers.getConnections().isEmpty());
        assertTrue(wrappers.getBatches().isEmpty());
        var entry = EventPumpConfiguration.fromXml(stream("""
            <EventPumpConfiguration><connections><connections>
            </connections></connections></EventPumpConfiguration>
            """));
        assertEquals(1, entry.getConnections().size());
        assertNotNull(entry.getConnections().get(0));
        var root = EventPumpConfiguration.fromXml(stream("""
            <EventPumpConfiguration>
            </EventPumpConfiguration>
            """));
        assertTrue(root.getConnections().isEmpty());
        assertTrue(root.getBatches().isEmpty());
        assertThrows(IOException.class,
            () -> EventPumpConfiguration.fromJson(stream("{\"connections\":\" \"}")));
    }

    @Test
    void excessiveXmlDepthFailsAsAnIoError() {
        String xml = "<EventPumpConfiguration>" + "<extra>".repeat(600)
            + "</extra>".repeat(600) + "</EventPumpConfiguration>";
        assertThrows(IOException.class, () -> EventPumpConfiguration.fromXml(stream(xml)));
    }
}
