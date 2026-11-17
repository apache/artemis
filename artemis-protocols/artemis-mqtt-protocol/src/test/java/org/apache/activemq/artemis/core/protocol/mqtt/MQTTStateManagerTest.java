/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.activemq.artemis.core.protocol.mqtt;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.activemq.artemis.api.core.SimpleString;
import org.apache.activemq.artemis.core.config.Configuration;
import org.apache.activemq.artemis.core.persistence.StorageManager;
import org.apache.activemq.artemis.core.server.ActiveMQServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class MQTTStateManagerTest {

   /**
    * A client connecting with a given client ID races with the removal of any state left over from a previous session
    * using that same client ID, e.g. during link stealing. The attach must always yield a usable state: never null,
    * never one which has already been unregistered.
    */
   @Test
   @Timeout(60)
   public void testAttachSessionAlwaysYieldsUsableStateUnderConcurrentRemoval() throws Exception {
      final ActiveMQServer server = mock(ActiveMQServer.class);
      final Configuration configuration = mock(Configuration.class);
      final StorageManager storageManager = mock(StorageManager.class);
      when(server.getConfiguration()).thenReturn(configuration);
      when(configuration.isMqttSubscriptionPersistenceEnabled()).thenReturn(false);
      when(server.getStorageManager()).thenReturn(storageManager);

      final MQTTStateManager manager = MQTTStateManager.getInstance(server);
      try {
         final String clientId = "link-stealing-client";
         final int iterations = 1_000_000;
         final int removerThreads = 3;
         final MQTTSession session = mock(MQTTSession.class);

         final AtomicReference<Throwable> failure = new AtomicReference<>();
         final AtomicBoolean stop = new AtomicBoolean(false);
         final CountDownLatch start = new CountDownLatch(1);
         final ExecutorService pool = Executors.newFixedThreadPool(removerThreads + 1);

         for (int i = 0; i < removerThreads; i++) {
            pool.submit(() -> {
               awaitQuietly(start);
               /*
                * Unregistering a state marks it defunct. Detaching it immediately afterwards means that if it is later
                * found attached again then a client managed to attach to a state which was already gone, i.e. it got a
                * state which no subsequent lookup could ever return.
                */
               MQTTSessionState previouslyRemoved = null;
               while (!stop.get() && failure.get() == null) {
                  try {
                     if (previouslyRemoved != null) {
                        assertFalse(previouslyRemoved.isAttached(), "a session attached to a state which had already been unregistered (ARTEMIS-6085)");
                     }
                     MQTTSessionState current = manager.getSessionStateIfExists(clientId);
                     if (current != null) {
                        // the lock is held across both steps here just as it is by the production cleanup
                        synchronized (current) {
                           if (manager.removeSessionState(clientId, current)) {
                              current.detach();
                              previouslyRemoved = current;
                           }
                        }
                     }
                  } catch (Throwable t) {
                     failure.compareAndSet(null, t);
                     return;
                  }
               }
            });
         }

         pool.submit(() -> {
            awaitQuietly(start);
            try {
               for (int i = 0; i < iterations && failure.get() == null; i++) {
                  MQTTStateManager.AttachResult result = manager.attachSession(clientId, session);
                  assertNotNull(result, "attachSession(String, MQTTSession) must never return null (ARTEMIS-6085)");
                  assertNotNull(result.state(), "attachSession(String, MQTTSession) must never return a null state (ARTEMIS-6085)");
                  /*
                   * The state may be unregistered (and therefore detached) again the instant it is returned, so only
                   * what the attach itself established can be asserted here.
                   */
                  assertSame(session, result.state().getSession(), "the session was not attached to the state it was given");
                  assertEquals(clientId, result.state().getClientId(), "the state belongs to a different client ID");
               }
            } catch (Throwable t) {
               failure.compareAndSet(null, t);
            } finally {
               stop.set(true);
            }
         });

         start.countDown();
         pool.shutdown();
         assertTrue(pool.awaitTermination(50, TimeUnit.SECONDS), "concurrency test did not finish in time");

         if (failure.get() != null) {
            fail("attachSession() misbehaved under concurrent removal (ARTEMIS-6085)", failure.get());
         }

         // with the removers stopped the attached state must be the one registered for the client ID
         MQTTStateManager.AttachResult result = manager.attachSession(clientId, session);
         assertFalse(result.state().isDefunct(), "attachSession() returned a state which had been unregistered");
         assertSame(result.state(), manager.getSessionStateIfExists(clientId), "attachSession() returned an unregistered state");
      } finally {
         MQTTStateManager.removeInstance(server);
      }
   }

   /**
    * A session whose CONNECT never completed (e.g. because an interceptor rejected it) still carries its placeholder
    * state when it is stopped. That state was never registered and has no durable state of its own, so cleaning it up
    * must be a no-op rather than an attempt to clean up durable state for a null client ID.
    */
   @Test
   @Timeout(60)
   public void testCleanUpAndUnregisterIgnoresPlaceholderState() throws Exception {
      final ActiveMQServer server = mock(ActiveMQServer.class);
      final Configuration configuration = mock(Configuration.class);
      final StorageManager storageManager = mock(StorageManager.class);
      when(server.getConfiguration()).thenReturn(configuration);
      when(configuration.isMqttSubscriptionPersistenceEnabled()).thenReturn(false);
      when(server.getStorageManager()).thenReturn(storageManager);

      final MQTTStateManager manager = MQTTStateManager.getInstance(server);
      try {
         manager.cleanUpAndUnregister(new MQTTSessionState((String) null));

         // nothing may be cleaned up on behalf of a state which was never registered
         verify(server, never()).getPostOffice();
         verify(server, never()).locateQueue(any(SimpleString.class));
      } finally {
         MQTTStateManager.removeInstance(server);
      }
   }

   private static void awaitQuietly(CountDownLatch latch) {
      try {
         latch.await();
      } catch (InterruptedException e) {
         Thread.currentThread().interrupt();
      }
   }
}
