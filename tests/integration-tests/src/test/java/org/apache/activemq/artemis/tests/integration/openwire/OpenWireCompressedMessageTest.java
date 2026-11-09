/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements. See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.activemq.artemis.tests.integration.openwire;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import javax.jms.BytesMessage;
import javax.jms.Connection;
import javax.jms.DeliveryMode;
import javax.jms.Destination;
import javax.jms.JMSException;
import javax.jms.MapMessage;
import javax.jms.MessageProducer;
import javax.jms.ObjectMessage;
import javax.jms.Session;
import javax.jms.StreamMessage;
import javax.jms.TextMessage;

import org.apache.activemq.ActiveMQConnection;
import org.apache.activemq.artemis.api.core.QueueConfiguration;
import org.apache.activemq.artemis.api.core.RoutingType;
import org.apache.activemq.artemis.api.core.SimpleString;
import org.apache.activemq.artemis.api.core.TransportConfiguration;
import org.apache.activemq.artemis.core.config.Configuration;
import org.apache.activemq.artemis.core.config.impl.ConfigurationImpl;
import org.apache.activemq.artemis.core.server.Queue;
import org.apache.activemq.artemis.utils.Wait;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class OpenWireCompressedMessageTest extends BasicOpenWireTest {

   private static final int CONFIGURED_MAX_INFLATED_SIZE = 1024;

   private final Random random = new Random();

   @Override
   @BeforeEach
   public void setUp() throws Exception {
      realStore = false;
      enableSecurity = false;
      random.setSeed(System.currentTimeMillis());

      super.setUp();
   }

   @Override
   protected Configuration createDefaultConfig(final int serverID, final boolean netty) throws Exception {
      ConfigurationImpl configuration = createBasicConfig(serverID).setJMXManagementEnabled(false)
                                                                   .addAcceptorConfiguration(
                                                                      new TransportConfiguration(INVM_ACCEPTOR_FACTORY, generateInVMParams(serverID), "invm"));

      if (netty) {
         configuration.addAcceptorConfiguration(
            new TransportConfiguration(NETTY_ACCEPTOR_FACTORY,
               new HashMap<>(), "netty", Map.of("openwireMaxInflatedMessageDataSize", CONFIGURED_MAX_INFLATED_SIZE)));
      } else {
         // if we're in-vm it's a waste to resolve protocols since they'll never be used
         configuration.setResolveProtocols(false);
      }

      return configuration;
   }

   // Generate random data not likely to compress very well.
   private byte[] generateRandomBytes(int size) {
      final byte[] result = new byte[size];

      random.nextBytes(result);

      return result;
   }

   // Generate random data not likely to compress very well.
   private String generateRandomText(int size) {
      final String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
      final StringBuilder sb = new StringBuilder();

      for (int i = 0; i < size; i++) {
         sb.append(alphabet.charAt(random.nextInt(alphabet.length())));
      }

      return sb.toString();
   }

   @Test
   public void testTextMessageThatInflatesBeyondConfiguredLimitFailsToSend() throws Exception {
      server.createQueue(QueueConfiguration.of(getTestMethodName()).setRoutingType(RoutingType.ANYCAST));

      Wait.assertTrue(() -> server.queueQuery(SimpleString.of(getTestMethodName())).isExists(), 1_000, 50);

      final Connection connection = factory.createConnection();

      ((ActiveMQConnection) connection).setUseCompression(true);

      final Session session = connection.createSession(false, Session.AUTO_ACKNOWLEDGE);
      final Destination destination = session.createQueue(getTestMethodName());

      runAfter(connection::close);

      final MessageProducer producer = session.createProducer(destination);
      final TextMessage messageA = session.createTextMessage(generateRandomText(CONFIGURED_MAX_INFLATED_SIZE / 2));

      producer.setDeliveryMode(DeliveryMode.PERSISTENT);
      producer.send(messageA);

      final Queue subscriptionQueue = server.locateQueue(getTestMethodName());

      assertEquals(1, subscriptionQueue.getMessageCount());

      final TextMessage messageB = session.createTextMessage(generateRandomText(CONFIGURED_MAX_INFLATED_SIZE * 2));

      try {
         producer.send(messageB);

         fail("Should fail to send message with payload that inflates beyond the configured limit");
      } catch (JMSException ex) {
         // Expected
      }

      assertEquals(1, subscriptionQueue.getMessageCount());
   }

   @Test
   public void testBytesMessageThatInflatesBeyondConfiguredLimitFailsToSend() throws Exception {
      server.createQueue(QueueConfiguration.of(getTestMethodName()).setRoutingType(RoutingType.ANYCAST));

      Wait.assertTrue(() -> server.queueQuery(SimpleString.of(getTestMethodName())).isExists(), 1_000, 50);

      final Connection connection = factory.createConnection();

      ((ActiveMQConnection) connection).setUseCompression(true);

      final Session session = connection.createSession(false, Session.AUTO_ACKNOWLEDGE);
      final Destination destination = session.createQueue(getTestMethodName());

      runAfter(connection::close);

      final MessageProducer producer = session.createProducer(destination);
      final BytesMessage messageA = session.createBytesMessage();

      messageA.writeBytes(generateRandomBytes(CONFIGURED_MAX_INFLATED_SIZE / 2));

      producer.setDeliveryMode(DeliveryMode.PERSISTENT);
      producer.send(messageA);

      final Queue subscriptionQueue = server.locateQueue(getTestMethodName());

      assertEquals(1, subscriptionQueue.getMessageCount());

      final BytesMessage messageB = session.createBytesMessage();

      messageB.writeBytes(generateRandomBytes(CONFIGURED_MAX_INFLATED_SIZE * 2));

      try {
         producer.send(messageB);

         fail("Should fail to send message with payload that inflates beyond the configured limit");
      } catch (JMSException ex) {
         // Expected
      }

      assertEquals(1, subscriptionQueue.getMessageCount());
   }

   @Test
   public void testStreamMessageThatInflatesBeyondConfiguredLimitFailsToSend() throws Exception {
      server.createQueue(QueueConfiguration.of(getTestMethodName()).setRoutingType(RoutingType.ANYCAST));

      Wait.assertTrue(() -> server.queueQuery(SimpleString.of(getTestMethodName())).isExists(), 1_000, 50);

      final Connection connection = factory.createConnection();

      ((ActiveMQConnection) connection).setUseCompression(true);

      final Session session = connection.createSession(false, Session.AUTO_ACKNOWLEDGE);
      final Destination destination = session.createQueue(getTestMethodName());

      runAfter(connection::close);

      final MessageProducer producer = session.createProducer(destination);
      final StreamMessage messageA = session.createStreamMessage();

      messageA.writeBytes(generateRandomBytes(CONFIGURED_MAX_INFLATED_SIZE / 2));

      producer.setDeliveryMode(DeliveryMode.PERSISTENT);
      producer.send(messageA);

      final Queue subscriptionQueue = server.locateQueue(getTestMethodName());

      assertEquals(1, subscriptionQueue.getMessageCount());

      final StreamMessage messageB = session.createStreamMessage();

      messageB.writeBytes(generateRandomBytes(CONFIGURED_MAX_INFLATED_SIZE * 2));

      try {
         producer.send(messageB);

         fail("Should fail to send message with payload that inflates beyond the configured limit");
      } catch (JMSException ex) {
         // Expected
      }

      assertEquals(1, subscriptionQueue.getMessageCount());
   }

   @Test
   public void testMapMessageThatInflatesBeyondConfiguredLimitFailsToSend() throws Exception {
      server.createQueue(QueueConfiguration.of(getTestMethodName()).setRoutingType(RoutingType.ANYCAST));

      Wait.assertTrue(() -> server.queueQuery(SimpleString.of(getTestMethodName())).isExists(), 1_000, 50);

      final Connection connection = factory.createConnection();

      ((ActiveMQConnection) connection).setUseCompression(true);

      final Session session = connection.createSession(false, Session.AUTO_ACKNOWLEDGE);
      final Destination destination = session.createQueue(getTestMethodName());

      runAfter(connection::close);

      final MessageProducer producer = session.createProducer(destination);
      final MapMessage messageA = session.createMapMessage();

      messageA.setString("string", generateRandomText(CONFIGURED_MAX_INFLATED_SIZE / 2));

      producer.setDeliveryMode(DeliveryMode.PERSISTENT);
      producer.send(messageA);

      final Queue subscriptionQueue = server.locateQueue(getTestMethodName());

      assertEquals(1, subscriptionQueue.getMessageCount());

      final MapMessage messageB = session.createMapMessage();

      messageB.setString("string", generateRandomText(CONFIGURED_MAX_INFLATED_SIZE * 2));

      try {
         producer.send(messageB);

         fail("Should fail to send message with payload that inflates beyond the configured limit");
      } catch (JMSException ex) {
         // Expected
      }

      assertEquals(1, subscriptionQueue.getMessageCount());
   }

   @Test
   public void testObjectMessageThatInflatesBeyondConfiguredLimitFailsToSend() throws Exception {
      server.createQueue(QueueConfiguration.of(getTestMethodName()).setRoutingType(RoutingType.ANYCAST));

      Wait.assertTrue(() -> server.queueQuery(SimpleString.of(getTestMethodName())).isExists(), 1_000, 50);

      final Connection connection = factory.createConnection();

      ((ActiveMQConnection) connection).setUseCompression(true);

      final Session session = connection.createSession(false, Session.AUTO_ACKNOWLEDGE);
      final Destination destination = session.createQueue(getTestMethodName());

      runAfter(connection::close);

      final MessageProducer producer = session.createProducer(destination);
      final ObjectMessage messageA = session.createObjectMessage();

      messageA.setObject(generateRandomText(CONFIGURED_MAX_INFLATED_SIZE / 2));

      producer.setDeliveryMode(DeliveryMode.PERSISTENT);
      producer.send(messageA);

      final Queue subscriptionQueue = server.locateQueue(getTestMethodName());

      assertEquals(1, subscriptionQueue.getMessageCount());

      final ObjectMessage messageB = session.createObjectMessage();

      messageB.setObject(generateRandomText(CONFIGURED_MAX_INFLATED_SIZE * 2));

      try {
         producer.send(messageB);

         fail("Should fail to send message with payload that inflates beyond the configured limit");
      } catch (JMSException ex) {
         // Expected
      }

      assertEquals(1, subscriptionQueue.getMessageCount());
   }
}
