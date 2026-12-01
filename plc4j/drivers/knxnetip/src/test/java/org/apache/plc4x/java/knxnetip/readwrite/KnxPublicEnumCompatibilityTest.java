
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

package org.apache.plc4x.java.knxnetip.readwrite;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class KnxPublicEnumCompatibilityTest {

    @Test
    void datapointValuesKeepTheirPublishedOrderWhenEarlierTypesAreAdded() {
        assertSame(KnxDatapointType.DPT_SCLOMode, KnxDatapointType.enumForValue(231));
        assertEquals(231, KnxDatapointType.DPT_SCLOMode.ordinal());
        assertSame(KnxDatapointType.DPT_Relative_Control_RGB, KnxDatapointType.enumForValue(352));
        assertEquals("DPST-14-81", KnxDatapointType.enumForValue(356).getId());
        assertEquals("DPST-251-601", KnxDatapointType.enumForValue(357).getId());
        assertEquals("DPST-252-601", KnxDatapointType.enumForValue(358).getId());
        assertEquals("DPST-254-601", KnxDatapointType.enumForValue(359).getId());
    }

    @Test
    void manufacturerRenamesKeepPublishedSymbolsAndProtocolNumbers() {
        assertSame(KnxManufacturer.M_MDT_TECHNOLOGIES, KnxManufacturer.enumForValue(92));
        assertSame(KnxManufacturer.M_MDT_TECHNOLOGIES, KnxManufacturer.firstEnumForFieldNumber(131));
        assertSame(KnxManufacturer.M_3R, KnxManufacturer.enumForValue(660));
        assertSame(KnxManufacturer.M_3R, KnxManufacturer.firstEnumForFieldNumber(718));
        assertSame(KnxManufacturer.M_4C_GLOBAL_B_V_, KnxManufacturer.enumForValue(843));
        assertEquals(903, KnxManufacturer.M_4C_GLOBAL_B_V_.getNumber());
    }
}
