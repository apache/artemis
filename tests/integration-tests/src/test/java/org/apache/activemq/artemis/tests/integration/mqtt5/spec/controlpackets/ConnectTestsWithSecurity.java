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
package org.apache.activemq.artemis.tests.integration.mqtt5.spec.controlpackets;

import static org.apache.activemq.artemis.core.protocol.mqtt.MQTTReasonCodes.BAD_USER_NAME_OR_PASSWORD;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.activemq.artemis.core.protocol.mqtt.MQTTUtil;
import org.apache.activemq.artemis.tests.integration.mqtt5.MQTT5TestSupport;
import org.apache.activemq.artemis.utils.RandomUtil;
import org.eclipse.paho.mqttv5.client.MqttClient;
import org.eclipse.paho.mqttv5.client.MqttConnectionOptions;
import org.eclipse.paho.mqttv5.client.MqttConnectionOptionsBuilder;
import org.eclipse.paho.mqttv5.common.MqttException;
import org.eclipse.paho.mqttv5.common.MqttMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

public class ConnectTestsWithSecurity extends MQTT5TestSupport {

   @Override
   public boolean isSecurityEnabled() {
      return true;
   }

   /*
    * [MQTT-3.1.4-2] The Server MAY check that the contents of the CONNECT packet meet any further restrictions and
    * SHOULD perform authentication and authorization checks. If any of these checks fail, it MUST close the Network
    * Connection.
    */
   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testAuthenticationFailureWithBadCredentials() throws Exception {
      testAuthentication(new MqttConnectionOptionsBuilder()
                            .username(RandomUtil.randomUUIDString())
                            .password(RandomUtil.randomUUIDString().getBytes(StandardCharsets.UTF_8))
                            .build());
   }

   /*
    * [MQTT-3.1.4-2] The Server MAY check that the contents of the CONNECT packet meet any further restrictions and
    * SHOULD perform authentication and authorization checks. If any of these checks fail, it MUST close the Network
    * Connection.
    */
   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testAuthenticationFailureWithNoCredentials() throws Exception {
      testAuthentication(new MqttConnectionOptionsBuilder().build());
   }

   private void testAuthentication(MqttConnectionOptions options) throws Exception {
      final String CLIENT_ID = RandomUtil.randomUUIDString();

      MqttClient client = createPahoClient(CLIENT_ID);
      try {
         client.connect(options);
         fail("Connecting should have failed with a security problem");
      } catch (MqttException e) {
         assertEquals(BAD_USER_NAME_OR_PASSWORD, (byte) e.getReasonCode());
      } catch (Exception e) {
         fail("Should have thrown an MqttException");
      }
      assertFalse(client.isConnected());
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testAuthenticationSuccess() throws Exception {
      final String CLIENT_ID = RandomUtil.randomUUIDString();
      MqttConnectionOptions options = new MqttConnectionOptionsBuilder()
         .username(fullUser)
         .password(fullPass.getBytes(StandardCharsets.UTF_8))
         .build();
      MqttClient client = createPahoClient(CLIENT_ID);
      try {
         client.connect(options);
      } catch (Exception e) {
         fail("Should not have thrown an Exception");
      }
      assertTrue(client.isConnected());
      client.disconnect();
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testFailedConnectDoesNotRemoveExistingSessionState() throws Exception {
      final String subscriberClientId = "subscriber-client-id";
      final String topicName = getName();
      final byte[] sentPayload = "test-message".getBytes(StandardCharsets.UTF_8);
      final AtomicReference<MqttMessage> receivedMessage = new AtomicReference<>();
      final CountDownLatch latch = new CountDownLatch(1);

      // Subscriber connects with persistent session and subscribes to a topic
      MqttClient subscriber = createPahoClient(subscriberClientId);
      MqttConnectionOptions subscriberOptions = new MqttConnectionOptionsBuilder()
         .cleanStart(false)
         .sessionExpiryInterval(MQTTUtil.FOUR_BYTE_INT_MAX)
         .username(fullUser)
         .password(fullPass.getBytes(StandardCharsets.UTF_8))
         .build();
      subscriber.connect(subscriberOptions);
      subscriber.subscribe(topicName, AT_LEAST_ONCE);
      disconnectSafely(subscriber);

      // Verify subscriber's session state exists
      assertNotNull(getSubscriptionQueue(topicName, subscriberClientId));
      assertNotNull(getSessionStates().get(subscriberClientId));
      assertEquals(1, getSessionStates().get(subscriberClientId).getSubscriptionItems().size());

      // Send CONNECT with subscriber's client ID but bad credentials
      MqttClient connectorClient = createPahoClient(subscriberClientId);
      try {
         connectorClient.connect(new MqttConnectionOptionsBuilder()
                                    .username("badUser")
                                    .password("badPassword".getBytes(StandardCharsets.UTF_8))
                                    .build());
         fail("Expected authentication failure but connection succeeded");
      } catch (MqttException expected) {
         assertEquals(BAD_USER_NAME_OR_PASSWORD, (byte) expected.getReasonCode());
      }
      disconnectSafely(connectorClient);
      connectorClient.close();

      assertNotNull(getSubscriptionQueue(topicName, subscriberClientId));
      assertNotNull(getSessionStates().get(subscriberClientId));
      assertEquals(1, getSessionStates().get(subscriberClientId).getSubscriptionItems().size());

      // Subscriber reconnects and recovers their subscription
      subscriber.setCallback(new DefaultMqttCallback() {
         @Override
         public void messageArrived(String topic, MqttMessage message) {
            try {
               receivedMessage.set(message);
               latch.countDown();
            } catch (Exception e) {
               logger.error("Error in message arrived callback", e);
            }
         }
      });
      subscriber.connect(subscriberOptions);

      // Publish a message while subscriber is connected
      MqttClient publisher = createPahoClient("publisher");
      publisher.connect(new MqttConnectionOptionsBuilder()
                           .username(fullUser)
                           .password(fullPass.getBytes(StandardCharsets.UTF_8))
                           .build());
      publisher.publish(topicName, sentPayload, AT_LEAST_ONCE, false);
      disconnectSafely(publisher);
      publisher.close();

      // Subscriber should receive the message (proving subscription was restored)
      assertTrue(latch.await(2, TimeUnit.SECONDS));
      assertArrayEquals(sentPayload, receivedMessage.get().getPayload(), "Message content should match");
      disconnectSafely(subscriber);
      subscriber.close();
   }
}
