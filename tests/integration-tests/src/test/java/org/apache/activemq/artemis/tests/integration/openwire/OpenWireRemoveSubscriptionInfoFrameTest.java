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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.jms.Connection;
import javax.jms.DeliveryMode;
import javax.jms.JMSException;
import javax.jms.JMSSecurityException;
import javax.jms.MessageConsumer;
import javax.jms.MessageProducer;
import javax.jms.Session;
import javax.jms.Topic;
import org.apache.activemq.artemis.api.core.QueueConfiguration;
import org.apache.activemq.artemis.api.core.SimpleString;
import org.apache.activemq.artemis.core.config.Configuration;
import org.apache.activemq.artemis.core.security.Role;
import org.apache.activemq.artemis.core.server.Queue;
import org.apache.activemq.artemis.spi.core.security.ActiveMQJAASSecurityManager;
import org.apache.activemq.artemis.utils.RandomUtil;
import org.apache.activemq.artemis.utils.Wait;
import org.apache.activemq.command.ConnectionId;
import org.apache.activemq.command.ConnectionInfo;
import org.apache.activemq.command.ExceptionResponse;
import org.apache.activemq.command.RemoveSubscriptionInfo;
import org.apache.activemq.command.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(20)
public class OpenWireRemoveSubscriptionInfoFrameTest extends BasicOpenWireTest {

   private final String ALLOWED_USER = "allowedUser";
   private final String ALLOWED_ROLE = "allowedRole";
   private final String PASS = RandomUtil.randomUUIDString();
   private final String ADDRESS = "myAddress";

   private final String DENIED_USER = "deniedUser";
   private final String DENIED_ROLE = "deniedRole";

   @Override
   @BeforeEach
   public void setUp() throws Exception {
      realStore = false;
      enableSecurity = true;

      super.setUp();
   }

   @Override
   protected void extraServerConfig(Configuration configuration) {
      super.extraServerConfig(configuration);

      final Role allowed = new Role(ALLOWED_ROLE, true, true, true, true, false, false, false, false, true, true, false, false);
      final Role denied = new Role(DENIED_ROLE, false, false, false, false, false, false, false, false, false, false, false, false);

      final ActiveMQJAASSecurityManager securityManager = (ActiveMQJAASSecurityManager) server.getSecurityManager();

      securityManager.getConfiguration().addUser(ALLOWED_USER, PASS);
      securityManager.getConfiguration().addRole(ALLOWED_USER, ALLOWED_ROLE);
      securityManager.getConfiguration().addRole(ALLOWED_USER, "advisoryReceiver");
      securityManager.getConfiguration().addUser(DENIED_USER, PASS);
      securityManager.getConfiguration().addRole(DENIED_USER, DENIED_ROLE);
      securityManager.getConfiguration().addRole(DENIED_USER, "advisoryReceiver");

      configuration.putSecurityRoles(ADDRESS, Set.of(allowed, denied));
   }

   @Test
   public void testUnauthenticatedConnectionCannotDeleteSubscriptionQueue() throws Exception {
      final String CLIENT_ID = "test-id";
      final String SUBSCRIPTION_NAME = getTestMethodName();
      final SimpleString SUBSCRIPTION_QUEUE = org.apache.activemq.artemis.jms.client.ActiveMQDestination.createQueueNameForSubscription(true, CLIENT_ID,
         SUBSCRIPTION_NAME);

      try (Connection connection = factory.createConnection(ALLOWED_USER, PASS)) {

         connection.setClientID(CLIENT_ID);

         final Session session = connection.createSession(false, Session.AUTO_ACKNOWLEDGE);
         final Topic destination = session.createTopic(ADDRESS);

         final MessageProducer producer = session.createProducer(destination);
         final MessageConsumer consumer = session.createDurableConsumer(destination, SUBSCRIPTION_NAME);

         consumer.close();

         producer.setDeliveryMode(DeliveryMode.PERSISTENT); // ALLOWED USER
         producer.send(session.createTextMessage("durable-message"));

         Wait.assertTrue(() -> server.queueQuery(SUBSCRIPTION_QUEUE).isExists(), 1_000, 50);

         final Queue subscriptionQueue = server.locateQueue(SUBSCRIPTION_QUEUE);

         assertEquals(1, subscriptionQueue.getMessageCount());

         connection.close();

         final RemoveSubscriptionInfo removeSubscription = new RemoveSubscriptionInfo();
         removeSubscription.setClientId(CLIENT_ID);
         removeSubscription.setConnectionId(new ConnectionId("test:1"));
         removeSubscription.setResponseRequired(true);
         removeSubscription.setSubcriptionName(SUBSCRIPTION_NAME);

         try (OpenwireTestClient client = new OpenwireTestClient(OWHOST, OWPORT)) {
            client.connect().get(2, TimeUnit.SECONDS);

            try {
               final Response response = client.send(removeSubscription).get(10, TimeUnit.MILLISECONDS);

               assertTrue(response instanceof ExceptionResponse);
               assertTrue(((ExceptionResponse)response).getException() instanceof IOException);
            } catch (TimeoutException e) {
               // expected if channel close not detected in time.
            }

            client.awaitRemoteClose(2, TimeUnit.SECONDS);
         }

         Wait.assertTrue(() -> server.queueQuery(SUBSCRIPTION_QUEUE).isExists(), 1_000, 50);
      }
   }

