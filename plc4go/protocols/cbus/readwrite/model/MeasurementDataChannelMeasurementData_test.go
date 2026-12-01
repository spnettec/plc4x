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

package model

import (
	"bytes"
	"context"
	"testing"
)

func TestMeasurementDataPreservesBothOctets(t *testing.T) {
	cases := []struct {
		name     string
		frame    []byte
		raw      uint16
		measured float64
	}{
		{"mixed octets", []byte{0x0e, 0x01, 0x02, 0x00, 0x02, 0x12, 0x34}, 0x1234, 93200},
		{"all ones with signed multiplier", []byte{0x0e, 0x01, 0x02, 0x00, 0xfe, 0xff, 0xff}, 0xffff, -1310700},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			result, err := MeasurementDataParse[MeasurementData](context.Background(), c.frame)
			if err != nil {
				t.Fatal(err)
			}
			measured, ok := result.(MeasurementDataChannelMeasurementData)
			if !ok {
				t.Fatalf("expected channel measurement, got %T", result)
			}
			if measured.GetRawValue() != c.raw || measured.GetValue() != c.measured {
				t.Fatalf("raw = %d, measured = %g; want %d, %g", measured.GetRawValue(), measured.GetValue(), c.raw, c.measured)
			}
			encoded, err := measured.Serialize()
			if err != nil {
				t.Fatal(err)
			}
			if !bytes.Equal(c.frame, encoded) {
				t.Fatalf("encoded %x, want %x", encoded, c.frame)
			}
		})
	}
}
