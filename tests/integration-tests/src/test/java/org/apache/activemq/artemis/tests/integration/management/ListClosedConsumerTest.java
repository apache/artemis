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
package org.apache.activemq.artemis.tests.integration.management;

import org.apache.activemq.artemis.api.core.QueueConfiguration;
import org.apache.activemq.artemis.api.core.RoutingType;
import org.apache.activemq.artemis.api.core.client.ClientConsumer;
import org.apache.activemq.artemis.api.core.client.ClientSession;
import org.apache.activemq.artemis.api.core.client.ClientSessionFactory;
import org.apache.activemq.artemis.api.core.client.ServerLocator;
import org.apache.activemq.artemis.core.management.impl.view.ConsumerView;
import org.apache.activemq.artemis.core.server.ActiveMQServer;
import org.apache.activemq.artemis.core.server.Queue;
import org.apache.activemq.artemis.core.server.ServerConsumer;
import org.apache.activemq.artemis.core.server.ServerSession;
import org.apache.activemq.artemis.tests.util.ActiveMQTestBase;
import org.apache.activemq.artemis.utils.RandomUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A management operation works on a copy of the consumers so any of them can be closed before the operation gets to it.
 */
public class ListClosedConsumerTest extends ActiveMQTestBase {

   private ActiveMQServer server;

   private Queue queue;

   private ClientSession clientSession;

   @Override
   @BeforeEach
   public void setUp() throws Exception {
      super.setUp();
      server = createServer(false, createDefaultInVMConfig());
      server.start();
      queue = server.createQueue(QueueConfiguration.of(RandomUtil.randomUUIDString()).setRoutingType(RoutingType.ANYCAST));
      ServerLocator locator = createInVMNonHALocator();
      ClientSessionFactory factory = createSessionFactory(locator);
      clientSession = addClientSession(factory.createSession());
   }

   @Test
   public void testClosedConsumerWithOpenSession() throws Exception {
      ClientConsumer clientConsumer = clientSession.createConsumer(queue.getName());
      ServerConsumer consumer = getServerConsumer();
      String sessionID = consumer.getSessionID();
      ConsumerView view = new ConsumerView(server);
      assertNotNull(view.toJson(consumer));

      clientConsumer.close();
      flushQueueExecutor();

      // the session is still there, only the consumer is gone
      assertNotNull(server.getSessionByID(sessionID));
      assertEquals(sessionID, consumer.getSessionID());
      assertEquals(sessionID, consumer.getSessionName());
      assertNull(consumer.getConnectionID());
      assertNull(consumer.getConnectionClientID());
      assertNull(consumer.getConnectionProtocolName());
      assertNull(consumer.getConnectionLocalAddress());
      assertNull(consumer.getConnectionRemoteAddress());
      assertTrue(consumer.getDeliveringMessages().isEmpty());
      assertNull(view.toJson(consumer));
   }

   @Test
   public void testClosedConsumerWithClosedSession() throws Exception {
      clientSession.createConsumer(queue.getName());
      ServerConsumer consumer = getServerConsumer();

      clientSession.close();
      flushQueueExecutor();

      assertNull(new ConsumerView(server).toJson(consumer));
   }

   private ServerConsumer getServerConsumer() {
      for (ServerSession session : server.getSessions()) {
         for (ServerConsumer consumer : session.getServerConsumers()) {
            if (consumer.getQueue() == queue) {
               return consumer;
            }
         }
      }
      throw new IllegalStateException("consumer not found");
   }

   // the consumer drops its references in the queue's executor
   private void flushQueueExecutor() {
      assertTrue(queue.flushExecutor());
   }
}
