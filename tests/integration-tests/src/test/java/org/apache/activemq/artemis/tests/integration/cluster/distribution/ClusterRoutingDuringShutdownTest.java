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
package org.apache.activemq.artemis.tests.integration.cluster.distribution;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.apache.activemq.artemis.api.core.RoutingType;
import org.apache.activemq.artemis.api.core.client.ClientConsumer;
import org.apache.activemq.artemis.api.core.client.ClientMessage;
import org.apache.activemq.artemis.api.core.client.ClientProducer;
import org.apache.activemq.artemis.api.core.client.ClientSession;
import org.apache.activemq.artemis.core.server.cluster.impl.MessageLoadBalancingType;
import org.apache.activemq.artemis.tests.util.Wait;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A message sent while the local server is shutting down must still find its way to a queue on another node of the
 * cluster.
 */
public class ClusterRoutingDuringShutdownTest extends ClusterTestBase {

   private static final String ADDRESS = "queues.testaddress";

   private static final String QUEUE = "queue0";

   private static final long GRACEFUL_SHUTDOWN_TIMEOUT = 10_000;

   @Override
   @BeforeEach
   public void setUp() throws Exception {
      super.setUp();

      setupServer(0, isFileStorage(), isNetty());
      setupServer(1, isFileStorage(), isNetty());

      // The problem tested here is not specific to graceful shutdown. Graceful shutdown is only used here to make the
      // test deterministic, since the stopping node then waits on the connection count latch that the still-connected
      // producer holds open.
      getServer(0).getConfiguration().setGracefulShutdownEnabled(true).setGracefulShutdownTimeout(GRACEFUL_SHUTDOWN_TIMEOUT);

      setupClusterConnection("cluster0", "queues", MessageLoadBalancingType.ON_DEMAND, 1, isNetty(), 0, 1);
      setupClusterConnection("cluster1", "queues", MessageLoadBalancingType.ON_DEMAND, 1, isNetty(), 1, 0);
   }

   protected boolean isNetty() {
      return false;
   }

   @Test
   public void testMulticast() throws Exception {
      internalTestSendDuringShutdown(RoutingType.MULTICAST);
   }

   @Test
   public void testAnycast() throws Exception {
      internalTestSendDuringShutdown(RoutingType.ANYCAST);
   }

   private void internalTestSendDuringShutdown(RoutingType routingType) throws Exception {
      startServers(0, 1);

      setupSessionFactory(0, isNetty());
      setupSessionFactory(1, isNetty());

      createQueue(1, ADDRESS, QUEUE, null, true, routingType);
      addConsumer(0, 1, QUEUE, null);
      ClientConsumer consumer = getConsumer(0);

      waitForBindings(1, ADDRESS, 1, 1, true);
      waitForBindings(0, ADDRESS, 1, 1, false);

      // created here so the producer is already connected when the shutdown starts
      ClientSession session = addClientSession(sfs[0].createSession(false, true, true));
      ClientProducer producer = session.createProducer(ADDRESS);

      producer.send(createMessage(session, routingType, 0));
      ClientMessage received = consumer.receive(5000);
      assertNotNull(received, "subscriber did not receive the message sent before the shutdown");
      received.acknowledge();

      CountDownLatch stopped = new CountDownLatch(1);
      Thread stopThread = new Thread(() -> {
         try {
            getServer(0).stop();
         } catch (Exception e) {
            e.printStackTrace();
         } finally {
            stopped.countDown();
         }
      }, "stop-node-0");
      stopThread.start();

      try {
         Wait.assertTrue("node 0's cluster manager never stopped", () -> !getServer(0).getClusterManager().isStarted(), 10_000, 10);
         assertTrue(stopped.getCount() > 0, "node 0 finished stopping before the message could be sent");

         producer.send(createMessage(session, routingType, 1));
      } finally {
         stopped.await(GRACEFUL_SHUTDOWN_TIMEOUT * 2, TimeUnit.MILLISECONDS);
         stopThread.join(GRACEFUL_SHUTDOWN_TIMEOUT);
      }

      // Node 0 holds the previously sent message in its snf queue and delivers it once it rejoins the cluster.
      startServers(0);

      waitForBindings(1, ADDRESS, 1, 1, true);
      waitForBindings(0, ADDRESS, 1, 1, false);

      assertNotNull(consumer.receive(30_000), "message sent during the shutdown never reached the subscriber");
   }

   private ClientMessage createMessage(ClientSession session, RoutingType routingType, int count) {
      ClientMessage message = session.createMessage(true);
      message.setRoutingType(routingType);
      message.putIntProperty(COUNT_PROP, count);
      return message;
   }
}
