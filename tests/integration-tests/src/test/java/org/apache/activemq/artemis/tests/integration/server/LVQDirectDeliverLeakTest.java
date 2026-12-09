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
package org.apache.activemq.artemis.tests.integration.server;

import org.apache.activemq.artemis.api.core.Message;
import org.apache.activemq.artemis.api.core.QueueConfiguration;
import org.apache.activemq.artemis.api.core.SimpleString;
import org.apache.activemq.artemis.api.core.client.ClientConsumer;
import org.apache.activemq.artemis.api.core.client.ClientMessage;
import org.apache.activemq.artemis.api.core.client.ClientProducer;
import org.apache.activemq.artemis.api.core.client.ClientSession;
import org.apache.activemq.artemis.api.core.client.ClientSessionFactory;
import org.apache.activemq.artemis.api.core.client.ServerLocator;
import org.apache.activemq.artemis.core.server.ActiveMQServer;
import org.apache.activemq.artemis.core.server.ActiveMQServers;
import org.apache.activemq.artemis.core.server.impl.LastValueQueue;
import org.apache.activemq.artemis.core.settings.impl.AddressSettings;
import org.apache.activemq.artemis.tests.extensions.parameterized.ParameterizedTestExtension;
import org.apache.activemq.artemis.tests.extensions.parameterized.Parameters;
import org.apache.activemq.artemis.tests.util.ActiveMQTestBase;
import org.apache.activemq.artemis.tests.util.Wait;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.Arrays;
import java.util.Collection;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(ParameterizedTestExtension.class)
class LVQDirectDeliverLeakTest extends ActiveMQTestBase {

   private static final int messageCount = 1;

   private ActiveMQServer server;

   private ClientSession consumerSession;

   private ClientSession producerSession;

   private final SimpleString address = SimpleString.of("LVQTestAddress");

   private final SimpleString queueName = SimpleString.of("LVQTestQueue");

   protected boolean directDeliver;

   @Parameters(name = "directDeliver={0}")
   public static Collection getParameters() {
      return Arrays.asList(new Boolean[]{true, false});
   }

   LVQDirectDeliverLeakTest(boolean directDeliver) {
      this.directDeliver = directDeliver;
   }

   @Override
   @BeforeEach
   public void setUp() throws Exception {
      super.setUp();

      server = addServer(ActiveMQServers.newActiveMQServer(createDefaultInVMConfig().addAcceptorConfiguration("netty", "tcp://localhost:61616?directDeliver=" + directDeliver), true));
      server.start();

      server.getAddressSettingsRepository().addMatch(address.toString(), new AddressSettings().setDefaultLastValueQueue(true));
      ServerLocator locator = createNettyNonHALocator().setBlockOnAcknowledge(true).setAckBatchSize(0);

      ClientSessionFactory sf = createSessionFactory(locator);
      consumerSession = addClientSession(sf.createSession(false, true, true));
      consumerSession.createQueue(QueueConfiguration.of(queueName).setAddress(address));
      producerSession = addClientSession(sf.createSession(false, true, true));
   }

   @TestTemplate
   void consumedMessagesAreNotRetained() throws Exception {
      // the consumer is waiting before anything is sent, so the queue is empty and deliveries can be direct
      CountDownLatch received = new CountDownLatch(messageCount);
      ClientConsumer consumer = consumerSession.createConsumer(queueName);
      consumer.setMessageHandler(message -> {
         try {
            message.acknowledge();
         } catch (Exception e) {
            throw new IllegalStateException(e);
         }
         received.countDown();
      });
      consumerSession.start();

      ClientProducer producer = producerSession.createProducer(address);
      for (int i = 0; i < messageCount; i++) {
         ClientMessage message = producerSession.createMessage(false);
         message.putStringProperty(Message.HDR_LAST_VALUE_NAME, SimpleString.of("key-" + i));
         producer.send(message);
      }

      assertTrue(received.await(1, TimeUnit.SECONDS), "all messages were received");
      Wait.assertEquals(messageCount, () -> server.locateQueue(queueName).getMessagesAcknowledged());
      Wait.assertEquals(0, () -> server.locateQueue(queueName).getMessageCount());
      assertEquals(0, ((LastValueQueue)server.locateQueue(queueName)).getLastValueKeys().size());
   }
}