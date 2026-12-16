/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.activemq.artemis.tests.integration.mqtt5;


import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class MQTT5RawTestSupport extends MQTT5TestSupport {

   protected static byte[] buildConnect(String clientId, String willTopic, String willPayload) throws IOException {
      ByteArrayOutputStream variableHeaderAndPayload = new ByteArrayOutputStream();

      // Variable Header
      writeShort(variableHeaderAndPayload, 4);
      variableHeaderAndPayload.write("MQTT".getBytes(java.nio.charset.StandardCharsets.UTF_8));
      variableHeaderAndPayload.write(5); // Protocol Level 5 (MQTT 5.0)

      // Connect Flags: 0x02 (Clean Start) | 0x04 (Will Flag, QoS 0, Retain 0) = 0x06
      variableHeaderAndPayload.write(0x06);
      writeShort(variableHeaderAndPayload, 60); // Keep Alive
      variableHeaderAndPayload.write(0); // Connect Properties length (0)

      // Client ID
      byte[] clientIdBytes = clientId.getBytes(java.nio.charset.StandardCharsets.UTF_8);
      writeShort(variableHeaderAndPayload, clientIdBytes.length);
      variableHeaderAndPayload.write(clientIdBytes);

      // Will Properties
      variableHeaderAndPayload.write(0); // Will Properties length (0)

      // Will Topic
      byte[] willTopicBytes = willTopic.getBytes(java.nio.charset.StandardCharsets.UTF_8);
      writeShort(variableHeaderAndPayload, willTopicBytes.length);
      variableHeaderAndPayload.write(willTopicBytes);

      // Will Payload
      byte[] willPayloadBytes = willPayload.getBytes(java.nio.charset.StandardCharsets.UTF_8);
      writeShort(variableHeaderAndPayload, willPayloadBytes.length);
      variableHeaderAndPayload.write(willPayloadBytes);

      // Fixed Header
      ByteArrayOutputStream connect = new ByteArrayOutputStream();
      connect.write(0x10); // CONNECT packet type
      writeRemainingLength(connect, variableHeaderAndPayload.size());
      variableHeaderAndPayload.writeTo(connect);

      return connect.toByteArray();
   }

   protected static byte[] buildDisconnect(int reasonCode) throws IOException {
      ByteArrayOutputStream disconnect = new ByteArrayOutputStream();
      disconnect.write(0xe0); // DISCONNECT
      disconnect.write(0x02);
      disconnect.write(reasonCode);
      disconnect.write(0x00);
      return disconnect.toByteArray();
   }

   protected static void readConnack(InputStream in) throws IOException {
      assertEquals(0x20, readUnsignedByte(in), "Expected CONNACK (0x20)");

      int remainingLength = readVariableByteInteger(in);
      assertTrue(remainingLength >= 3, "CONNACK remaining length must be at least 3 bytes");
      int bytesRead = 0;

      int ackFlags = readUnsignedByte(in);
      bytesRead++;
      assertEquals(0, ackFlags & 0xFE, "CONNACK reserved acknowledge flag bits (7-1) must be 0");
      boolean sessionPresent = (ackFlags & 0x01) != 0;
      assertFalse(sessionPresent, "Expected Session Present to be false for Clean Start");

      int reasonCode = readUnsignedByte(in);
      bytesRead++;
      assertEquals(0x00, reasonCode, "Expected CONNACK Success");

      int propertiesLength = readVariableByteInteger(in);
      int propLenFieldSize = encodedVariableByteIntSize(propertiesLength);
      bytesRead += propLenFieldSize;

      byte[] properties = new byte[propertiesLength];
      for (int i = 0; i < propertiesLength; i++) {
         properties[i] = (byte) readUnsignedByte(in);
         bytesRead++;
      }

      assertEquals(remainingLength, bytesRead, "Remaining length mismatch");
   }

   protected static int readUnsignedByte(InputStream in) throws IOException {
      int b = in.read();
      assertNotEquals(-1, b, "Unexpected end of stream while reading MQTT packet");
      return b; // Already 0..255
   }

   protected static int readVariableByteInteger(InputStream in) throws IOException {
      int multiplier = 1;
      int value = 0;
      int encodedByte;
      int bytesRead = 0;

      do {
         bytesRead++;
         assertTrue(bytesRead <= 4, "Malformed Variable Byte Integer (exceeds 4 bytes)");
         encodedByte = readUnsignedByte(in);
         value += (encodedByte & 0x7F) * multiplier;
         multiplier *= 128;
      }
      while ((encodedByte & 0x80) != 0);

      return value;
   }

   protected static int encodedVariableByteIntSize(int value) {
      if (value < 128) {
         return 1;
      }
      if (value < 16384) {
         return 2;
      }
      if (value < 2097152) {
         return 3;
      }
      return 4;
   }

   /**
    * Writes {@code value} as an MQTT
    * <a href="https://docs.oasis-open.org/mqtt/mqtt/v5.0/os/mqtt-v5.0-os.html#_Toc3901008">Two Byte Integer</a>, i.e.
    * big-endian, which is how MQTT prefixes the length of a string or a binary field.
    */
   protected static void writeShort(ByteArrayOutputStream out, int value) {
      out.write(value >>> 8);
      out.write(value & 0xFF);
   }

   /**
    * Writes {@code length} as an MQTT
    * <a href="https://docs.oasis-open.org/mqtt/mqtt/v5.0/os/mqtt-v5.0-os.html#_Toc3901011">Variable Byte Integer</a>:
    * seven bits of value per byte, with the high bit set on every byte but the last to signal that more follow. This
    * is the encoding used for the "remaining length" in a packet's fixed header.
    */
   protected static void writeRemainingLength(ByteArrayOutputStream out, int length) {
      int remaining = length;
      do {
         int digit = remaining % 128;
         remaining /= 128;
         if (remaining > 0) {
            digit |= 0x80;
         }
         out.write(digit);
      }
      while (remaining > 0);
   }
}
