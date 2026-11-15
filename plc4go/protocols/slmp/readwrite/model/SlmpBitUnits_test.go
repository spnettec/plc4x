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
	"encoding/hex"
	"github.com/apache/plc4x/plc4go/spi/utils"
	"testing"
)

func TestSlmpBitAndWordWireFormats(t *testing.T) {
	cases := []struct {
		name                        string
		command, subCommand, points uint16
		payload, frame              string
	}{
		{"read-three-bits", 1025, 1, 3, "", "500000FFFF03000C00100001040100640000900300"},
		{"write-three-bits", 5121, 1, 3, "1010", "500000FFFF03000E001000011401006400009003001010"},
		{"write-four-bits", 5121, 1, 4, "1100", "500000FFFF03000E001000011401006400009004001100"},
		{"write-one-word", 5121, 0, 1, "3412", "500000FFFF03000E00100001140000640000A801003412"},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			wire, err := hex.DecodeString(tc.frame)
			if err != nil {
				t.Fatal(err)
			}
			input := utils.NewReadBufferByteBased(wire)
			message, err := SlmpMessageParseWithBuffer[SlmpMessage](t.Context(), input)
			if err != nil {
				t.Fatal(err)
			}
			frame, ok := message.(SlmpRequestFrame3E)
			if !ok {
				t.Fatalf("not a 3E request: %T", message)
			}
			if input.HasMore(1) || frame.GetCommand() != tc.command || frame.GetSubCommand() != tc.subCommand {
				t.Fatal("incorrect frame consumption or command")
			}
			if tc.command == 0x1401 {
				data, ok := frame.GetRequestData().(SlmpWriteRequest)
				if !ok {
					t.Fatal("not a write request")
				}
				payload, err := hex.DecodeString(tc.payload)
				if err != nil {
					t.Fatal(err)
				}
				if data.GetNumberOfPoints() != tc.points || !bytes.Equal(payload, data.GetWriteData()) {
					t.Fatal("incorrect write point count or nibble payload")
				}
			} else if data, ok := frame.GetRequestData().(SlmpReadRequest); !ok || data.GetNumberOfPoints() != tc.points {
				t.Fatal("incorrect read point count")
			}
			encoded, err := frame.Serialize()
			if err != nil {
				t.Fatal(err)
			}
			if !bytes.Equal(wire, encoded) {
				t.Fatalf("changed wire bytes: %X", encoded)
			}
		})
	}
}
