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
package org.apache.activemq.artemis.jms.bridge;

import org.apache.activemq.artemis.api.core.client.ClientMessage;
import org.apache.activemq.artemis.api.core.client.ClientSession;
import org.apache.activemq.artemis.core.client.impl.ClientMessageImpl;
import org.apache.activemq.artemis.jms.bridge.impl.JMSBridgeImpl;
import org.apache.activemq.artemis.jms.client.ActiveMQMapMessage;
import org.apache.activemq.artemis.jms.client.ActiveMQMessage;
import org.apache.activemq.artemis.logs.AssertionLoggerHandler;
import org.apache.activemq.artemis.logs.AssertionLoggerHandler.LogLevel;
import org.apache.activemq.artemis.utils.Wait;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import javax.jms.ConnectionFactory;
import javax.jms.Destination;
import javax.jms.JMSException;
import javax.jms.Message;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SuppressWarnings({"resource", "unchecked"})
public class JMSBridgeSkippedPropertiesTest {

   private static final String BRIDGE_LOGGER_NAME = "org.apache.activemq.artemis.jms.bridge";

   private static final String SKIPPED_MSG_TYPE = "skipping property JMS_AMQP_MA_x-opt-jms-msg-type";

   private static final String SKIPPED_DEST = "skipping property JMS_AMQP_MA_x-opt-jms-dest";

   private static final String ACK_ERROR = "failed to send";

   private static long countAtLevel(AssertionLoggerHandler handler, LogLevel level, String text) {
      return handler.getLogEntries().stream()
                    .filter(entry -> entry.getLogLevel() == level && entry.getMessage().contains(text))
                    .count();
   }

   private static JMSBridge createJMSBridge(ConnectionFactory mockSourceFactory, Destination mockDestination, ConnectionFactory mockDestinationFactory, boolean skipInvalidProperty) {
      JMSBridge bridge = new JMSBridgeImpl();
      bridge.setSourceConnectionFactoryFactory(() -> mockSourceFactory);
      bridge.setSourceDestinationFactory(() -> mockDestination);
      bridge.setTargetConnectionFactoryFactory(() -> mockDestinationFactory);
      bridge.setTargetDestinationFactory(() -> mockDestination);
      bridge.setFailureRetryInterval(60000);
      bridge.setMaxRetries(-1);
      bridge.setMaxBatchSize(1);
      bridge.setMaxBatchTime(1000);
      bridge.setQualityOfServiceMode(QualityOfServiceMode.DUPLICATES_OK);
      bridge.setClientID(bridge.getBridgeName());
      bridge.setAddMessageIDInHeader(true);
      bridge.setSkipInvalidProperty(skipInvalidProperty);

      return bridge;
   }

   public Message createTestMessage() throws JMSException {
      ClientMessage clientMessage = new ClientMessageImpl(ActiveMQMapMessage.TYPE, true, 0, System.currentTimeMillis(), (byte) 4, 1000);
      var mockSession = Mockito.mock(ClientSession.class);
      Mockito.when(mockSession.createMessage(
                  Mockito.anyByte(),
                  Mockito.anyBoolean(),
                  Mockito.anyLong(),
                  Mockito.anyLong(),
                  Mockito.anyByte()))
            .thenReturn(clientMessage);

      Message m = ActiveMQMessage.createMessage(clientMessage, mockSession);
      ((ActiveMQMessage) m).getCoreMessage().putShortProperty("JMS_AMQP_ORIGINAL_ENCODING", (short) 7);
      ((ActiveMQMessage) m).getCoreMessage().putBooleanProperty("JMS_AMQP_HEADER", true);
      ((ActiveMQMessage) m).getCoreMessage().putBooleanProperty("JMS_AMQP_HEADERDURABLE", true);
      ((ActiveMQMessage) m).getCoreMessage().putByteProperty("JMS_AMQP_MA_x-opt-jms-msg-type", (byte) 2);
      ((ActiveMQMessage) m).getCoreMessage().putByteProperty("JMS_AMQP_MA_x-opt-jms-dest", (byte) 0);
      ((ActiveMQMessage) m).getCoreMessage().putStringProperty("NATIVE_MESSAGE_ID", "ID:ae7d84f6-b32b-4135-9abf-96865914989b:1:1:1-1");
      m.setJMSMessageID("ID:ae7d84f6-b32b-4135-9abf-96865914989b:1:1:1-1");
      return m;
   }

