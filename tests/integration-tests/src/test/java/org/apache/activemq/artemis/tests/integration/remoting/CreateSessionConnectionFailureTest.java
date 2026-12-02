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
package org.apache.activemq.artemis.tests.integration.remoting;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.invoke.MethodHandles;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.activemq.artemis.api.core.ActiveMQInternalErrorException;
import org.apache.activemq.artemis.api.core.Interceptor;
import org.apache.activemq.artemis.api.core.client.ClientSession;
import org.apache.activemq.artemis.api.core.client.ClientSessionFactory;
import org.apache.activemq.artemis.core.client.impl.ClientSessionInternal;
import org.apache.activemq.artemis.core.protocol.core.impl.CoreProtocolManagerTestAccessor;
import org.apache.activemq.artemis.core.protocol.core.impl.wireformat.CreateSessionMessage;
import org.apache.activemq.artemis.core.protocol.core.impl.wireformat.CreateSessionResponseMessage;
import org.apache.activemq.artemis.core.remoting.impl.AbstractAcceptor;
import org.apache.activemq.artemis.core.remoting.server.impl.RemotingServiceImpl;
import org.apache.activemq.artemis.core.server.ActiveMQServer;
import org.apache.activemq.artemis.spi.core.protocol.ProtocolManager;
import org.apache.activemq.artemis.tests.util.ActiveMQTestBase;
import org.apache.activemq.artemis.utils.Wait;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The broker handles CREATESESSION on an {@code Actor}, so the connection which carried the packet can be destroyed
 * before the packet is handled. These tests cover the bookkeeping which has to survive that race.
 */
public class CreateSessionConnectionFailureTest extends ActiveMQTestBase {

   private static final Logger logger = LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

   private ActiveMQServer server;

   @Override
   @BeforeEach
   public void setUp() throws Exception {
      super.setUp();
      server = createServer(false, createDefaultNettyConfig());
      server.start();
   }

   private ProtocolManager coreProtocolManager() {
      return ((AbstractAcceptor) server.getRemotingService().getAcceptor("netty")).getProtocolMap().get("CORE");
   }

   private ClientSessionFactory createNettySessionFactory() throws Exception {
      return createSessionFactory(createNettyNonHALocator().setReconnectAttempts(0).setCallTimeout(5000));
   }

   /**
    * A connection destroyed while the session is being created closes that session before the broker has registered
    * its {@code ServerSessionPacketHandler}. The registration must not outlive the session, otherwise the handler
    * strands the session and the whole connection in the protocol manager. This used to show up as a
    * {@code RemotingConnectionImpl} leak in {@code ConnectionExitTest}.
    */
   @Test
   public void testSessionHandlerIsNotLeakedWhenConnectionIsDestroyedDuringSessionCreation() throws Exception {
      AtomicReference<String> sessionName = new AtomicReference<>();
      CountDownLatch createSessionHandled = new CountDownLatch(1);

      // Interceptors run on the thread which read the packet, before it is passed to the actor which handles it, so
      // this destroys the connection while the CREATESESSION packet is still in flight on the broker.
      server.getRemotingService().addIncomingInterceptor((Interceptor) (packet, connection) -> {
         if (packet instanceof CreateSessionMessage createSession && sessionName.compareAndSet(null, createSession.getName())) {
            logger.debug("destroying connection {} while creating session {}", connection.getID(), createSession.getName());
            ((RemotingServiceImpl) server.getRemotingService()).connectionException(connection.getID(), new ActiveMQInternalErrorException("simulated connection failure"));
         }
         return true;
      });

      // sending the response is the last thing handleCreateSession does, so it marks the end of the registration
      server.getRemotingService().addOutgoingInterceptor((Interceptor) (packet, connection) -> {
         if (packet instanceof CreateSessionResponseMessage) {
            createSessionHandled.countDown();
         }
         return true;
      });

      ClientSessionFactory sf = createNettySessionFactory();
      try {
         // the connection is destroyed underneath the client, so this is expected to fail
         sf.createSession();
      } catch (Exception e) {
         logger.debug("session creation failed on the client, as expected", e);
      }

      assertTrue(createSessionHandled.await(30, TimeUnit.SECONDS), "the broker never finished handling CREATESESSION");
      assertNotNull(sessionName.get());

      // the handler is removed before the response is sent, so no waiting is required here
      assertNull(CoreProtocolManagerTestAccessor.getSessionHandler(coreProtocolManager(), sessionName.get()), "the session handler was left behind in the protocol manager");

      Wait.assertEquals(0, () -> server.getSessions().size(), 5000);
      Wait.assertEquals(0, () -> server.getRemotingService().getConnections().size(), 5000);
   }

   /**
    * The cleanup above must not interfere with the regular lifecycle. A handler is registered for a healthy session
    * and removed again when that session is closed.
    */
   @Test
   public void testSessionHandlerIsRegisteredAndRemovedOnClose() throws Exception {
      ClientSessionFactory sf = createNettySessionFactory();
      ClientSession session = sf.createSession();
      String sessionName = ((ClientSessionInternal) session).getName();

      assertNotNull(CoreProtocolManagerTestAccessor.getSessionHandler(coreProtocolManager(), sessionName), "no session handler was registered");

      session.close();

      Wait.assertTrue(() -> CoreProtocolManagerTestAccessor.getSessionHandler(coreProtocolManager(), sessionName) == null, 5000, 100);
   }
}
