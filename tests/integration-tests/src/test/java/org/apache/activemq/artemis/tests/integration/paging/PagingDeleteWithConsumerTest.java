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
package org.apache.activemq.artemis.tests.integration.paging;

import javax.jms.Connection;
import javax.jms.ConnectionFactory;
import javax.jms.Message;
import javax.jms.MessageConsumer;
import javax.jms.MessageProducer;
import javax.jms.Session;
import javax.jms.TextMessage;
import java.lang.invoke.MethodHandles;

import org.apache.activemq.artemis.api.core.QueueConfiguration;
import org.apache.activemq.artemis.api.core.RoutingType;
import org.apache.activemq.artemis.api.core.management.SimpleManagement;
import org.apache.activemq.artemis.core.server.ActiveMQServer;
import org.apache.activemq.artemis.core.server.Queue;
import org.apache.activemq.artemis.core.server.impl.AddressInfo;
import org.apache.activemq.artemis.core.server.impl.QueueImpl;
import org.apache.activemq.artemis.core.settings.impl.AddressFullMessagePolicy;
import org.apache.activemq.artemis.core.settings.impl.AddressSettings;
import org.apache.activemq.artemis.tests.util.ActiveMQTestBase;
import org.apache.activemq.artemis.tests.util.CFUtil;
import org.apache.activemq.artemis.tests.util.Wait;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class PagingDeleteWithConsumerTest extends ActiveMQTestBase {

   private static final Logger logger = LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

   private static final String LOCALHOST = "tcp://localhost:61616";

   @Test
   public void testDeleteMessagesWithSelectorConsumerWhilePaging() throws Exception {
      final int TOTAL_MESSAGES = 10_000;
      final int BLACK_MESSAGES = (TOTAL_MESSAGES * 2) / 3;
      final int WHITE_MESSAGES = TOTAL_MESSAGES - BLACK_MESSAGES;
      final int TX_BATCH = 1000;

      ActiveMQServer server = createServer(true, createDefaultConfig(0, true));

      AddressSettings addressSettings = new AddressSettings()
         .setPageSizeBytes(10 * 1024)
         .setMaxSizeBytes(100 * 1024)
         .setAddressFullMessagePolicy(AddressFullMessagePolicy.PAGE)
         .setMaxReadPageMessages(-1)
         .setMaxReadPageBytes(-1);
      server.getAddressSettingsRepository().addMatch("#", addressSettings);

      server.start();

      SimpleManagement simpleManagement = new SimpleManagement(LOCALHOST, null, null);
      simpleManagement.open();
      runAfter(simpleManagement::close);

      String queueName = getName();
      server.addAddressInfo(new AddressInfo(queueName).addRoutingType(RoutingType.ANYCAST));
      server.createQueue(QueueConfiguration.of(queueName).setRoutingType(RoutingType.ANYCAST).setDurable(true));

      Queue serverQueue = server.locateQueue(queueName);
      serverQueue.getPagingStore().startPaging();

      ConnectionFactory factory = CFUtil.createConnectionFactory("AMQP", LOCALHOST);

      try (Connection connection = factory.createConnection()) {
         Session session = connection.createSession(true, Session.SESSION_TRANSACTED);
         MessageProducer producer = session.createProducer(session.createQueue(queueName));

         for (int i = 0; i < BLACK_MESSAGES; i++) {
            TextMessage message = session.createTextMessage("black-" + i);
            message.setStringProperty("color", "black");
            producer.send(message);
            if ((i + 1) % TX_BATCH == 0) {
               session.commit();
               logger.debug("Sent {} black messages", i + 1);
            }
         }

         {
            TextMessage grayMessage = session.createTextMessage("onlyOneGray");
            grayMessage.setStringProperty("color", "gray");
            producer.send(grayMessage);
         }
         session.commit();

         Wait.assertTrue(() -> serverQueue.getPagingStore().isPaging(), 5000);
         logger.debug("Queue is paging after black messages");

         for (int i = 0; i < WHITE_MESSAGES; i++) {
            TextMessage message = session.createTextMessage("white-" + i);
            message.setStringProperty("color", "white");
            producer.send(message);
            if ((i + 1) % TX_BATCH == 0) {
               session.commit();
               logger.debug("Sent {} white messages", i + 1);
            }
         }
         session.commit();
      }

      assertEquals(1, simpleManagement.removeMessagesOnQueue(queueName, "color = 'gray'"));

      assertTrue(((QueueImpl) serverQueue).getNumberOfReferences() < TOTAL_MESSAGES / 4,
                 "iterQueue should NOT have loaded all paged messages into memory, found " + ((QueueImpl) serverQueue).getNumberOfReferences());

      Wait.assertEquals(TOTAL_MESSAGES, serverQueue::getMessageCount, 5000);
      logger.debug("All {} messages sent, queue is paging: {}", TOTAL_MESSAGES, serverQueue.getPagingStore().isPaging());

      // Create a consumer with a selector for color='black' — this is key to reproducing the bug
      ConnectionFactory consumerFactory = CFUtil.createConnectionFactory("AMQP", LOCALHOST + "?jms.prefetchPolicy.all=10000");
      Connection consumerConnection = consumerFactory.createConnection();
      Session consumerSession = consumerConnection.createSession(true, Session.SESSION_TRANSACTED);
      MessageConsumer consumer = consumerSession.createConsumer(consumerSession.createQueue(queueName), "color = 'black'");
      consumerConnection.start();

      for (int recNumber = 0; recNumber < 2_000; recNumber++) {
         Message message = consumer.receiveNoWait();
         assertNotNull(message);
      }

      Wait.waitFor(() -> serverQueue.getDeliveringCount() > 2000, 5000);
      logger.info("Delivering {}", serverQueue.getDeliveringCount());
      logger.debug("Consumer has {} messages in its buffer", serverQueue.getDeliveringCount());

      simpleManagement.removeMessagesOnQueue(queueName, "color = 'black'");

      long messageCount = serverQueue.getMessageCount();
      logger.debug("Message count after delete: {}", messageCount);

      assertTrue(messageCount >= 0, "Message count must not be negative but was " + messageCount);
      Wait.assertTrue(() -> serverQueue.getMessageCount() >= 0, 5000);

      consumerSession.commit();

      messageCount = serverQueue.getMessageCount();
      assertTrue(messageCount >= 0, "Message count must not be negative after commit but was " + messageCount);
      Wait.assertTrue(() -> serverQueue.getMessageCount() >= 0, 5000);

      for (;;) {
         Message message = consumer.receiveNoWait();
         if (message == null) {
            break;
         }
      }
      consumerSession.commit();

      consumer.close();
      consumerSession.close();
      consumerConnection.close();

      // After deleting all black messages, only white should remain
      Wait.assertEquals(WHITE_MESSAGES, serverQueue::getMessageCount, 5000);

      // Final sanity check: counters should still be non-negative after consumer close
      long finalCount = serverQueue.getMessageCount();
      logger.debug("Final message count: {}", finalCount);
      assertTrue(finalCount >= 0, "Final message count must not be negative but was " + finalCount);
      assertTrue(finalCount == WHITE_MESSAGES, "Expected " + WHITE_MESSAGES + " white messages remaining but got " + finalCount);
   }
}
