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

import javax.jms.JMSConsumer;
import javax.jms.JMSContext;
import javax.jms.Message;
import java.lang.invoke.MethodHandles;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import io.netty.handler.codec.mqtt.MqttMessageType;
import io.netty.handler.codec.mqtt.MqttPubReplyMessageVariableHeader;
import org.apache.activemq.artemis.api.core.ActiveMQException;
import org.apache.activemq.artemis.api.core.QueueConfiguration;
import org.apache.activemq.artemis.api.core.RoutingType;
import org.apache.activemq.artemis.api.core.SimpleString;
import org.apache.activemq.artemis.core.paging.impl.PagingManagerImpl;
import org.apache.activemq.artemis.core.paging.impl.PagingManagerImplAccessor;
import org.apache.activemq.artemis.core.postoffice.DuplicateIDCache;
import org.apache.activemq.artemis.core.postoffice.impl.PostOfficeImpl;
import org.apache.activemq.artemis.core.postoffice.impl.PostOfficeTestAccessor;
import org.apache.activemq.artemis.core.protocol.mqtt.MQTTInterceptor;
import org.apache.activemq.artemis.core.protocol.mqtt.MQTTProtocolManager;
import org.apache.activemq.artemis.core.protocol.mqtt.MQTTReasonCodes;
import org.apache.activemq.artemis.core.protocol.mqtt.MQTTSessionAccessor;
import org.apache.activemq.artemis.core.protocol.mqtt.MQTTSessionState;
import org.apache.activemq.artemis.core.protocol.mqtt.MQTTUtil;
import org.apache.activemq.artemis.core.protocol.mqtt.PacketIdCache;
import org.apache.activemq.artemis.core.security.SecurityAuth;
import org.apache.activemq.artemis.core.server.Queue;
import org.apache.activemq.artemis.core.server.ServerSession;
import org.apache.activemq.artemis.core.server.plugin.ActiveMQServerQueuePlugin;
import org.apache.activemq.artemis.core.server.plugin.ActiveMQServerSessionPlugin;
import org.apache.activemq.artemis.core.settings.impl.AddressSettings;
import org.apache.activemq.artemis.logs.AssertionLoggerHandler;
import org.apache.activemq.artemis.utils.ByteUtil;
import org.apache.activemq.artemis.utils.RandomUtil;
import org.apache.activemq.artemis.utils.ReusableLatch;
import org.apache.activemq.artemis.utils.Wait;
import org.eclipse.paho.mqttv5.client.MqttAsyncClient;
import org.eclipse.paho.mqttv5.client.MqttCallback;
import org.eclipse.paho.mqttv5.client.MqttClient;
import org.eclipse.paho.mqttv5.client.MqttConnectionOptions;
import org.eclipse.paho.mqttv5.client.MqttConnectionOptionsBuilder;
import org.eclipse.paho.mqttv5.common.MqttException;
import org.eclipse.paho.mqttv5.common.MqttMessage;
import org.eclipse.paho.mqttv5.common.MqttSubscription;
import org.eclipse.paho.mqttv5.common.packet.MqttProperties;
import org.eclipse.paho.mqttv5.common.packet.UserProperty;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * General tests for things not covered directly in the specification.
 */
public class MQTT5Test extends MQTT5TestSupport {

   private static final Logger logger = LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

   private static final long CLIENT_TIME_TO_WAIT_MS = TimeUnit.SECONDS.toMillis(10);

