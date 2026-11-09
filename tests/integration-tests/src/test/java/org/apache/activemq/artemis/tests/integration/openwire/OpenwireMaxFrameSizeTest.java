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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import javax.jms.Connection;
import javax.jms.DeliveryMode;
import javax.jms.Destination;
import javax.jms.JMSException;
import javax.jms.MessageProducer;
import javax.jms.Session;
import javax.jms.TextMessage;

import org.apache.activemq.artemis.api.core.QueueConfiguration;
import org.apache.activemq.artemis.api.core.RoutingType;
import org.apache.activemq.artemis.api.core.SimpleString;
import org.apache.activemq.artemis.api.core.TransportConfiguration;
import org.apache.activemq.artemis.core.config.Configuration;
import org.apache.activemq.artemis.core.config.impl.ConfigurationImpl;
import org.apache.activemq.artemis.core.server.Queue;
import org.apache.activemq.artemis.utils.Wait;
import org.apache.activemq.command.ActiveMQDestination;
import org.apache.activemq.command.ActiveMQTopic;
import org.apache.activemq.command.ConnectionId;
import org.apache.activemq.command.ConnectionInfo;
import org.apache.activemq.command.ProducerId;
import org.apache.activemq.command.ProducerInfo;
import org.apache.activemq.command.RemoveInfo;
import org.apache.activemq.command.Response;
import org.apache.activemq.command.SessionId;
import org.apache.activemq.command.SessionInfo;
import org.apache.activemq.command.ShutdownInfo;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class OpenwireMaxFrameSizeTest extends BasicOpenWireTest {

   private final int MAX_INITIAL_FRAME_SIZE = 4096;
   private final int MAX_FRAME_SIZE = 8192;

   @Override
   @BeforeEach
   public void setUp() throws Exception {
      realStore = false;
      enableSecurity = false;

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
               new HashMap<>(), "netty", Map.of("openwireInitialMaxFrameSize", MAX_INITIAL_FRAME_SIZE,
                                                "openwireMaxFrameSize", MAX_FRAME_SIZE)));
      } else {
         // if we're in-vm it's a waste to resolve protocols since they'll never be used
         configuration.setResolveProtocols(false);
      }

      return configuration;
   }

   @Test
   public void testRejectedConnectionInfoThatExceedsMaxInitialFrameSize() throws Exception {
      final String bigUser = "A".repeat(MAX_INITIAL_FRAME_SIZE);

      final ConnectionInfo connectionInfo = new ConnectionInfo();
      connectionInfo.setConnectionId(new ConnectionId("test:1"));
      connectionInfo.setClientId(UUID.randomUUID().toString());
      connectionInfo.setUserName(bigUser);
      connectionInfo.setPassword("test");
      connectionInfo.setResponseRequired(true);

      try (OpenwireTestClient client = new OpenwireTestClient(OWHOST, OWPORT)) {
         client.connect().get(2, TimeUnit.SECONDS);
         client.send(connectionInfo).get(20, TimeUnit.SECONDS);

         assertNull(client.getLastError());

         client.awaitRemoteClose(2, TimeUnit.SECONDS);
      }
   }

   @Test
   public void testRejectedProducerInfoThatExceedsMaxFrameSize() throws Exception {
      final ConnectionId connectionId = new ConnectionId("test:1");

      final ConnectionInfo connectionInfo = new ConnectionInfo();
      connectionInfo.setConnectionId(new ConnectionId(connectionId));
      connectionInfo.setClientId(UUID.randomUUID().toString());
      connectionInfo.setUserName("test");
      connectionInfo.setPassword("test");
      connectionInfo.setResponseRequired(true);

      final SessionId sessionId = new SessionId(connectionId, 1);
      final SessionInfo sessionInfo = new SessionInfo(sessionId);

      try (OpenwireTestClient client = new OpenwireTestClient(OWHOST, OWPORT)) {
         client.connect().get(2, TimeUnit.SECONDS);
         client.send(connectionInfo).get(20, TimeUnit.SECONDS);
         client.send(sessionInfo).get(20, TimeUnit.SECONDS);

         assertNull(client.getLastError());

         // Will encode to just over the max initial frame size but is under the max frame size
         // so it should not cause a transport exception
         final ActiveMQDestination destination = new ActiveMQTopic("A".repeat(MAX_INITIAL_FRAME_SIZE));

         final ProducerId producerId = new ProducerId(sessionId, 1);
         final ProducerInfo producerInfo = new ProducerInfo(producerId);

         producerInfo.setDestination(destination);
         producerInfo.setResponseRequired(true);

         final Response response = client.send(producerInfo).get(10, TimeUnit.SECONDS);

         assertFalse(response.isException());
         assertNull(client.getLastError());

         final RemoveInfo removeInfo = new RemoveInfo(connectionId);

         client.send(removeInfo).get(20, TimeUnit.SECONDS);
         client.send(new ShutdownInfo()).get(20, TimeUnit.SECONDS);

         client.awaitRemoteClose(5, TimeUnit.SECONDS);
      }

      try (OpenwireTestClient client = new OpenwireTestClient(OWHOST, OWPORT)) {
         client.connect().get(2, TimeUnit.SECONDS);
         client.send(connectionInfo).get(20, TimeUnit.SECONDS);
         client.send(sessionInfo).get(20, TimeUnit.SECONDS);

         assertNull(client.getLastError());

         // Will encode to just over the max frame size and should cause connection to fail
         final ActiveMQDestination destination = new ActiveMQTopic("A".repeat(MAX_FRAME_SIZE));

         final ProducerId producerId = new ProducerId(sessionId, 1);
         final ProducerInfo producerInfo = new ProducerInfo(producerId);

         producerInfo.setDestination(destination);
         producerInfo.setResponseRequired(true);

         final Response response = client.send(producerInfo).get(10, TimeUnit.SECONDS);

         assertTrue(response.isException());

         client.awaitRemoteClose(5, TimeUnit.SECONDS);
      }
   }

   @Test
   public void testMessageProducerFailsToSendMessageLargerThanMaxFrameSize() throws Exception {
      server.createQueue(QueueConfiguration.of(getTestMethodName()).setRoutingType(RoutingType.ANYCAST));

      Wait.assertTrue(() -> server.queueQuery(SimpleString.of(getTestMethodName())).isExists(), 1_000, 50);

      final Connection connection = factory.createConnection();
      final Session session = connection.createSession(false, Session.AUTO_ACKNOWLEDGE);
      final Destination destination = session.createQueue(getTestMethodName());

      runAfter(connection::close);

      final MessageProducer producer = session.createProducer(destination);
      final TextMessage messageA = session.createTextMessage("A".repeat(MAX_INITIAL_FRAME_SIZE));

      producer.setDeliveryMode(DeliveryMode.PERSISTENT);
      producer.send(messageA);

      final Queue subscriptionQueue = server.locateQueue(getTestMethodName());

      assertEquals(1, subscriptionQueue.getMessageCount());

      final TextMessage messageB = session.createTextMessage("A".repeat(MAX_FRAME_SIZE));

      try {
         producer.send(messageB);

         fail("Should not be able to exceed the frame size limit.");
      } catch (JMSException ex) {
         // Excepted to fail as message is over the frame size limit.
      }

      assertEquals(1, subscriptionQueue.getMessageCount());
   }

   @Test
   public void testMessageProducerDoesNotFailToSendMessageSmallerThanMaxFrameSize() throws Exception {
      server.createQueue(QueueConfiguration.of(getTestMethodName()).setRoutingType(RoutingType.ANYCAST));

      Wait.assertTrue(() -> server.queueQuery(SimpleString.of(getTestMethodName())).isExists(), 1_000, 50);

      final Connection connection = factory.createConnection();
      final Session session = connection.createSession(false, Session.AUTO_ACKNOWLEDGE);
      final Destination destination = session.createQueue(getTestMethodName());

      runAfter(connection::close);

      final MessageProducer producer = session.createProducer(destination);
      final TextMessage messageA = session.createTextMessage("A".repeat(MAX_INITIAL_FRAME_SIZE));

      producer.setDeliveryMode(DeliveryMode.PERSISTENT);
      producer.send(messageA);

      final Queue subscriptionQueue = server.locateQueue(getTestMethodName());

      assertEquals(1, subscriptionQueue.getMessageCount());

      final TextMessage messageB = session.createTextMessage("A".repeat(MAX_FRAME_SIZE / 2));

      try {
         producer.send(messageB);

         // Should not fail here with size under max frame size
      } catch (JMSException ex) {
         fail("Should not be fail for message under the max frame size.");
      }

      assertEquals(2, subscriptionQueue.getMessageCount());
   }
}
