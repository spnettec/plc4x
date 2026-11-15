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
package org.apache.plc4x.java.slmp;

import java.util.HexFormat;
import org.apache.plc4x.java.slmp.readwrite.SlmpMessage;
import org.apache.plc4x.java.slmp.readwrite.SlmpReadRequest;
import org.apache.plc4x.java.slmp.readwrite.SlmpRequestFrame3E;
import org.apache.plc4x.java.slmp.readwrite.SlmpWriteRequest;
import org.apache.plc4x.java.spi.buffers.bytebased.ReadBufferByteBased;
import org.apache.plc4x.java.spi.buffers.bytebased.WriteBufferByteBased;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class SlmpBitUnitsTest {
    @ParameterizedTest
    @CsvSource({
        "1025,1,3,-,500000FFFF03000C00100001040100640000900300",
        "5121,1,3,1010,500000FFFF03000E001000011401006400009003001010",
        "5121,1,4,1100,500000FFFF03000E001000011401006400009004001100",
        "5121,0,1,3412,500000FFFF03000E00100001140000640000A801003412"
    })
    void parsesAndSerializesTheBitAndWordWireFormats(int command, int subCommand,
            int points, String payloadHex, String frameHex) throws Exception {
        byte[] bytes = HexFormat.of().parseHex(frameHex);
        ReadBufferByteBased input = new ReadBufferByteBased(bytes);
        SlmpRequestFrame3E frame = assertInstanceOf(SlmpRequestFrame3E.class,
                SlmpMessage.staticParse(input));
        assertEquals(bytes.length * 8, input.getPositionInBits());
        assertEquals(command, frame.getCommand());
        assertEquals(subCommand, frame.getSubCommand());
        if (command == 0x1401) {
            SlmpWriteRequest data = assertInstanceOf(SlmpWriteRequest.class, frame.getRequestData());
            assertEquals(points, data.getNumberOfPoints());
            assertArrayEquals(HexFormat.of().parseHex(payloadHex), data.getWriteData());
        } else {
            assertEquals(points, assertInstanceOf(SlmpReadRequest.class,
                    frame.getRequestData()).getNumberOfPoints());
        }
        assertEquals(bytes.length, frame.getLengthInBytes());
        WriteBufferByteBased output = new WriteBufferByteBased(new byte[bytes.length]);
        frame.serialize(output);
        assertArrayEquals(bytes, output.getBytes());
    }
}