   @Test
   public void testSkippedProperties() throws Exception {
      var mockDestination = Mockito.mock(Destination.class);
      var mockSourceFactory = Mockito.mock(ConnectionFactory.class, Mockito.RETURNS_DEEP_STUBS);
      var mockDestinationFactory = Mockito.mock(ConnectionFactory.class, Mockito.RETURNS_DEEP_STUBS);

      Message returnValue = createTestMessage();
      Mockito.when(mockSourceFactory
                      .createConnection()
                      .createSession(Mockito.anyBoolean(), Mockito.anyInt())
                      .createConsumer(mockDestination)
                      .receive(Mockito.anyLong()))
              .thenReturn(returnValue, (Message) null);

      JMSBridge jmsBridge = createJMSBridge(mockSourceFactory, mockDestination, mockDestinationFactory, true);

      ArgumentCaptor<Message> captor = ArgumentCaptor.forClass(Message.class);

      jmsBridge.start();
      try {
         Mockito.verify(mockDestinationFactory
                           .createConnection()
                           .createSession(Mockito.anyBoolean(), Mockito.anyInt())
                           .createProducer(null),
                        Mockito.timeout(5000).times(1))
                 .send(Mockito.any(Destination.class), captor.capture(), Mockito.anyInt(), Mockito.anyInt(), Mockito.anyLong());
      } finally {
         jmsBridge.stop();
      }

      Message sentMessage = captor.getValue();

      List<String> propertyNames = Collections.list((Enumeration<String>) sentMessage.getPropertyNames());

      assertTrue(propertyNames.contains("AMQ_BRIDGE_MSG_ID_LIST"));
      assertEquals("ID:ae7d84f6-b32b-4135-9abf-96865914989b:1:1:1-1", sentMessage.getStringProperty("AMQ_BRIDGE_MSG_ID_LIST"));

      // properties which can be set through the JMS API must survive the copy
      assertTrue(propertyNames.contains("JMS_AMQP_ORIGINAL_ENCODING"));
      assertEquals((short) 7, sentMessage.getShortProperty("JMS_AMQP_ORIGINAL_ENCODING"));
      assertTrue(propertyNames.contains("JMS_AMQP_HEADER"));
      assertTrue(sentMessage.getBooleanProperty("JMS_AMQP_HEADER"));
      assertTrue(propertyNames.contains("JMS_AMQP_HEADERDURABLE"));
      assertTrue(sentMessage.getBooleanProperty("JMS_AMQP_HEADERDURABLE"));
      assertTrue(propertyNames.contains("NATIVE_MESSAGE_ID"));
      assertEquals("ID:ae7d84f6-b32b-4135-9abf-96865914989b:1:1:1-1", sentMessage.getStringProperty("NATIVE_MESSAGE_ID"));

      // properties whose names are not valid Java identifiers can't be set through the JMS API so they are skipped
      assertFalse(propertyNames.contains("JMS_AMQP_MA_x-opt-jms-msg-type"));
      assertFalse(propertyNames.contains("JMS_AMQP_MA_x-opt-jms-dest"));
   }

   @Test
   public void testSkippedPropertiesNegative() throws Exception {
      var mockDestination = Mockito.mock(Destination.class);
      var mockSourceFactory = Mockito.mock(ConnectionFactory.class, Mockito.RETURNS_DEEP_STUBS);
      var mockDestinationFactory = Mockito.mock(ConnectionFactory.class, Mockito.RETURNS_DEEP_STUBS);

      Message returnValue = createTestMessage();
      Mockito.when(mockSourceFactory
                      .createConnection()
                      .createSession(Mockito.anyBoolean(), Mockito.anyInt())
                      .createConsumer(mockDestination)
                      .receive(Mockito.anyLong()))
              .thenReturn(returnValue, (Message) null);

      JMSBridge jmsBridge = createJMSBridge(mockSourceFactory, mockDestination, mockDestinationFactory, false);

      try (AssertionLoggerHandler loggerHandler = new AssertionLoggerHandler()) {
         jmsBridge.start();
         try {
            // an invalid property name must abort the batch before anything is forwarded to the target
            Wait.assertTrue(() -> countAtLevel(loggerHandler, LogLevel.WARN, ACK_ERROR) == 1L, 5000);
         } finally {
            jmsBridge.stop();
         }

         Mockito.verify(mockDestinationFactory
                           .createConnection()
                           .createSession(Mockito.anyBoolean(), Mockito.anyInt())
                           .createProducer(null),
                        Mockito.never())
                 .send(Mockito.any(Destination.class), Mockito.any(Message.class), Mockito.anyInt(), Mockito.anyInt(), Mockito.anyLong());
      }
   }