   // comfortably inside DEFAULT_TIMEOUT_SEC so these assertions report the problem before JUnit times the test out
   private static final long CLIENT_COMPLETION_TIMEOUT_SEC = DEFAULT_TIMEOUT_SEC / 2;
   private static final long MESSAGE_TIMEOUT_SEC = DEFAULT_TIMEOUT_SEC / 4;

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testSimpleSendReceive() throws Exception {
      String topic = RandomUtil.randomUUIDString();

      CountDownLatch latch = new CountDownLatch(1);
      MqttClient subscriber = createPahoClient("subscriber");
      subscriber.connect();
      subscriber.setCallback(new DefaultMqttCallback() {
         @Override
         public void messageArrived(String topic, MqttMessage message) {
            logger.info("Message received from topic {}, message={}", topic, message);
            latch.countDown();
         }
      });
      subscriber.subscribe(topic, AT_LEAST_ONCE);

      MqttClient producer = createPahoClient("producer");
      producer.connect();
      producer.publish(topic, "myMessage".getBytes(StandardCharsets.UTF_8), 1, false);
      assertTrue(latch.await(500, TimeUnit.MILLISECONDS));
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testSimpleRetroSendReceive() throws Exception {
      final String topic = RandomUtil.randomUUIDString();
      server.getAddressSettingsRepository().addMatch(topic, new AddressSettings().setRetroactiveMessageCount(1));

      MqttClient producer = createPahoClient("producer");
      producer.connect();
      producer.publish(topic, "myMessage".getBytes(StandardCharsets.UTF_8), 1, false);

      CountDownLatch latch = new CountDownLatch(1);
      MqttClient subscriber = createPahoClient("subscriber");
      subscriber.connect();
      subscriber.setCallback(new DefaultMqttCallback() {
         @Override
         public void messageArrived(String t, MqttMessage message) {
            logger.info("Message received from topic {}, message={}", t, message);
            assertEquals(topic.toString(), t);
            latch.countDown();
         }
      });
      subscriber.subscribe(topic, AT_LEAST_ONCE);
      assertTrue(latch.await(500, TimeUnit.MILLISECONDS));
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testTopicNameEscape() throws Exception {
      final String topic = "foo1.0/bar/baz";
      AtomicReference<String> receivedTopic = new AtomicReference<>();

      MqttClient subscriber = createPahoClient("subscriber");
      subscriber.connect();
      subscriber.setCallback(new DefaultMqttCallback() {
         @Override
         public void messageArrived(String t, MqttMessage message) {
            receivedTopic.set(t);
         }
      });
      subscriber.subscribe(topic, AT_LEAST_ONCE);

      MqttClient producer = createPahoClient("producer");
      producer.connect();
      producer.publish(topic, "myMessage".getBytes(StandardCharsets.UTF_8), 1, false);
      Wait.assertEquals(topic, receivedTopic::get, 500, 50);
   }

   /**
    * Ensure that the broker adds a timestamp on the message when sending via MQTT
    */
   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testTimestamp() throws Exception {
      final String DESTINATION = RandomUtil.randomUUIDString();

      createJMSConnection();
      JMSContext context = cf.createContext();
      JMSConsumer consumer = context.createConsumer(context.createQueue(DESTINATION));

      long time = System.currentTimeMillis();
      MqttClient producer = createPahoClient(RandomUtil.randomUUIDString());
      producer.connect();
      producer.publish(DESTINATION, new byte[0], 1, false);
      producer.disconnect();
      producer.close();

      Message m = consumer.receive(200);
      assertNotNull(m);
      assertTrue(m.getJMSTimestamp() > time);
      context.close();
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testResumeSubscriptionsAfterRestart() throws Exception {
      final int SUBSCRIPTION_COUNT = 100;
      List<String> topicNames = new ArrayList<>(SUBSCRIPTION_COUNT);
      for (int i = 0; i < SUBSCRIPTION_COUNT; i++) {
         topicNames.add(getName() + i);
      }

      CountDownLatch latch = new CountDownLatch(SUBSCRIPTION_COUNT);
      MqttClient consumer = createPahoClient("myConsumerID");
      MqttConnectionOptions consumerOptions = new MqttConnectionOptionsBuilder()
         .cleanStart(false)
         .sessionExpiryInterval(999L)
         .build();
      consumer.connect(consumerOptions);
      List<MqttSubscription> subs = new ArrayList<>(SUBSCRIPTION_COUNT);
      for (String subName : topicNames) {
         subs.add(new MqttSubscription(subName, 1));
      }
      consumer.subscribe(subs.toArray(new MqttSubscription[0]));
      consumer.disconnect();

      MqttClient producer = createPahoClient("myProducerID");
      MqttConnectionOptions producerOptions = new MqttConnectionOptionsBuilder()
         .sessionExpiryInterval(0L)
         .build();
      producer.connect(producerOptions);
      for (String subName : topicNames) {
         producer.publish(subName, new byte[0], 1, false);
      }
      producer.disconnect();
      producer.close();

      Wait.assertEquals(1L, () -> server.locateQueue(MQTTUtil.MQTT_SESSION_STORE).getMessageCount(), 2000, 100);

      server.stop();
      server.start();

      Wait.assertEquals(1L, () -> server.locateQueue(MQTTUtil.MQTT_SESSION_STORE).getMessageCount(), 2000, 100);
      Wait.assertTrue(() -> getSessionStates().get("myConsumerID") != null, 2000, 100);
      consumer.setCallback(new DefaultMqttCallback() {
         @Override
         public void messageArrived(String topic, MqttMessage message) {
            if (topicNames.remove(topic)) {
               latch.countDown();
            }
         }
      });
      consumerOptions = new MqttConnectionOptionsBuilder()
         .cleanStart(false)
         .sessionExpiryInterval(0L)
         .build();
      consumer.connect(consumerOptions);
      assertTrue(latch.await(2, TimeUnit.SECONDS));
      consumer.unsubscribe(topicNames.toArray(new String[0]));
      consumer.disconnect();
      consumer.close();
      Wait.assertEquals(0L, () -> server.locateQueue(MQTTUtil.MQTT_SESSION_STORE).getMessageCount(), 5000, 100);
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testCustomSessionExpiryInterval() throws Exception {
      final String clientId = RandomUtil.randomUUIDString();
      final String topic = RandomUtil.randomUUIDString();
      MqttClient client = createPahoClient(clientId);
      client.connect(new MqttConnectionOptionsBuilder().cleanStart(false).sessionExpiryInterval(1L).build());
      client.subscribe(topic, AT_LEAST_ONCE);

      Wait.assertEquals(1L, () -> server.locateQueue(MQTTUtil.MQTT_SESSION_STORE).getMessageCount(), 2000, 100);
      assertNotNull(getSubscriptionQueue(topic, clientId));

      client.disconnect();
      client.close();

      Wait.assertFalse(() -> getSessionStates().containsKey(clientId), 5000, 100);
      Wait.assertEquals(0L, () -> server.locateQueue(MQTTUtil.MQTT_SESSION_STORE).getMessageCount(), 2000, 100);
      Wait.assertNull(() -> getSubscriptionQueue(topic, clientId), 2000, 100);
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testSessionExpiryWithoutSubscriptionsRemovesDurableState() throws Exception {
      final String clientId = RandomUtil.randomUUIDString();
      MqttClient client = createPahoClient(clientId);
      client.connect(new MqttConnectionOptionsBuilder().cleanStart(false).sessionExpiryInterval(1L).build());
      client.publish("myTopic", new byte[0], 1, false);

      Wait.assertEquals(1L, () -> server.locateQueue(MQTTUtil.MQTT_SESSION_STORE).getMessageCount(), 2000, 100);

      client.disconnect();
      client.close();

      Wait.assertFalse(() -> getSessionStates().containsKey(clientId), 5000, 100);
      Wait.assertEquals(0L, () -> server.locateQueue(MQTTUtil.MQTT_SESSION_STORE).getMessageCount(), 2000, 100);
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testEscapeUnsubscribeFilter() throws Exception {
      final String clientId1 = "one-" + RandomUtil.randomUUIDString();
      // "OR '1'='1'" would make any filter always evaluate to true
      final String clientId2 = "two' OR '1'='1";
      final String topic1 = "one/" + RandomUtil.randomUUIDString();
      final String topic2 = "two/" + RandomUtil.randomUUIDString();

      MqttClient client1 = createPahoClient(clientId1);
      MqttConnectionOptions durableOptions = new MqttConnectionOptionsBuilder()
         .cleanStart(false)
         .sessionExpiryInterval(999L)
         .build();
      client1.connect(durableOptions);
      client1.subscribe(new MqttSubscription[]{new MqttSubscription(topic1, 1)});
      client1.disconnect();
      client1.close();

      Wait.assertEquals(1L, () -> server.locateQueue(MQTTUtil.MQTT_SESSION_STORE).getMessageCount(), 2000, 100);

      MqttClient client2 = createPahoClient(clientId2);
      client2.connect(durableOptions);
      client2.subscribe(new MqttSubscription[]{new MqttSubscription(topic2, 1)});

      Wait.assertEquals(2L, () -> server.locateQueue(MQTTUtil.MQTT_SESSION_STORE).getMessageCount(), 2000, 100);

      client2.unsubscribe(topic2);
      client2.disconnect();
      client2.close();

      Wait.assertEquals(1L, () -> server.locateQueue(MQTTUtil.MQTT_SESSION_STORE).getMessageCount(), 2000, 100);
      assertTrue(getSessionStates().containsKey(clientId1));

      MqttClient client1Cleanup = createPahoClient(clientId1);
      client1Cleanup.connect(new MqttConnectionOptionsBuilder().cleanStart(false).sessionExpiryInterval(0L).build());
      client1Cleanup.unsubscribe(topic1);
      client1Cleanup.disconnect();
      client1Cleanup.close();

      Wait.assertEquals(0L, () -> server.locateQueue(MQTTUtil.MQTT_SESSION_STORE).getMessageCount(), 2000, 100);
      Wait.assertNull(() -> getSubscriptionQueue(topic1, clientId1), 2000, 100);
   }

   /**
    * Trying to reproduce error from https://issues.apache.org/jira/browse/ARTEMIS-1184
    */
   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testAddressAutoCreation() throws Exception {
      final String DESTINATION = RandomUtil.randomUUIDString();
      server.getAddressSettingsRepository().addMatch(DESTINATION, new AddressSettings().setAutoCreateAddresses(true));

      MqttClient producer = createPahoClient(RandomUtil.randomUUIDString());
      producer.connect();
      producer.publish(DESTINATION, new byte[0], 0, false);
      producer.disconnect();
      producer.close();

      Wait.assertTrue(() -> server.getAddressInfo(SimpleString.of(DESTINATION)) != null, 2000, 100);
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testAddressAutoCreationNegative() throws Exception {
      final String DESTINATION = RandomUtil.randomUUIDString();
      server.getAddressSettingsRepository().addMatch(DESTINATION, new AddressSettings().setAutoCreateAddresses(false));

      MqttClient producer = createPahoClient(RandomUtil.randomUUIDString());
      producer.connect();
      producer.publish(DESTINATION, new byte[0], 0, false);
      producer.disconnect();
      producer.close();

      assertNull(server.getAddressInfo(SimpleString.of(DESTINATION)));
   }

   /**
    * Verifies that the Application Message properties in Will Properties are included in the published Will Message.
    */
   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testWillMessageProperties() throws Exception {
      final byte[] WILL = RandomUtil.randomBytes();
      final long MESSAGE_EXPIRY_INTERVAL = 60;
      final String CONTENT_TYPE = "application/octet-stream";
      final String RESPONSE_TOPIC = "/topic/reply";
      final byte[] CORRELATION_DATA = RandomUtil.randomBytes();
      final String[][] properties = new String[10][2];
      for (String[] property : properties) {
         property[0] = RandomUtil.randomUUIDString();
         property[1] = RandomUtil.randomUUIDString();
      }

      // consumer of the will message
      MqttClient client1 = createPahoClient("willConsumer");
      runAfter(() -> {
         if (client1.isConnected()) {
            client1.disconnect();
         }
         client1.close();
      });
      CountDownLatch latch = new CountDownLatch(1);
      AtomicReference<MqttProperties> receivedProperties = new AtomicReference<>();
      client1.setCallback(new DefaultMqttCallback() {
         @Override
         public void messageArrived(String topic, MqttMessage message) {
            receivedProperties.set(message.getProperties());
            latch.countDown();
         }
      });
      client1.connect();
      client1.subscribe("/topic/foo", 1);

      // consumer to generate the will
      MqttClient client2 = createPahoClient("willGenerator");
      runAfter(() -> {
         if (client2.isConnected()) {
            client2.disconnectForcibly(0, 0, false);
         }
         client2.close();
      });
      MqttProperties willMessageProperties = new MqttProperties();
      willMessageProperties.setPayloadFormat(true);
      willMessageProperties.setMessageExpiryInterval(MESSAGE_EXPIRY_INTERVAL);
      willMessageProperties.setContentType(CONTENT_TYPE);
      willMessageProperties.setResponseTopic(RESPONSE_TOPIC);
      willMessageProperties.setCorrelationData(CORRELATION_DATA);
      List<UserProperty> userProperties = new ArrayList<>();
      for (String[] property : properties) {
         userProperties.add(new UserProperty(property[0], property[1]));
      }
      willMessageProperties.setUserProperties(userProperties);
      MqttConnectionOptions options = new MqttConnectionOptionsBuilder()
         .will("/topic/foo", new MqttMessage(WILL))
         .build();
      options.setWillMessageProperties(willMessageProperties);
      client2.connect(options);
      client2.disconnectForcibly(0, 0, false);
      assertTrue(latch.await(2, TimeUnit.SECONDS));

      MqttProperties actualProperties = receivedProperties.get();
      assertTrue(actualProperties.getPayloadFormat());
      assertTrue(actualProperties.getMessageExpiryInterval() > 0);
      assertTrue(actualProperties.getMessageExpiryInterval() <= MESSAGE_EXPIRY_INTERVAL);
      assertEquals(CONTENT_TYPE, actualProperties.getContentType());
      assertEquals(RESPONSE_TOPIC, actualProperties.getResponseTopic());
      assertArrayEquals(CORRELATION_DATA, actualProperties.getCorrelationData());
      assertEquals(properties.length, actualProperties.getUserProperties().size());
      for (int i = 0; i < properties.length; i++) {
         assertEquals(properties[i][0], actualProperties.getUserProperties().get(i).getKey());
         assertEquals(properties[i][1], actualProperties.getUserProperties().get(i).getValue());
      }
   }

   /**
    * It's possible for a client to change their session expiry interval via the DISCONNECT packet. Ensure we respect
    * a new session expiry interval when disconnecting.
    */
   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testExpiryDelayOnDisconnect() throws Exception {
      final String CONSUMER_ID = RandomUtil.randomUUIDString();

      MqttAsyncClient consumer = createAsyncPahoClient(CONSUMER_ID);
      MqttConnectionOptions options = new MqttConnectionOptionsBuilder()
         .sessionExpiryInterval(300L)
         .build();
      consumer.connect(options).waitForCompletion();
      MqttProperties disconnectProperties = new MqttProperties();
      disconnectProperties.setSessionExpiryInterval(0L);
      consumer.disconnect(0, null, null, MQTTReasonCodes.SUCCESS, disconnectProperties).waitForCompletion();

      Wait.assertEquals(0, () -> getSessionStates().size(), 5000, 10);
   }

   /**
    * If the Will flag is false then don't send a will message even if the session expiry is > 0
    */
   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testWillFlagFalseWithSessionExpiryDelay() throws Exception {
      // enable send-to-dla-on-no-route so that we can detect an errant will message on disconnect
      server.createQueue(QueueConfiguration.of("activemq.notifications"));
      server.createQueue(QueueConfiguration.of("DLA"));
      server.getAddressSettingsRepository().addMatch("#", new AddressSettings().setSendToDLAOnNoRoute(true).setDeadLetterAddress(SimpleString.of("DLA")));

      MqttClient client = createPahoClient("willGenerator");
      MqttConnectionOptions options = new MqttConnectionOptionsBuilder()
         .sessionExpiryInterval(1L)
         .build();
      client.connect(options);
      client.disconnectForcibly(0, 0, false);
      scanSessions();
      assertEquals(0, server.locateQueue("DLA").getMessageCount());
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testQueueCleanOnRestart() throws Exception {
      String topic = RandomUtil.randomUUIDString();
      String clientId = RandomUtil.randomUUIDString();

      MqttClient client = createPahoClient(clientId);
      MqttConnectionOptions options = new MqttConnectionOptionsBuilder()
         .sessionExpiryInterval(999L)
         .cleanStart(true)
         .build();
      client.connect(options);
      client.subscribe(topic, AT_LEAST_ONCE);
      server.stop();
      server.start();
      org.apache.activemq.artemis.tests.util.Wait.assertTrue(() -> getSubscriptionQueue(topic, clientId) != null, 3000, 10);
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testResourceCleanUpOnRestartWithNonZeroSessionExpiryInterval() throws Exception {
      testResourceCleanUpOnRestartWithSessionExpiryInterval(2);
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testResourceCleanUpOnRestartWithZeroSessionExpiryInterval() throws Exception {
      testResourceCleanUpOnRestartWithSessionExpiryInterval(0);
   }

   private void testResourceCleanUpOnRestartWithSessionExpiryInterval(long sessionExpiryInterval) throws Exception {
      enableProtocolLogging();
      String topic = getTestMethodName();
      String subscriberId = "subscriber";
      String publisherId = "publisher";
      CountDownLatch blockPublisher = new CountDownLatch(1);
      CountDownLatch outgoingPubrecLatch = new CountDownLatch(1);
      ReusableLatch blockSubscriber = new ReusableLatch(1);

      assertNull(getPubCache(subscriberId));
      assertNull(getPubRecCache(subscriberId));
      assertFalse(getProtocolManager().getStateManager().packetIdCorrelationExistsForClient(subscriberId));

      // Create a client with QoS 2 for both subscribing and publishing
      MqttClient subscriber = createPahoClient(subscriberId);
      MqttConnectionOptions options = new MqttConnectionOptionsBuilder()
         .sessionExpiryInterval(sessionExpiryInterval)
         .cleanStart(true)
         .build();
      subscriber.connect(options);
      subscriber.setCallback(new DefaultMqttCallback() {
      });
      subscriber.subscribe(topic, EXACTLY_ONCE);

      // Verify durable subscription state and subscription queue exist
      Wait.assertEquals(1L, () -> getProtocolManager().getStateManager().getDurableSessionStateCount(), 2000, 100);
      assertNotNull(getSubscriptionQueue(topic, subscriberId));

      MQTTInterceptor subscriberInterceptor = (packet, connection) -> {
         if (packet.fixedHeader().messageType() == MqttMessageType.PUBREL) {
            logger.info("Blocking outgoing PUBREL to keep pubrec cache entry");
            try {
               blockSubscriber.await(3, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
               throw new RuntimeException(e);
            }
            return false;
         }
         return true;
      };
      server.getRemotingService().addOutgoingInterceptor(subscriberInterceptor);

      MqttClient publisher = createPahoClient(publisherId);
      publisher.connect(options);
      publisher.publish(topic, new byte[0], EXACTLY_ONCE, false);

      Wait.assertNotNull(() -> getPubCache(publisherId), 2000, 100);
      Wait.assertEquals(0, () -> getPubCacheSize(publisherId), 2000, 100);
      Wait.assertEquals(1L, () -> getSubscriptionQueue(topic, subscriberId).getMessagesAdded(), 2000, 100);
      Wait.assertNotNull(() -> getPubRecCache(subscriberId), 2000, 100);
      Wait.assertEquals(1, () -> getPubRecCacheSize(subscriberId), 2000, 100);

      MQTTInterceptor publisherInterceptor = (packet, connection) -> {
         if (packet.fixedHeader().messageType() == MqttMessageType.PUBREL) {
            logger.info("Blocking outgoing PUBREL to keep publish cache entry");
            try {
               blockPublisher.await(3, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
               throw new RuntimeException(e);
            }
            return false;
         }
         return true;
      };
      server.getRemotingService().addIncomingInterceptor(publisherInterceptor);

      // publish QoS 2 message async because PUBREC will be blocked
      CompletableFuture.runAsync(() -> {
         try {
            publisher.publish(topic, new byte[0], EXACTLY_ONCE, false);
         } catch (MqttException e) {
            logger.debug("Client publish interrupted: {}", e.getMessage());
         }
      });

      Wait.assertNotNull(() -> getPubCache(publisherId), 2000, 100);
      Wait.assertTrue(() -> getPubCacheSize(publisherId) > 0, 2000, 100);

      // disconnect client before completing either QoS 2 flow
      subscriber.disconnectForcibly(0, 0, false);
      subscriber.close();
      blockSubscriber.countDown();
      publisher.disconnectForcibly(0, 0, false);
      publisher.close();
      blockPublisher.countDown();

      // verify packet ID correlation exists
      Wait.assertTrue(() -> getProtocolManager().getStateManager().packetIdCorrelationExistsForClient(subscriberId), 2000, 100);

      server.getRemotingService().clearInterceptors();

      server.stop();
      waitForServerToStop(server);
      server.start();
      waitForServerToStart(server);

      if (sessionExpiryInterval > 0) {
         // session should still exist but will expire after sessionExpiryInterval
         assertNotNull(getSubscriptionQueue(topic, subscriberId));
         assertTrue(getProtocolManager().getStateManager().packetIdCorrelationExistsForClient(subscriberId));

         // wait for session to expire
         Wait.assertNull(() -> {
            scanSessions();
            return getSubscriptionQueue(topic, subscriberId);
         }, sessionExpiryInterval * 2 * 1000, 25);

         // verify all state is cleaned up
         Wait.assertFalse(() -> getProtocolManager().getStateManager().packetIdCorrelationExistsForClient(subscriberId), 2000, 100);
         Wait.assertNull(() -> getPubCache(publisherId), 2000, 100);
         Wait.assertNull(() -> getPubRecCache(subscriberId), 2000, 100);
      } else {
         // session should be immediately cleaned up after restart before connections are allowed
         assertNull(getSubscriptionQueue(topic, subscriberId));
         assertFalse(getProtocolManager().getStateManager().packetIdCorrelationExistsForClient(subscriberId));
         assertNull(getPubCache(publisherId));
         assertNull(getPubRecCache(subscriberId));
      }

      // verify durable session state record is removed
      Wait.assertEquals(0L, () -> getProtocolManager().getStateManager().getDurableSessionStateCount(), 5000, 100);
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testRecursiveWill() throws Exception {
      try (AssertionLoggerHandler loggerHandler = new AssertionLoggerHandler()) {
         final String WILL_QUEUE = "will";
         server.createQueue(QueueConfiguration.of(WILL_QUEUE).setRoutingType(RoutingType.ANYCAST));
         PagingManagerImplAccessor.setDiskFull((PagingManagerImpl) server.getPagingManager(), true);
         MqttClient client = createPahoClient("willGenerator");
         MqttConnectionOptions options = new MqttConnectionOptionsBuilder().will(WILL_QUEUE, new MqttMessage(RandomUtil.randomBytes())).build();
         client.connect(options);
         client.disconnectForcibly(0, 0, false);
         Wait.assertTrue(() -> loggerHandler.findText("AMQ229119"), 2000, 100);
      }
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testSharedSubscriptionsWithSameName() throws Exception {
      final String TOPIC1 = "myTopic1";
      final String TOPIC2 = "myTopic2";
      final String SUB_NAME = "mySub";
      final String SHARED_SUB1 = MQTTUtil.SHARED_SUBSCRIPTION_PREFIX + SUB_NAME + "/" + TOPIC1;
      final String SHARED_SUB2 = MQTTUtil.SHARED_SUBSCRIPTION_PREFIX + SUB_NAME + "/" + TOPIC2;
      CountDownLatch ackLatch1 = new CountDownLatch(1);
      CountDownLatch ackLatch2 = new CountDownLatch(1);

      MqttClient consumer1 = createPahoClient("consumer1");
      consumer1.connect();
      consumer1.setCallback(new LatchedMqttCallback(ackLatch1));
      consumer1.subscribe(SHARED_SUB1, 1);

      assertNotNull(server.getAddressInfo(SimpleString.of(TOPIC1)));
      Queue q1 = getSharedSubscriptionQueue(SHARED_SUB1);
      assertNotNull(q1);
      assertEquals(TOPIC1, q1.getAddress().toString());
      assertEquals(1, q1.getConsumerCount());

      MqttClient consumer2 = createPahoClient("consumer2");
      consumer2.connect();
      consumer2.setCallback(new LatchedMqttCallback(ackLatch2));
      consumer2.subscribe(SHARED_SUB2, 1);

      assertNotNull(server.getAddressInfo(SimpleString.of(TOPIC2)));
      Queue q2 = getSharedSubscriptionQueue(SHARED_SUB2);
      assertNotNull(q2);
      assertEquals(TOPIC2, q2.getAddress().toString());
      assertEquals(1, q2.getConsumerCount());

      MqttClient producer = createPahoClient("producer");
      producer.connect();
      producer.publish(TOPIC1, new byte[0], 1, false);
      producer.publish(TOPIC2, new byte[0], 1, false);
      producer.disconnect();
      producer.close();

      assertTrue(ackLatch1.await(2, TimeUnit.SECONDS));
      assertTrue(ackLatch2.await(2, TimeUnit.SECONDS));

      consumer1.unsubscribe(SHARED_SUB1);
      assertNull(getSharedSubscriptionQueue(SHARED_SUB1));

      consumer2.unsubscribe(SHARED_SUB2);
      assertNull(getSharedSubscriptionQueue(SHARED_SUB2));

      consumer1.disconnect();
      consumer1.close();
      consumer2.disconnect();
      consumer2.close();
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testSharedSubscriptionsWithSameName2() throws Exception {
      final String TOPIC1 = "myTopic1";
      final String TOPIC2 = "myTopic2";
      final String SUB_NAME = "mySub";
      final String[] SHARED_SUBS = new String[]{
         MQTTUtil.SHARED_SUBSCRIPTION_PREFIX + SUB_NAME + "/" + TOPIC1,
         MQTTUtil.SHARED_SUBSCRIPTION_PREFIX + SUB_NAME + "/" + TOPIC2
      };
      CountDownLatch ackLatch = new CountDownLatch(2);

      MqttClient consumer = createPahoClient("consumer1");
      consumer.connect();
      consumer.setCallback(new LatchedMqttCallback(ackLatch));
      consumer.subscribe(SHARED_SUBS, new int[]{1, 1});

      assertNotNull(server.getAddressInfo(SimpleString.of(TOPIC1)));
      Queue q1 = getSharedSubscriptionQueue(SHARED_SUBS[0]);
      assertNotNull(q1);
      assertEquals(TOPIC1, q1.getAddress().toString());
      assertEquals(1, q1.getConsumerCount());

      assertNotNull(server.getAddressInfo(SimpleString.of(TOPIC2)));
      Queue q2 = getSharedSubscriptionQueue(SHARED_SUBS[1]);
      assertNotNull(q2);
      assertEquals(TOPIC2, q2.getAddress().toString());
      assertEquals(1, q2.getConsumerCount());

      MqttClient producer = createPahoClient("producer");
      producer.connect();
      producer.publish(TOPIC1, new byte[0], 1, false);
      producer.publish(TOPIC2, new byte[0], 1, false);
      producer.disconnect();
      producer.close();

      assertTrue(ackLatch.await(2, TimeUnit.SECONDS));

      consumer.unsubscribe(SHARED_SUBS);
      assertNull(getSharedSubscriptionQueue(SHARED_SUBS[0]));
      assertNull(getSharedSubscriptionQueue(SHARED_SUBS[1]));

      consumer.disconnect();
      consumer.close();
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testSharedSubscriptionIdentifier() throws Exception {
      final String TOPIC1 = "myTopic1";
      final String TOPIC2 = "myTopic2";
      final String SUB_NAME = "mySub";
      final String[] SHARED_SUBS = new String[]{
         MQTTUtil.SHARED_SUBSCRIPTION_PREFIX + SUB_NAME + "/" + TOPIC1,
         MQTTUtil.SHARED_SUBSCRIPTION_PREFIX + SUB_NAME + "/" + TOPIC2
      };
      CountDownLatch ackLatch = new CountDownLatch(2);

      MqttAsyncClient consumer = createAsyncPahoClient(getName());
      consumer.connect().waitForCompletion();
      consumer.setCallback(new DefaultMqttCallback() {
         @Override
         public void messageArrived(String topic, MqttMessage message) throws Exception {
            if (message.getProperties().getSubscriptionIdentifier() != null) {
               if ((topic.equals(TOPIC1) && message.getProperties().getSubscriptionIdentifier() == 1) ||
                  (topic.equals(TOPIC2) && message.getProperties().getSubscriptionIdentifier() == 2)) {
                  ackLatch.countDown();
               }
            }
         }
      });

      MqttProperties subscription1Properties = new MqttProperties();
      subscription1Properties.setSubscriptionIdentifier(1);
      consumer.subscribe(new MqttSubscription[]{new MqttSubscription(SHARED_SUBS[0], 1)}, null, null, subscription1Properties).waitForCompletion();

      MqttProperties subscription2Properties = new MqttProperties();
      subscription2Properties.setSubscriptionIdentifier(2);
      consumer.subscribe(new MqttSubscription[]{new MqttSubscription(SHARED_SUBS[1], 1)}, null, null, subscription2Properties).waitForCompletion();

      assertNotNull(server.getAddressInfo(SimpleString.of(TOPIC1)));
      Queue q1 = getSharedSubscriptionQueue(SHARED_SUBS[0]);
      assertNotNull(q1);
      assertEquals(TOPIC1, q1.getAddress().toString());
      assertEquals(1, q1.getConsumerCount());

      assertNotNull(server.getAddressInfo(SimpleString.of(TOPIC2)));
      Queue q2 = getSharedSubscriptionQueue(SHARED_SUBS[1]);
      assertNotNull(q2);
      assertEquals(TOPIC2, q2.getAddress().toString());
      assertEquals(1, q2.getConsumerCount());

      MqttClient producer = createPahoClient("producer");
      producer.connect();
      producer.publish(TOPIC1, new byte[0], 1, false);
      producer.publish(TOPIC2, new byte[0], 1, false);
      producer.disconnect();
      producer.close();

      assertTrue(ackLatch.await(2, TimeUnit.SECONDS));

      consumer.unsubscribe(SHARED_SUBS);
      Wait.assertNull(() -> getSharedSubscriptionQueue(SHARED_SUBS[0]), 1000, 100);
      Wait.assertNull(() -> getSharedSubscriptionQueue(SHARED_SUBS[1]), 1000, 100);

      consumer.disconnect();
      consumer.close();
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testSharedSubscriptionQueueRemoval() throws Exception {
      final String TOPIC = "myTopic";
      final String SUB_NAME = "myShare";
      final String SHARED_SUB = MQTTUtil.SHARED_SUBSCRIPTION_PREFIX + SUB_NAME + "/" + TOPIC;
      ReusableLatch ackLatch = new ReusableLatch(1);

      MqttCallback mqttCallback = new DefaultMqttCallback() {
         @Override
         public void messageArrived(String topic, org.eclipse.paho.mqttv5.common.MqttMessage message) throws Exception {
            ackLatch.countDown();
         }
      };

      // create consumer 1
      MqttClient consumer1 = createPahoClient("consumer1");
      consumer1.connect();
      consumer1.setCallback(mqttCallback);
      consumer1.subscribe(SHARED_SUB, 1);

      // create consumer 2
      MqttClient consumer2 = createPahoClient("consumer2");
      consumer2.connect();
      consumer2.setCallback(mqttCallback);
      consumer2.subscribe(SHARED_SUB, 1);

      // verify there are 2 consumers on the subscription queue
      Queue sharedSubQueue = server.locateQueue(SUB_NAME.concat(".").concat(TOPIC));
      assertNotNull(sharedSubQueue);
      assertEquals(TOPIC, sharedSubQueue.getAddress().toString());
      assertEquals(2, sharedSubQueue.getConsumerCount());

      // send a message
      MqttClient producer = createPahoClient("producer");
      producer.connect();
      producer.publish(TOPIC, new byte[0], 1, false);

      // ensure one of the consumers receives the message
      assertTrue(ackLatch.await(2, TimeUnit.SECONDS));

      // disconnect the first consumer
      consumer1.disconnect();

      // verify there is 1 consumer on the subscription queue
      sharedSubQueue = server.locateQueue(SUB_NAME.concat(".").concat(TOPIC));
      assertNotNull(sharedSubQueue);
      assertEquals(TOPIC, sharedSubQueue.getAddress().toString());
      assertEquals(1, sharedSubQueue.getConsumerCount());

      // send a message and ensure the remaining consumer receives it
      ackLatch.countUp();
      producer.publish(TOPIC, new byte[0], 1, false);
      assertTrue(ackLatch.await(2, TimeUnit.SECONDS));

      // reconnect previous consumer
      consumer1.connect();
      consumer1.setCallback(mqttCallback);
      consumer1.subscribe(SHARED_SUB, 1);

      // send a message and ensure one of the consumers receives it
      ackLatch.countUp();
      producer.publish(TOPIC, new byte[0], 1, false);
      assertTrue(ackLatch.await(2, TimeUnit.SECONDS));

      // sanity send using fqqn as we can know the name of a shared sub
      ackLatch.countUp();
      producer.publish(TOPIC + "::" + SUB_NAME + "/" + TOPIC, new byte[0], 1, false);
      assertTrue(ackLatch.await(2, TimeUnit.SECONDS));

      producer.disconnect();
      producer.close();
      consumer1.disconnect();
      consumer1.close();
      consumer2.disconnect();
      consumer2.close();

      // verify the shared subscription queue is removed after all the subscribers disconnect
      Wait.assertTrue(() -> server.locateQueue(SUB_NAME.concat(".").concat(TOPIC)) == null, 2000, 100);
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testAutoDeleteAddressWithWildcardSubscription() throws Exception {
      String prefix = "topic";
      server.getAddressSettingsRepository().addMatch(prefix + ".#", new AddressSettings().setAutoDeleteAddresses(true).setAutoDeleteAddressesSkipUsageCheck(true));
      String topic = prefix + "/#";
      final int MESSAGE_COUNT = 100;
      final CountDownLatch latch = new CountDownLatch(MESSAGE_COUNT);

      MqttClient consumer = createPahoClient("consumer");
      consumer.connect();
      consumer.subscribe(topic, AT_LEAST_ONCE);
      consumer.setCallback(new LatchedMqttCallback(latch));

      MqttClient producer = createPahoClient("producer");
      producer.connect();

      List<String> addresses = new ArrayList<>();
      for (int i = 0; i < MESSAGE_COUNT; i++) {
         String address = prefix + "/" + RandomUtil.randomUUIDString();
         addresses.add(address.replace('/', '.'));
         producer.publish(address, new MqttMessage());
      }
      producer.disconnect();
      producer.close();

      assertTrue(latch.await(2, TimeUnit.SECONDS));

      for (String address : addresses) {
         assertNotNull(server.getAddressInfo(SimpleString.of(address)));
      }

      PostOfficeTestAccessor.sweepAndReapAddresses((PostOfficeImpl) server.getPostOffice());

      for (String address : addresses) {
         assertNull(server.getAddressInfo(SimpleString.of(address)));
      }

      consumer.disconnect();
      consumer.close();
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testConnectionStealingDisabled() throws Exception {
      setAcceptorProperty("allowLinkStealing=false");
      final String CLIENT_ID = RandomUtil.randomUUIDString();

      MqttClient client = createPahoClient(CLIENT_ID);
      client.connect();

      MqttClient client2 = createPahoClient(CLIENT_ID);
      try {
         client2.connect();
         fail("Should have thrown an exception on connect due to disabled link stealing");
      } catch (Exception e) {
         // ignore expected exception
      }

      // only 1 session should exist
      Wait.assertEquals(1, () -> getSessionStates().size(), 2000, 100);
      assertNotNull(getSessionStates().get(CLIENT_ID));

      assertTrue(client.isConnected());

      client.disconnect();
      client.close();
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testConnectionStealingOnMultipleAcceptors() throws Exception {
      int secondaryPort = 1884;
      final String CLIENT_ID = RandomUtil.randomUUIDString();

      server.getRemotingService().createAcceptor(RandomUtil.randomUUIDString(), "tcp://localhost:" + secondaryPort);
      server.getRemotingService().startAcceptors();

      MqttClient client = createPahoClient(CLIENT_ID);
      client.connect();

      MqttClient client2 = createPahoClient(CLIENT_ID, secondaryPort);
      client2.connect();

      // only 1 session should exist
      Wait.assertEquals(1, () -> getSessionStates().size(), 2000, 100);
      assertNotNull(getSessionStates().get(CLIENT_ID));

      Wait.assertFalse(() -> client.isConnected(), 2000, 100);

      client.close();
      client2.disconnect();
      client2.close();
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testConnectionStealingDisabledOnMultipleAcceptors() throws Exception {
      int secondaryPort = 1884;
      final String CLIENT_ID = RandomUtil.randomUUIDString();

      server.getRemotingService().createAcceptor(RandomUtil.randomUUIDString(), "tcp://localhost:" + secondaryPort + "?allowLinkStealing=false");
      server.getRemotingService().startAcceptors();

      MqttClient client = createPahoClient(CLIENT_ID);
      client.connect();

      MqttClient client2 = createPahoClient(CLIENT_ID, secondaryPort);
      try {
         client2.connect();
         fail("Should have thrown an exception on connect due to disabled link stealing");
      } catch (Exception e) {
         // ignore expected exception
      }

      // only 1 session should exist
      Wait.assertEquals(1, () -> getSessionStates().size(), 2000, 100);
      assertNotNull(getSessionStates().get(CLIENT_ID));

      assertTrue(client.isConnected());

      client.disconnect();
      client.close();
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testQueueCleanedUpOnConsumerFail() throws Exception {
      final String topic = getName();
      final String clientID = getName();

      // force the creation of the consumer to fail
      server.getAddressSettingsRepository().addMatch(topic, new AddressSettings().setDefaultMaxConsumers(0));

      MqttClient client = createPahoClient(clientID);
      client.connect();
      try {
         client.subscribe(topic, 1);
      } catch (Exception e) {
         // ignore
      }

      Wait.assertTrue(() -> getSubscriptionQueue(topic, clientID) == null, 2000, 100);

      if (client.isConnected()) {
         client.disconnect();
      }
      client.close();
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testSubscriptionQueueName() throws Exception {
      final String topic = "a/b";
      final String clientID = "myClientID";

      MqttClient client = createPahoClient(clientID);
      client.connect();
      client.subscribe(topic, 1);
      Wait.assertTrue(() -> getSubscriptionQueue(topic, clientID) != null, 2000, 100);
      client.disconnect();
      client.close();
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testSubscriptionQueueCreatedWhenAutoCreateDisabled() throws Exception {
      final String topic = "a/b";
      final String clientID = "myClientID";
      server.getAddressSettingsRepository().getMatch(topic).setAutoCreateQueues(false);

      MqttClient client = createPahoClient(clientID);
      client.connect();
      client.subscribe(topic, 1);
      Wait.assertTrue(() -> getSubscriptionQueue(topic, clientID) != null, 2000, 100);
      client.disconnect();
      client.close();
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testSessionDisconnectWithFailure() throws Exception {
      testSessionDisconnect(true);
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testSessionDisconnectWithoutFailure() throws Exception {
      testSessionDisconnect(false);
   }

   private void testSessionDisconnect(boolean failure) throws Exception {
      AtomicBoolean beforeCloseFailed = new AtomicBoolean(!failure);
      AtomicBoolean afterCloseFailed = new AtomicBoolean(!failure);
      server.registerBrokerPlugin(new ActiveMQServerSessionPlugin() {
         @Override
         public void beforeCloseSession(ServerSession session, boolean failed) throws ActiveMQException {
            beforeCloseFailed.set(failed);
         }

         @Override
         public void afterCloseSession(ServerSession session, boolean failed) throws ActiveMQException {
            afterCloseFailed.set(failed);
         }
      });
      MqttClient client = createPahoClient(getName());
      client.connect();
      MQTTProtocolManager protocolManager = getProtocolManager();
      MQTTSessionAccessor.disconnectSession(protocolManager.getStateManager().getSessionStateIfExists(getName()).getSession(), failure);
      Wait.assertEquals(failure, () -> beforeCloseFailed.get(), 2000, 50);
      Wait.assertEquals(failure, () -> afterCloseFailed.get(), 2000, 50);
      if (client.isConnected()) {
         try {
            client.disconnect();
         } catch (Exception e) {
            // ignore
         }
      }
      client.close();
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testFlowControlAfterDisconnect() throws Exception {
      final String topic = getName();
      final String clientId = "subscriber";

      // set up interceptor to block first PUBACK; this simulates a client that doesn't ack the QoS 1 message
      CountDownLatch interceptorBlockedLatch = new CountDownLatch(1);
      CountDownLatch pendingCountCheckLatch = new CountDownLatch(1);
      MQTTInterceptor incomingInterceptor = (packet, connection) -> {
         if (packet.fixedHeader().messageType() == MqttMessageType.PUBACK && interceptorBlockedLatch.getCount() > 0) {
            interceptorBlockedLatch.countDown();
            try {
               // as soon as we return false here the broker will disconnect the client which will trigger a clean-up
               // but we want to perform a check before that happens
               pendingCountCheckLatch.await(2000, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
               // ignore
            }
            return false;
         }
         return true;
      };
      server.getRemotingService().addIncomingInterceptor(incomingInterceptor);

      // set up subscriber
      CountDownLatch subscriberLatch = new CountDownLatch(1);
      MqttClient subscriber = createPahoClient(clientId);
      MqttConnectionOptions options = new MqttConnectionOptions();
      options.setReceiveMaximum(1);
      options.setCleanStart(false);
      options.setSessionExpiryInterval(9999L);
      subscriber.setCallback(new LatchedMqttCallback(subscriberLatch));
      subscriber.connect(options);
      subscriber.subscribe(topic, AT_LEAST_ONCE);
      Queue subscriptionQueue = getSubscriptionQueue(topic, clientId);
      assertNotNull(subscriptionQueue);
      MQTTSessionState mqttSessionState = getSessionStates().get(clientId);
      assertNotNull(mqttSessionState);
      assertTrue(mqttSessionState.isAttached());
      assertEquals(1L, subscriptionQueue.getConsumerCount());

      // publish message
      MqttClient producer = createPahoClient("producer");
      producer.connect();
      producer.publish(topic, "myMessage".getBytes(StandardCharsets.UTF_8), 1, false);
      Wait.assertEquals(1L, () -> subscriptionQueue.getMessageCount(), 2000, 50);
      Wait.assertEquals(1L, () -> subscriptionQueue.getMessagesAdded(), 2000, 50);

      // ensure subscriber got message and ack was blocked
      assertTrue(subscriberLatch.await(500, TimeUnit.MILLISECONDS));
      assertTrue(interceptorBlockedLatch.await(500, TimeUnit.MILLISECONDS));
      Wait.assertEquals(1L, () -> mqttSessionState.getSendQuota(), 2000, 10);
      pendingCountCheckLatch.countDown();

      // disconnect subscriber
      try {
         subscriber.disconnect();
      } catch (Exception e) {
         // ignore
      }
      Wait.assertFalse(() -> mqttSessionState.isAttached(), 2000, 50);
      assertEquals(0, mqttSessionState.getSendQuota());
      assertEquals(1L, subscriptionQueue.getMessageCount());
      assertEquals(0L, subscriptionQueue.getMessagesAcknowledged());
      assertEquals(0L, subscriptionQueue.getConsumerCount());

      // reconnect subscriber w/same options as before
      subscriberLatch = new CountDownLatch(1);
      subscriber.setCallback(new LatchedMqttCallback(subscriberLatch));
      subscriber.connect(options);
      assertTrue(mqttSessionState.isAttached());
      subscriber.subscribe(topic, AT_LEAST_ONCE);
      assertEquals(1L, subscriptionQueue.getConsumerCount());

      // ensure subscriber got message and ack received successfully
      assertTrue(subscriberLatch.await(500, TimeUnit.MILLISECONDS));
      Wait.assertEquals(1L, () -> subscriptionQueue.getMessagesAcknowledged(), 2000, 50);
      Wait.assertEquals(0L, () -> subscriptionQueue.getMessageCount(), 2000, 50);
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testLoadOnSubscriptionPersistence() throws Exception {
      String topic = RandomUtil.randomUUIDString();
      int numberOfThreads = 250;
      AtomicBoolean failed = new AtomicBoolean(false);
      ExecutorService executorService = Executors.newFixedThreadPool(numberOfThreads);
      runAfter(executorService::shutdownNow);

      CountDownLatch latch = new CountDownLatch(numberOfThreads);

      for (int i = 0; i < numberOfThreads; i++) {
         executorService.submit(() -> {
            MqttClient subscriber = null;
            try {
               subscriber = createPahoClient(RandomUtil.randomUUIDString());
               subscriber.connect();
               subscriber.subscribe(topic, AT_LEAST_ONCE);
               subscriber.unsubscribe(topic);
            } catch (MqttException e) {
               logger.error(e.getMessage(), e);
               failed.set(true);
            } finally {
               if (subscriber != null) {
                  try {
                     subscriber.disconnect();
                     subscriber.close();
                  } catch (MqttException e) {
                     // ignore
                  }
               }
               latch.countDown();
            }
         });
      }

      assertTrue(latch.await(1, TimeUnit.MINUTES), "not all tasks finished");
      assertFalse(failed.get());
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testSessionCount() throws Exception {
      MqttClient subscriber = createPahoClient("subscriber");
      subscriber.connect();
      MqttClient producer = createPahoClient("producer");
      producer.connect();
      assertEquals(2, server.getActiveMQServerControl().getSessionCount());
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testSubscriptionQueueRoutingType() throws Exception {
      String topic = getName();
      String clientID = "myClientId";
      server.getAddressSettingsRepository().addMatch(topic, new AddressSettings().setDefaultQueueRoutingType(RoutingType.ANYCAST));

      MqttClient subscriber = createPahoClient(clientID);
      subscriber.connect();
      subscriber.subscribe(topic, AT_LEAST_ONCE);
      // ensure the subscription queue uses multicast even though the default is anycast
      assertEquals(RoutingType.MULTICAST, getSubscriptionQueue(topic, clientID).getRoutingType());
   }

   /**
    * This test stresses the synchronization between the broker sending the CONNACK and starting the SubscriptionManager
    * and the client sending a SUBSCRIBE. The session survives each DISCONNECT so every reconnect resumes the existing
    * session and its subscriptions are restarted by the broker.
    */
   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testConcurrentReconnectAndResubscribeWithPersistentSession() throws Exception {
      testConcurrentReconnectAndResubscribe(false, 300L);
   }

   /**
    * Same as {@link #testConcurrentReconnectAndResubscribeWithPersistentSession()}, but using a clean start with a
    * session expiry interval of 0. This means the broker tears the whole session down (including deleting all the
    * subscription queues) on every DISCONNECT while the client is already reconnecting and resubscribing.
    */
   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testConcurrentReconnectAndResubscribeWithCleanStart() throws Exception {
      testConcurrentReconnectAndResubscribe(true, 0L);
   }

   private void testConcurrentReconnectAndResubscribe(boolean cleanStart, long sessionExpiryInterval) throws Exception {
      final int clientCount = 50;
      final int subsPerClient = 50;
      final int resubscribeCount = 10;
      AtomicBoolean failed = new AtomicBoolean(false);
      ExecutorService executorService = Executors.newFixedThreadPool(clientCount);
      runAfter(executorService::shutdownNow);
      CountDownLatch latch = new CountDownLatch(clientCount);
      Set<String> unfinished = ConcurrentHashMap.newKeySet();

      for (int c = 0; c < clientCount; c++) {
         final String clientId = "client-" + c;
         final int clientIndex = c;
         unfinished.add(clientId);
         executorService.submit(() -> {
            MqttClient client = null;
            try {
               client = createPahoClient(clientId);
               client.setTimeToWait(CLIENT_TIME_TO_WAIT_MS);
               MqttConnectionOptions options = new MqttConnectionOptionsBuilder()
                  .cleanStart(cleanStart)
                  .sessionExpiryInterval(sessionExpiryInterval)
                  .build();

               MqttSubscription[] subs = new MqttSubscription[subsPerClient];
               for (int s = 0; s < subsPerClient; s++) {
                  subs[s] = new MqttSubscription("topic/" + clientIndex + "/" + s, AT_LEAST_ONCE);
               }

               for (int i = 0; i < resubscribeCount; i++) {
                  connectSafely(client, options);
                  client.subscribe(subs);
                  disconnectSafely(client);
               }
               client.close();
            } catch (Exception e) {
               logger.error("Client {} failed: {}", clientId, e.getMessage(), e);
               failed.set(true);
            } finally {
               if (client != null) {
                  try {
                     client.disconnect();
                     client.close();
                  } catch (MqttException e) {
                     // ignore
                  }
               }
               unfinished.remove(clientId);
               latch.countDown();
            }
         });
      }

      assertTrue(latch.await(CLIENT_COMPLETION_TIMEOUT_SEC, TimeUnit.SECONDS), "these clients never finished: " + unfinished);
      assertFalse(failed.get(), "at least one client failed; see the logged errors");
   }

   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testPublishWithDelimiterInTopicNameAndWildcardSubscription() throws Exception {
      CountDownLatch latch = new CountDownLatch(1);
      MqttClient subscriber = createPahoClient("subscriber");
      subscriber.connect();
      subscriber.setCallback(new LatchedMqttCallback(latch));
      subscriber.subscribe("prefix/+", AT_LEAST_ONCE);

      MqttClient producer = createPahoClient("producer");
      producer.connect();
      producer.publish("prefix/a.b", "myMessage".getBytes(StandardCharsets.UTF_8), 1, false);

      assertTrue(latch.await(500, TimeUnit.MILLISECONDS));
   }

   /**
    * A spec-compliant client can never reuse a packet ID whose QoS 2 handshake is still in-flight, so the "reused packet
    * ID" path (DUP flag not set) can't be reproduced with a normal client. Instead, seed the broker's PUBLISH cache with
    * the packet ID the client is about to use to simulate a non-compliant client that resumed its session without
    * preserving its outgoing QoS 2 state. The broker must treat the fresh (DUP=0) PUBLISH as a duplicate and log a WARN
    * because the new message is silently dropped.
    */
   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testDuplicateQoS2PublishWithReusedPacketIdLogsWarning() throws Exception {
      final String TOPIC = RandomUtil.randomUUIDString();
      final String CLIENT_ID = "publisher";
      // Paho assigns packet ID 1 to the first QoS > 0 message sent on a fresh connection
      final int PACKET_ID = 1;

      server.createQueue(QueueConfiguration.of(TOPIC)
                            .setAddress(TOPIC)
                            .setRoutingType(RoutingType.MULTICAST)
                            .setDurable(true));

      MqttClient publisher = createPahoClient(CLIENT_ID);
      publisher.connect(new MqttConnectionOptionsBuilder().cleanStart(false).sessionExpiryInterval(300L).build());

      // Seed the broker's PUBLISH cache with the packet ID the client is about to use.
      SimpleString cacheName = PacketIdCache.getCacheName(server.getInternalNamingPrefix(), CLIENT_ID, PacketIdCache.TYPE.PUBLISH);
      DuplicateIDCache pubCache = server.getPostOffice().getDuplicateIDCache(cacheName, MQTTUtil.TWO_BYTE_INT_MAX);
      pubCache.addToCache(ByteUtil.intToBytes(PACKET_ID), null);

      try (AssertionLoggerHandler loggerHandler = new AssertionLoggerHandler()) {
         // Fresh (DUP=0) PUBLISH reusing the cached packet ID; blocks until the QoS 2 handshake completes
         publisher.publish(TOPIC, RandomUtil.randomBytes(), EXACTLY_ONCE, false);

         assertTrue(loggerHandler.findText("AMQ834009"), "expected WARN for reused packet ID");
         assertFalse(loggerHandler.findText("AMQ834017"), "did not expect the retransmit INFO message");
      }

      // The "new" message was silently dropped as a duplicate; nothing was delivered to the queue
      assertEquals(0L, server.locateQueue(TOPIC).getMessageCount());

      publisher.disconnect();
      publisher.close();
   }

   /**
    * Companion to {@link #testDuplicateQoS2PublishWithReusedPacketIdLogsWarning()}. With the
    * {@code rejectUnexpectedDuplicatePacketId} setting enabled the broker must respond to the DUP=0 reused-packet-ID
    * case with a {@code PUBREC} reason code of {@code 0x91} (i.e. "Packet Identifier in use") instead of {@code 0x00}
    * (i.e. "Success").
    */
   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testDuplicateQoS2PublishWithReusedPacketIdRejected() throws Exception {
      setAcceptorProperty("rejectUnexpectedDuplicatePacketId=true");

      final String TOPIC = RandomUtil.randomUUIDString();
      final String CLIENT_ID = "publisher";
      // Paho assigns packet ID 1 to the first QoS > 0 message sent on a fresh connection
      final int PACKET_ID = 1;

      server.createQueue(QueueConfiguration.of(TOPIC)
                            .setAddress(TOPIC)
                            .setRoutingType(RoutingType.MULTICAST)
                            .setDurable(true));

      // capture the reason code of the outgoing PUBREC
      AtomicInteger pubRecReasonCode = new AtomicInteger(-1);
      CountDownLatch pubRecLatch = new CountDownLatch(1);
      MQTTInterceptor outgoingInterceptor = (packet, connection) -> {
         if (packet.fixedHeader().messageType() == MqttMessageType.PUBREC && packet.variableHeader() instanceof MqttPubReplyMessageVariableHeader header) {
            pubRecReasonCode.set(header.reasonCode() & 0xFF);
            pubRecLatch.countDown();
         }
         return true;
      };
      server.getRemotingService().addOutgoingInterceptor(outgoingInterceptor);

      MqttClient publisher = createPahoClient(CLIENT_ID);
      publisher.connect(new MqttConnectionOptionsBuilder().cleanStart(false).sessionExpiryInterval(300L).build());

      // Seed the broker's PUBLISH cache with the packet ID the client is about to use.
      SimpleString cacheName = PacketIdCache.getCacheName(server.getInternalNamingPrefix(), CLIENT_ID, PacketIdCache.TYPE.PUBLISH);
      DuplicateIDCache pubCache = server.getPostOffice().getDuplicateIDCache(cacheName, MQTTUtil.TWO_BYTE_INT_MAX);
      pubCache.addToCache(ByteUtil.intToBytes(PACKET_ID), null);

      try (AssertionLoggerHandler loggerHandler = new AssertionLoggerHandler()) {
         // Fresh (DUP=0) PUBLISH reusing the cached packet ID; the broker rejects it so Paho reports the reason code
         try {
            publisher.publish(TOPIC, RandomUtil.randomBytes(), EXACTLY_ONCE, false);
            fail("expected the publish to fail with a 'packet identifier in use' reason code");
         } catch (MqttException e) {
            assertEquals(MQTTReasonCodes.PACKET_IDENTIFIER_IN_USE & 0xFF, e.getReasonCode(), "expected reason code 0x91");
         }

         assertTrue(loggerHandler.findText("AMQ834009"), "expected WARN for reused packet ID");
      }

      assertTrue(pubRecLatch.await(2, TimeUnit.SECONDS), "expected a PUBREC to be sent");
      assertEquals(MQTTReasonCodes.PACKET_IDENTIFIER_IN_USE & 0xFF, pubRecReasonCode.get(), "expected PUBREC reason code 0x91");

      // The "new" message was silently dropped as a duplicate; nothing was delivered to the queue
      assertEquals(0L, server.locateQueue(TOPIC).getMessageCount());

      try {
         publisher.disconnect();
      } catch (MqttException e) {
         // the client may already be disconnected as a result of the rejected publish
      }
      publisher.close();
   }

   /**
    * A session's state must remain registered with the {@code MQTTStateManager} until its clean-up is complete.
    */
   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testSessionStateRemovedOnlyAfterCleanUp() throws Exception {
      final String CLIENT_ID = RandomUtil.randomUUIDString();
      final String TOPIC = getTopicName();
      final CountDownLatch cleanUpStarted = new CountDownLatch(1);
      final CountDownLatch allowCleanUp = new CountDownLatch(1);

      server.registerBrokerPlugin(new ActiveMQServerQueuePlugin() {
         @Override
         public void beforeDestroyQueue(Queue queue, SecurityAuth session, boolean checkConsumerCount, boolean removeConsumers, boolean autoDeleteAddress) {
            if (queue.getName().toString().startsWith(CLIENT_ID)) {
               cleanUpStarted.countDown();
               try {
                  allowCleanUp.await(DEFAULT_TIMEOUT_SEC, TimeUnit.SECONDS);
               } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
               }
            }
         }
      });

      // a clean start means a session expiry interval of 0 which means the session is cleaned up on DISCONNECT
      MqttClient client = createPahoClient(CLIENT_ID);
      client.connect();
      client.subscribe(TOPIC, AT_LEAST_ONCE);
      assertTrue(getSessionStates().containsKey(CLIENT_ID));

      // the cleanup triggered by the DISCONNECT will block while deleting the subscription queue
      client.disconnect();
      assertTrue(cleanUpStarted.await(DEFAULT_TIMEOUT_SEC, TimeUnit.SECONDS), "session clean-up never started");

      /*
       * The session is now detached with a session expiry interval of 0 so the periodic session scan will try to remove
       * its state, but it must not do so while the cleanup is still in flight.
       */
      try {
         assertFalse(Wait.waitFor(() -> !getSessionStates().containsKey(CLIENT_ID), 1000, 50), "session state was removed before its clean-up completed");
      } finally {
         allowCleanUp.countDown();
      }

      Wait.assertTrue(() -> !getSessionStates().containsKey(CLIENT_ID), 2000, 50);
      Wait.assertTrue(() -> getSubscriptionQueue(TOPIC, CLIENT_ID) == null, 2000, 50);

      client.close();
   }

   /**
    * A client reconnecting with the same client ID must not be able to attach to a session state which is in the middle
    * of being cleaned up by the periodic session scan.
    */
   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testNoAttachToSessionStateBeingCleanedUp() throws Exception {
      final String CLIENT_ID = RandomUtil.randomUUIDString();
      final String TOPIC = getTopicName();
      final CountDownLatch cleanUpStarted = new CountDownLatch(1);
      final CountDownLatch allowCleanUp = new CountDownLatch(1);

      server.registerBrokerPlugin(new ActiveMQServerQueuePlugin() {
         @Override
         public void beforeDestroyQueue(Queue queue, SecurityAuth session, boolean checkConsumerCount, boolean removeConsumers, boolean autoDeleteAddress) {
            if (queue.getName().toString().startsWith(CLIENT_ID)) {
               cleanUpStarted.countDown();
               try {
                  allowCleanUp.await(DEFAULT_TIMEOUT_SEC, TimeUnit.SECONDS);
               } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
               }
            }
         }
      });

      MqttConnectionOptions options = new MqttConnectionOptionsBuilder()
         .cleanStart(false)
         .sessionExpiryInterval(1L)
         .build();

      // the session outlives the DISCONNECT so it is the periodic scan which expires it and cleans it up
      MqttClient client = createPahoClient(CLIENT_ID);
      client.connect(options);
      client.subscribe(TOPIC, AT_LEAST_ONCE);
      client.disconnect();
      client.close();

      assertTrue(cleanUpStarted.await(DEFAULT_TIMEOUT_SEC, TimeUnit.SECONDS), "session clean-up never started");

      // reconnect with the same client ID while the scan's clean-up is still in flight
      final AtomicReference<Exception> reconnectFailure = new AtomicReference<>();
      MqttClient reconnected = createPahoClient(CLIENT_ID);
      Thread reconnector = new Thread(() -> {
         try {
            reconnected.connect(options);
            reconnected.subscribe(TOPIC, AT_LEAST_ONCE);
         } catch (Exception e) {
            reconnectFailure.set(e);
         }
      });
      reconnector.start();

      try {
         assertFalse(Wait.waitFor(() -> {
            MQTTSessionState state = getSessionStates().get(CLIENT_ID);
            return state != null && state.isAttached();
         }, 2000, 50), "client attached to a session state which was still being cleaned up");
      } finally {
         allowCleanUp.countDown();
      }

      reconnector.join(TimeUnit.SECONDS.toMillis(DEFAULT_TIMEOUT_SEC));
      assertNull(reconnectFailure.get(), () -> "reconnect failed: " + reconnectFailure.get());
      Wait.assertTrue(() -> getSubscriptionQueue(TOPIC, CLIENT_ID) != null, 2000, 50);

      reconnected.disconnect();
      reconnected.close();
   }
   /**
    * Two CONNECTs using the same client ID must not both be able to claim it. If they can then they attach to the same
    * session state, and when the loser's connection goes away its clean-up deletes the subscription queues of the
    * connection which took the client ID over.
    */
   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testConcurrentConnectsWithSameClientId() throws Exception {
      final String CLIENT_ID = RandomUtil.randomUUIDString();
      final String TOPIC = getTopicName();
      final int connectorsPerRound = 4;
      final int rounds = 4;

      MqttClient publisher = createPahoClient(RandomUtil.randomUUIDString());
      publisher.setTimeToWait(CLIENT_TIME_TO_WAIT_MS);
      publisher.connect();

      MqttConnectionOptions options = new MqttConnectionOptionsBuilder()
         .cleanStart(false)
         .sessionExpiryInterval(300L)
         .connectionTimeout(5)
         .build();

      for (int round = 0; round < rounds; round++) {
         final CountDownLatch startLine = new CountDownLatch(1);
         final List<MqttClient> clients = new ArrayList<>();
         final List<Thread> threads = new ArrayList<>();

         for (int i = 0; i < connectorsPerRound; i++) {
            final MqttClient client = createPahoClient(CLIENT_ID);
            client.setTimeToWait(CLIENT_TIME_TO_WAIT_MS);
            clients.add(client);
            Thread thread = new Thread(() -> {
               try {
                  startLine.await();
                  client.connect(options);
               } catch (Exception e) {
                  // losing the client ID to another connection is a legitimate outcome here
               }
            });
            threads.add(thread);
            thread.start();
         }

         startLine.countDown();
         for (Thread thread : threads) {
            thread.join(TimeUnit.SECONDS.toMillis(CLIENT_COMPLETION_TIMEOUT_SEC));
            assertFalse(thread.isAlive(), "a connector never returned from connect() in round " + round);
         }

         // exactly one connection may be left holding the client ID
         Wait.assertTrue(() -> clients.stream().filter(MqttClient::isConnected).count() == 1, 5000, 50);
         MqttClient survivor = clients.stream().filter(MqttClient::isConnected).findFirst().orElseThrow();

         /*
          * The surviving connection must still be able to subscribe and receive, i.e. no connection which lost the
          * client ID took its subscription queue with it on the way out.
          */
         CountDownLatch received = new CountDownLatch(1);
         survivor.setCallback(new LatchedMqttCallback(received));
         survivor.subscribe(TOPIC, AT_LEAST_ONCE);
         MqttMessage message = new MqttMessage(RandomUtil.randomBytes(32));
         message.setQos(AT_LEAST_ONCE);
         publisher.publish(TOPIC, message);
         assertTrue(received.await(MESSAGE_TIMEOUT_SEC, TimeUnit.SECONDS), "the surviving client received no message in round " + round);

         survivor.disconnect();
         for (MqttClient client : clients) {
            client.close(true);
         }
      }

      publisher.disconnect();
      publisher.close();
   }
}