   @Test
   public void testConnectionWithAuthorizationCannotDeleteSubscriptionQueueUsingAlternateClientId() throws Exception {
      final String CLIENT_ID = "test-id";
      final String SUBSCRIPTION_NAME = getTestMethodName();
      final SimpleString SUBSCRIPTION_QUEUE =
         org.apache.activemq.artemis.jms.client.ActiveMQDestination.createQueueNameForSubscription(true, CLIENT_ID, SUBSCRIPTION_NAME);

      try (Connection connection = factory.createConnection(ALLOWED_USER, PASS)) {

         connection.setClientID(CLIENT_ID);

         final Session session = connection.createSession(false, Session.AUTO_ACKNOWLEDGE);
         final Topic destination = session.createTopic(ADDRESS);

         final MessageProducer producer = session.createProducer(destination);
         final MessageConsumer consumer = session.createDurableConsumer(destination, SUBSCRIPTION_NAME);

         consumer.close();

         producer.setDeliveryMode(DeliveryMode.PERSISTENT); // ALLOWED USER
         producer.send(session.createTextMessage("durable-message"));

         Wait.assertTrue(() -> server.queueQuery(SUBSCRIPTION_QUEUE).isExists(), 1_000, 50);

         final Queue subscriptionQueue = server.locateQueue(SUBSCRIPTION_QUEUE);

         assertEquals(1, subscriptionQueue.getMessageCount());

         final ConnectionInfo connectionInfo = new ConnectionInfo();
         connectionInfo.setConnectionId(new ConnectionId("test:1"));
         connectionInfo.setClientId(UUID.randomUUID().toString());
         connectionInfo.setUserName(ALLOWED_USER);
         connectionInfo.setPassword(PASS);
         connectionInfo.setResponseRequired(true);

         final RemoveSubscriptionInfo removeSubscription = new RemoveSubscriptionInfo();
         removeSubscription.setClientId(CLIENT_ID);
         removeSubscription.setConnectionId(new ConnectionId("test:1"));
         removeSubscription.setResponseRequired(true);
         removeSubscription.setSubcriptionName(SUBSCRIPTION_NAME);

         try (OpenwireTestClient client = new OpenwireTestClient(OWHOST, OWPORT)) {
            client.connect().get(2, TimeUnit.SECONDS);
            client.send(connectionInfo).get(20, TimeUnit.SECONDS);

            final Response response = client.send(removeSubscription).get(10, TimeUnit.SECONDS);

            assertTrue(response.isException());
            assertNull(client.getLastError());

            final ExceptionResponse exResponse = (ExceptionResponse) response;

            assertTrue(exResponse.getException() instanceof JMSException);
         }

         Thread.sleep(50); // Bit of buffer to allow the command to be handled.

         Wait.assertTrue(() -> server.queueQuery(SUBSCRIPTION_QUEUE).isExists(), 1_000, 50);
      }
   }

