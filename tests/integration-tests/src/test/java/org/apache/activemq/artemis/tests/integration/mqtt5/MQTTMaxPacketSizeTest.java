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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.invoke.MethodHandles;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.apache.activemq.artemis.core.protocol.mqtt.MQTTUtil;
import org.apache.activemq.artemis.logs.AssertionLoggerHandler;
import org.apache.activemq.artemis.utils.RandomUtil;
import org.apache.activemq.artemis.utils.Wait;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class MQTTMaxPacketSizeTest extends MQTT5TestSupport {

   private static final Logger logger = LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

   private static final int MAX_PACKET_SIZE = 1024;

   private static final int MQTT_3_1_1 = 4;

   private static final int MQTT_5 = 5;

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testDefaultMaxPacketSize() throws Exception {
      assertEquals(1024 * 1024, MQTTUtil.DEFAULT_MAXIMUM_PACKET_SIZE);
      assertEquals(MQTTUtil.DEFAULT_MAXIMUM_PACKET_SIZE, getProtocolManager().getMqttMaxPacketSize(), "an acceptor with no explicit setting should use the default");
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testDefaultMaxPacketSizeIsEnforced() throws Exception {
      final String TOPIC = RandomUtil.randomUUIDString();

      MqttClient producer = createPaho3_1_1Client(RandomUtil.randomUUIDString());
      try {
         producer.connect();
         producer.subscribe(TOPIC, 1);
         producer.publish(TOPIC, new byte[MQTTUtil.DEFAULT_MAXIMUM_PACKET_SIZE / 2], 1, false);
         assertTrue(producer.isConnected(), "a message within the default limit should be accepted");

         try {
            producer.publish(TOPIC, new byte[MQTTUtil.DEFAULT_MAXIMUM_PACKET_SIZE * 2], 1, false);
            fail("publish should have failed");
         } catch (MqttException e) {
            // the broker may close the connection before the client finishes writing
            logger.debug("publish failed as expected", e);
         }
         Wait.assertFalse(() -> producer.isConnected(), 5000, 100);
      } finally {
         try {
            producer.close(true);
         } catch (Exception e) {
            logger.debug("error closing client", e);
         }
      }
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testOversizedPacketRejectedBeforePayloadIsBuffered() throws Exception {
      final int DECLARED_PAYLOAD_SIZE = 100 * 1024 * 1024;
      setAcceptorProperty("mqttMaxPacketSize=" + MAX_PACKET_SIZE);

      try (Socket socket = new Socket("localhost", getPort())) {
         socket.setSoTimeout(30_000);
         OutputStream out = socket.getOutputStream();
         InputStream in = socket.getInputStream();

         connect(out, in, RandomUtil.randomUUIDString());

         // A PUBLISH fixed header declaring a payload far beyond the configured maximum, followed by the topic and
         // only a few bytes of the payload. The remaining ~100MB are deliberately never sent.
         out.write(buildPublishDeclaringPayloadSize("a/b/c", DECLARED_PAYLOAD_SIZE, new byte[64]));
         out.flush();

         assertEquals(-1, in.read(), "broker should have closed the connection instead of waiting for the rest of the oversized packet");
      }
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testOversizedConnectReceivesConnackWithPacketTooLarge() throws Exception {
      setAcceptorProperty("mqttMaxPacketSize=" + MAX_PACKET_SIZE);

      try (Socket socket = new Socket("localhost", getPort())) {
         socket.setSoTimeout(30_000);

         // a client ID long enough to push the CONNECT well beyond the configured maximum
         socket.getOutputStream().write(buildConnect(MQTT_5, "a".repeat(MAX_PACKET_SIZE * 2)));
         socket.getOutputStream().flush();

         InputStream in = socket.getInputStream();
         assertEquals(0x20, in.read(), "expected a CONNACK");

         // A remaining length of 3 rather than 2 confirms the CONNACK was framed as MQTT 5 (i.e. it carries the
         // properties length) even though the CONNECT itself never finished decoding.
         assertEquals(3, in.read(), "expected an MQTT 5 CONNACK remaining length of 3");
         assertEquals(0, in.read(), "session present must be 0 when the reason code is non-zero");
         assertEquals(0x95, in.read(), "expected reason code 0x95 (packet too large)");
      }
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testOversizedConnectRejectedForMqtt3_1_1() throws Exception {
      setAcceptorProperty("mqttMaxPacketSize=" + MAX_PACKET_SIZE);

      try (Socket socket = new Socket("localhost", getPort())) {
         socket.setSoTimeout(30_000);

         // a client ID long enough to push the CONNECT well beyond the configured maximum
         socket.getOutputStream().write(buildConnect(MQTT_3_1_1, "a".repeat(MAX_PACKET_SIZE * 2)));
         socket.getOutputStream().flush();
         InputStream in = socket.getInputStream();
         try {
            in.read();
            fail("Connection should have been reset");
         } catch (IOException e) {
            assertEquals("Connection reset", e.getMessage());
         }
      }
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testOversizedPacketRejectedForMqtt3_1_1() throws Exception {
      setAcceptorProperty("mqttMaxPacketSize=" + MAX_PACKET_SIZE);
      final String TOPIC = RandomUtil.randomUUIDString();
      final byte[] SENTINEL = "sentinel".getBytes(StandardCharsets.UTF_8);
      final List<byte[]> received = Collections.synchronizedList(new ArrayList<>());

      MqttClient subscriber = createPaho3_1_1Client(RandomUtil.randomUUIDString());
      MqttClient producer = createPaho3_1_1Client(RandomUtil.randomUUIDString());
      try {
         subscriber.connect();
         subscriber.subscribe(TOPIC, 1, (t, m) -> received.add(m.getPayload()));

         producer.connect();
         try {
            producer.publish(TOPIC, new byte[MAX_PACKET_SIZE * 2], 1, false);
         } catch (MqttException e) {
            // the broker may close the connection before the client finishes writing
            logger.debug("publish failed as expected", e);
         }

         // With MQTT 3.1.1 the broker just drops the connection
         Wait.assertFalse(() -> producer.isConnected(), 5000, 100);

         // Publish a message that is within the limit from a fresh connection. Once the subscriber has seen it we know
         // the oversized message was never routed, without having to wait for a fixed period.
         MqttClient sentinelProducer = createPaho3_1_1Client(RandomUtil.randomUUIDString());
         try {
            sentinelProducer.connect();
            sentinelProducer.publish(TOPIC, SENTINEL, 1, false);
            Wait.assertEquals(1, received::size, 5000);
            assertArrayEquals(SENTINEL, received.get(0), "the oversized message should never have been routed");
         } finally {
            sentinelProducer.disconnect();
            sentinelProducer.close();
         }
      } finally {
         try {
            producer.close(true);
            subscriber.disconnect();
            subscriber.close();
         } catch (Exception e) {
            logger.debug("error closing client", e);
         }
      }
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testDeprecatedMaximumPacketSizeStillApplies() throws Exception {
      try (AssertionLoggerHandler loggerHandler = new AssertionLoggerHandler()) {
         setAcceptorProperty("maximumPacketSize=" + MAX_PACKET_SIZE);
         assertTrue(loggerHandler.findText("AMQ221038", "maximumPacketSize", "mqttMaxPacketSize"), "expected a deprecation message naming both the old and the new parameter");
      }

      assertEquals(MAX_PACKET_SIZE, getProtocolManager().getMqttMaxPacketSize(), "the deprecated parameter should still set the limit");

      // the limit must still be enforced when it was configured under the old name
      try (Socket socket = new Socket("localhost", getPort())) {
         socket.setSoTimeout(30_000);
         socket.getOutputStream().write(buildConnect(MQTT_5, "a".repeat(MAX_PACKET_SIZE * 2)));
         socket.getOutputStream().flush();

         InputStream in = socket.getInputStream();
         assertEquals(0x20, in.read(), "expected a CONNACK");
         assertEquals(3, in.read(), "expected an MQTT 5 CONNACK remaining length of 3");
         assertEquals(0, in.read(), "session present must be 0 when the reason code is non-zero");
         assertEquals(0x95, in.read(), "expected reason code 0x95 (packet too large)");
      }
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testNoMaximumPacketSize() throws Exception {
      setAcceptorProperty("mqttMaxPacketSize=-1");
      final String TOPIC = RandomUtil.randomUUIDString();

      MqttClient producer = createPaho3_1_1Client(RandomUtil.randomUUIDString());
      try {
         producer.connect();
         producer.subscribe(TOPIC, 1);
         producer.publish(TOPIC, new byte[8192], 1, false);
         assertTrue(producer.isConnected());
      } finally {
         try {
            producer.disconnect();
            producer.close();
         } catch (Exception e) {
            logger.debug("error closing client", e);
         }
      }
   }

   /**
    * Performs an MQTT 3.1.1 CONNECT/CONNACK handshake on a raw socket.
    */
   private void connect(OutputStream out, InputStream in, String clientId) throws IOException {
      out.write(buildConnect(MQTT_3_1_1, clientId));
      out.flush();

      assertEquals(0x20, in.read(), "expected a CONNACK");
      assertEquals(0x02, in.read(), "expected a CONNACK remaining length of 2");
      in.read(); // session present
      assertEquals(0, in.read(), "expected a successful CONNACK return code");
   }

   /**
    * Builds a CONNECT packet for the given protocol level.
    */
   private static byte[] buildConnect(int protocolLevel, String clientId) throws IOException {
      ByteArrayOutputStream variableHeaderAndPayload = new ByteArrayOutputStream();
      writeShort(variableHeaderAndPayload, 4);
      variableHeaderAndPayload.write("MQTT".getBytes(StandardCharsets.UTF_8));
      variableHeaderAndPayload.write(protocolLevel);
      variableHeaderAndPayload.write(0x02); // clean session/start
      writeShort(variableHeaderAndPayload, 60); // keep alive
      if (protocolLevel == MQTT_5) {
         variableHeaderAndPayload.write(0); // zero-length properties
      }
      byte[] clientIdBytes = clientId.getBytes(StandardCharsets.UTF_8);
      writeShort(variableHeaderAndPayload, clientIdBytes.length);
      variableHeaderAndPayload.write(clientIdBytes);

      ByteArrayOutputStream connect = new ByteArrayOutputStream();
      connect.write(0x10); // CONNECT
      writeRemainingLength(connect, variableHeaderAndPayload.size());
      variableHeaderAndPayload.writeTo(connect);
      return connect.toByteArray();
   }

   /**
    * Builds a PUBLISH packet whose fixed header declares {@code declaredPayloadSize} bytes of payload but which only
    * actually carries {@code payload}.
    */
   private static byte[] buildPublishDeclaringPayloadSize(String topic, int declaredPayloadSize, byte[] payload) throws IOException {
      byte[] topicBytes = topic.getBytes(StandardCharsets.UTF_8);
      ByteArrayOutputStream publish = new ByteArrayOutputStream();
      publish.write(0x30); // PUBLISH, QoS 0
      writeRemainingLength(publish, 2 + topicBytes.length + declaredPayloadSize);
      writeShort(publish, topicBytes.length);
      publish.write(topicBytes);
      publish.write(payload);
      return publish.toByteArray();
   }

   /**
    * Writes {@code value} as an MQTT
    * <a href="https://docs.oasis-open.org/mqtt/mqtt/v5.0/os/mqtt-v5.0-os.html#_Toc3901008">Two Byte Integer</a>, i.e.
    * big-endian, which is how MQTT prefixes the length of a string or a binary field.
    */
   private static void writeShort(ByteArrayOutputStream out, int value) {
      out.write(value >>> 8);
      out.write(value & 0xFF);
   }

   /**
    * Writes {@code length} as an MQTT
    * <a href="https://docs.oasis-open.org/mqtt/mqtt/v5.0/os/mqtt-v5.0-os.html#_Toc3901011">Variable Byte Integer</a>:
    * seven bits of value per byte, with the high bit set on every byte but the last to signal that more follow. This
    * is the encoding used for the "remaining length" in a packet's fixed header.
    */
   private static void writeRemainingLength(ByteArrayOutputStream out, int length) {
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