   @Test
   public void testSkippedPropertyIsWarnedOnlyOncePerPropertyName() throws Exception {
      var mockDestination = Mockito.mock(Destination.class);
      var mockSourceFactory = Mockito.mock(ConnectionFactory.class, Mockito.RETURNS_DEEP_STUBS);
      var mockDestinationFactory = Mockito.mock(ConnectionFactory.class, Mockito.RETURNS_DEEP_STUBS);

      Message first = createTestMessage();
      Message second = createTestMessage();
      Message third = createTestMessage();

      Mockito.when(mockSourceFactory
                      .createConnection()
                      .createSession(Mockito.anyBoolean(), Mockito.anyInt())
                      .createConsumer(mockDestination)
                      .receive(Mockito.anyLong()))
             .thenReturn(first, second, third, null);

      JMSBridge jmsBridge = createJMSBridge(mockSourceFactory, mockDestination, mockDestinationFactory, true);

      LogLevel previousLevel = AssertionLoggerHandler.setLevel(BRIDGE_LOGGER_NAME, LogLevel.DEBUG);
      try (AssertionLoggerHandler loggerHandler = new AssertionLoggerHandler()) {
         jmsBridge.start();
         try {
            Mockito.verify(mockDestinationFactory
                              .createConnection()
                              .createSession(Mockito.anyBoolean(), Mockito.anyInt())
                              .createProducer(null),
                           Mockito.timeout(5000).times(3))
                   .send(Mockito.any(Destination.class), Mockito.any(Message.class), Mockito.anyInt(), Mockito.anyInt(), Mockito.anyLong());
         } finally {
            jmsBridge.stop();
         }

         // the first message warns, the remaining two are throttled down to DEBUG
         assertEquals(1L, countAtLevel(loggerHandler, LogLevel.WARN, SKIPPED_MSG_TYPE));
         assertEquals(2L, countAtLevel(loggerHandler, LogLevel.DEBUG, SKIPPED_MSG_TYPE));
         assertEquals(1L, countAtLevel(loggerHandler, LogLevel.WARN, SKIPPED_DEST));
         assertEquals(2L, countAtLevel(loggerHandler, LogLevel.DEBUG, SKIPPED_DEST));
      } finally {
         AssertionLoggerHandler.setLevel(BRIDGE_LOGGER_NAME, previousLevel);
      }
   }

   @Test
   public void testSkippedPropertyIsWarnedAgainAfterRestart() throws Exception {
      var mockDestination = Mockito.mock(Destination.class);
      var mockSourceFactory = Mockito.mock(ConnectionFactory.class, Mockito.RETURNS_DEEP_STUBS);
      var mockDestinationFactory = Mockito.mock(ConnectionFactory.class, Mockito.RETURNS_DEEP_STUBS);

      // feed messages from a queue so the second one can't be consumed before the bridge is restarted
      Queue<Message> inbound = new ConcurrentLinkedQueue<>();
      Mockito.when(mockSourceFactory
                      .createConnection()
                      .createSession(Mockito.anyBoolean(), Mockito.anyInt())
                      .createConsumer(mockDestination)
                      .receive(Mockito.anyLong()))
             .thenAnswer(invocation -> inbound.poll());

      JMSBridge jmsBridge = createJMSBridge(mockSourceFactory, mockDestination, mockDestinationFactory, true);

      LogLevel previousLevel = AssertionLoggerHandler.setLevel(BRIDGE_LOGGER_NAME, LogLevel.DEBUG);
      try (AssertionLoggerHandler loggerHandler = new AssertionLoggerHandler()) {
         inbound.add(createTestMessage());
         jmsBridge.start();
         try {
            verifySendCount(mockDestinationFactory, 1);
         } finally {
            jmsBridge.stop();
         }

         assertEquals(1L, countAtLevel(loggerHandler, LogLevel.WARN, SKIPPED_MSG_TYPE));

         inbound.add(createTestMessage());
         jmsBridge.start();
         try {
            verifySendCount(mockDestinationFactory, 2);
         } finally {
            jmsBridge.stop();
         }

         // the restarted bridge reports the same property name again
         assertEquals(2L, countAtLevel(loggerHandler, LogLevel.WARN, SKIPPED_MSG_TYPE));
         assertEquals(0L, countAtLevel(loggerHandler, LogLevel.DEBUG, SKIPPED_MSG_TYPE));
      } finally {
         AssertionLoggerHandler.setLevel(BRIDGE_LOGGER_NAME, previousLevel);
      }
   }

   private static void verifySendCount(ConnectionFactory mockDestinationFactory, int expected) throws JMSException {
      Mockito.verify(mockDestinationFactory
                        .createConnection()
                        .createSession(Mockito.anyBoolean(), Mockito.anyInt())
                        .createProducer(null),
                     Mockito.timeout(5000).times(expected))
             .send(Mockito.any(Destination.class), Mockito.any(Message.class), Mockito.anyInt(), Mockito.anyInt(), Mockito.anyLong());
   }
}