   @Test
   public void testConnectionWithoutAuthorizationCannotDeleteSubscriptionQueue() throws Exception {
      final String CLIENT_ID = "test-id";
      final String SUBSCRIPTION_NAME = getTestMethodName();
      final SimpleString SUBSCRIPTION_QUEUE =
         org.apache.activemq.artemis.jms.client.ActiveMQDestination.createQueueNameForSubscription(true, CLIENT_ID, SUBSCRIPTION_NAME);

      try (Connection connection = factory.createConnection(ALLOWED_USER, PASS)) {

         connection.setClientID(CLIENT_ID);

         final Session session = connection.createSession(false, Session.AUTO_ACKNOWLEDGE);
         final Topic destination = session.createTopic(ADDRESS);

         final MessageProducer producer = session.createProducer(destination);
         final MessageConsumer consumer = session.createDurableConsumer(destination, SUBSCRIPTION_NAME);

         consumer.close();

         producer.setDeliveryMode(DeliveryMode.PERSISTENT); // ALLOWED USER
         producer.send(session.createTextMessage("durable-message"));

         connection.close();

         Wait.assertTrue(() -> server.queueQuery(SUBSCRIPTION_QUEUE).isExists(), 1_000, 50);

         final Queue subscriptionQueue = server.locateQueue(SUBSCRIPTION_QUEUE);

         assertEquals(1, subscriptionQueue.getMessageCount());

         final ConnectionInfo connectionInfo = new ConnectionInfo();
         connectionInfo.setConnectionId(new ConnectionId("test:1"));
         connectionInfo.setClientId(CLIENT_ID);
         connectionInfo.setUserName(DENIED_USER);
         connectionInfo.setPassword(PASS);
         connectionInfo.setResponseRequired(true);

         final RemoveSubscriptionInfo removeSubscription = new RemoveSubscriptionInfo();
         removeSubscription.setClientId(CLIENT_ID);
         removeSubscription.setConnectionId(new ConnectionId("test:1"));
         removeSubscription.setResponseRequired(true);
         removeSubscription.setSubcriptionName(SUBSCRIPTION_NAME);

         try (OpenwireTestClient client = new OpenwireTestClient(OWHOST, OWPORT)) {
            client.connect().get(2, TimeUnit.SECONDS);
            client.send(connectionInfo).get(20, TimeUnit.SECONDS);

            final Response response = client.send(removeSubscription).get(10, TimeUnit.SECONDS);

            assertTrue(response.isException());
            assertNull(client.getLastError());

            final ExceptionResponse exResponse = (ExceptionResponse) response;

            assertTrue(exResponse.getException() instanceof JMSSecurityException);
         }

         Thread.sleep(50); // Bit of buffer to allow the command to be handled.

         Wait.assertTrue(() -> server.queueQuery(SUBSCRIPTION_QUEUE).isExists(), 1_000, 50);
      }
   }

   @Test
   public void testCannotDeleteCreatedQueueWithRemoveSubscriptionInfoResponse() throws Exception {
      testCannotDeleteCreatedQueueWithRemoveSubscriptionInfo(true);
   }

   @Test
   public void testCannotDeleteCreatedQueueWithRemoveSubscriptionInfoNoResponse() throws Exception {
      testCannotDeleteCreatedQueueWithRemoveSubscriptionInfo(false);
   }

   private void testCannotDeleteCreatedQueueWithRemoveSubscriptionInfo(boolean requireResponse) throws Exception {
      final String QUEUE_NAME = getTestMethodName() + "deleteMe";

      server.createQueue(QueueConfiguration.of(QUEUE_NAME));

      Wait.assertTrue(() -> server.queueQuery(SimpleString.of(QUEUE_NAME)).isExists(), 1_000, 50);

      final RemoveSubscriptionInfo removeSubscription = new RemoveSubscriptionInfo();
      removeSubscription.setClientId(null);
      removeSubscription.setConnectionId(new ConnectionId("test:1"));
      removeSubscription.setResponseRequired(requireResponse);
      removeSubscription.setSubcriptionName(QUEUE_NAME);

      try (OpenwireTestClient client = new OpenwireTestClient(OWHOST, OWPORT)) {
         client.connect().get(2, TimeUnit.SECONDS);

         try {
            final Response response = client.send(removeSubscription).get(10, TimeUnit.MILLISECONDS);

            if (removeSubscription.isResponseRequired()) {
               assertTrue(response instanceof ExceptionResponse);
               assertTrue(((ExceptionResponse)response).getException() instanceof IOException);
            }
         } catch (TimeoutException e) {
            assertTrue(requireResponse);
         }

         client.awaitRemoteClose(2, TimeUnit.SECONDS);
      }

      Wait.assertTrue(() -> server.queueQuery(SimpleString.of(QUEUE_NAME)).isExists(), 500, 50);
   }
}
