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

package org.apache.plc4x.java.spi.utils.json;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JsonUnicodeContractTest {
    @ParameterizedTest
    @ValueSource(strings = {"００４１", "00ＦＦ", "00ｆｆ", "١٢34", "12３4", "ABＣD"})
    void unicodeEscapesRejectNonAsciiHexDigits(String digits) {
        String json = "\"" + (char) 92 + "u" + digits + "\"";
        assertThrows(JsonException.class, () -> Json.parse(json));
    }

    @Test
    void asciiEscapesAndOrdinaryUnicodeTextRemainValid() throws Exception {
        assertEquals("A", Json.parse("\"" + (char) 92 + "u0041\""));
        assertEquals(Character.toString(0xabcd), Json.parse("\"" + (char) 92 + "uAbCd\""));
        assertEquals("００４１", Json.parse("\"００４１\""));
    }
}
