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
	"encoding/hex"
	"strings"
	"testing"

	api "github.com/apache/plc4x/plc4go/pkg/api/values"
	"github.com/apache/plc4x/plc4go/spi/values"
)

func TestKnxDatapointStructCodecKeepsNamedFields(t *testing.T) {
	cases := []struct {
		point KnxDatapointType
		frame string
		field string
		want  uint8
	}{
		{KnxDatapointType_DPT_Colour_HSVW, "000a141e28000a", "w", 40},
		{KnxDatapointType_DPT_Relative_Control_HSVW, "0009010a0205", "stepCodeColourRed", 1},
		{KnxDatapointType_DPT_Relative_Control_HSV, "0009020b", "stepCodeColourHue", 1},
		{KnxDatapointType_DPT_Colour_RGB, "00010203", "g", 2},
	}
	for _, c := range cases {
		t.Run(c.point.String(), func(t *testing.T) {
			frame, err := hex.DecodeString(c.frame)
			if err != nil {
				t.Fatal(err)
			}
			decoded, err := KnxDatapointParse(context.Background(), frame, c.point)
			if err != nil {
				t.Fatal(err)
			}
			field := decoded.GetValue(c.field)
			if field == nil || !field.IsUint8() || field.GetUint8() != c.want {
				t.Fatalf("%s = %v, want %d", c.field, field, c.want)
			}
			encoded, err := KnxDatapointSerialize(decoded, c.point)
			if err != nil {
				t.Fatal(err)
			}
			if !bytes.Equal(frame, encoded) {
				t.Fatalf("encoded %x, want %x", encoded, frame)
			}
		})
	}
}

func TestKnxDatapointStructCodecRejectsMissingOrIncompatibleFields(t *testing.T) {
	cases := []struct {
		value  api.PlcValue
		reason string
	}{
		{values.NewPlcUSINT(1), "expected a struct value"},
		{values.NewPlcStruct(map[string]api.PlcValue{}), "missing or incompatible struct field 'h'"},
		{values.NewPlcStruct(map[string]api.PlcValue{"h": values.NewPlcSTRING("red")}), "missing or incompatible struct field 'h'"},
	}
	for _, c := range cases {
		if _, err := KnxDatapointSerialize(c.value, KnxDatapointType_DPT_Colour_HSVW); err == nil || !strings.Contains(err.Error(), c.reason) {
			t.Fatalf("serialize error = %v, want %q", err, c.reason)
		}
	}
}

func TestKnxPropertyVersionStructCodec(t *testing.T) {
	frame := []byte{0x08, 0x83}
	propertyType := KnxPropertyDataType_PDT_VERSION
	parsed, err := KnxPropertyParse(context.Background(), frame, propertyType, 2)
	if err != nil {
		t.Fatal(err)
	}
	for name, expected := range map[string]uint8{"magicNumber": 1, "versionNumber": 2, "revisionNumber": 3} {
		field := parsed.GetValue(name)
		if field == nil || !field.IsUint8() || field.GetUint8() != expected {
			t.Fatalf("%s = %v, want %d", name, field, expected)
		}
	}
	encoded, err := KnxPropertySerialize(parsed, propertyType, 2)
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(frame, encoded) {
		t.Fatalf("encoded %x, want %x", encoded, frame)
	}
}

func TestKnxPropertyGenericDataUsesRawFallback(t *testing.T) {
	frame := []byte{0xa5, 0x80}
	parsed, err := KnxPropertyParse(context.Background(), frame, KnxPropertyDataType_PDT_GENERIC_02, 2)
	if err != nil {
		t.Fatal(err)
	}
	if !parsed.IsRaw() {
		t.Fatalf("expected raw property bytes, got %T", parsed)
	}
	if !bytes.Equal(frame, parsed.GetRaw()) {
		t.Fatalf("decoded %x, want %x", parsed.GetRaw(), frame)
	}
}
