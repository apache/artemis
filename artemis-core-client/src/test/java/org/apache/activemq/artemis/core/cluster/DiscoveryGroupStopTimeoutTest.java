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
package org.apache.activemq.artemis.core.cluster;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.apache.activemq.artemis.api.core.BroadcastEndpoint;
import org.apache.activemq.artemis.api.core.BroadcastEndpointFactory;
import org.apache.activemq.artemis.utils.RandomUtil;
import org.apache.activemq.artemis.utils.Wait;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that {@code stop(0L)} returns without joining the discovery thread, while the no-arg {@code stop()} keeps
 * joining the discovery thread using the configured {@code stoppingTimeout} (including {@code 0}, meaning "wait
 * forever", as per {@link Thread#join(long)}).
 */
@Timeout(value = 60, unit = TimeUnit.SECONDS)
public class DiscoveryGroupStopTimeoutTest {

   private static final long LARGE_STOPPING_TIMEOUT = 60_000L;

   private BlockingBroadcastEndpoint endpoint;
   private DiscoveryGroup dg;
   private Thread stopper;

   @AfterEach
   public void tearDown() throws Exception {
      if (endpoint != null) {
         // let the discovery thread exit so no thread outlives the test
         endpoint.release();
      }
      if (dg != null) {
         dg.stop(0L);
      }
      if (stopper != null) {
         stopper.join(TimeUnit.SECONDS.toMillis(10));
      }
      if (endpoint != null && endpoint.discoveryThread != null) {
         endpoint.discoveryThread.join(TimeUnit.SECONDS.toMillis(10));
      }
   }

   /** stop(0L) must return without joining, even with a large stoppingTimeout and a discovery thread that won't exit. */
   @Test
   public void testStopWithZeroTimeoutDoesNotJoin() throws Exception {
      startGroup(LARGE_STOPPING_TIMEOUT);

      dg.stop(0L);

      assertFalse(dg.isStarted(), "DiscoveryGroup should be stopped after stop(0L)");
      assertTrue(endpoint.closed.await(0, TimeUnit.MILLISECONDS), "endpoint should have been closed");
      // the endpoint has not been released, so the discovery thread can only still be alive if stop(0L) didn't join
      assertTrue(endpoint.discoveryThread.isAlive(), "stop(0L) should have returned without joining the discovery thread");
   }

   /** stop() with a non-zero stoppingTimeout must wait for the discovery thread to exit. */
   @Test
   public void testNoArgStopJoinsWithNonZeroStoppingTimeout() throws Exception {
      startGroup(LARGE_STOPPING_TIMEOUT);
      assertNoArgStopJoins(Thread.State.TIMED_WAITING);
   }

   /** stop() with stoppingTimeout=0 must keep the Thread.join(0) semantics, i.e. wait until the thread exits. */
   @Test
   public void testNoArgStopJoinsWithZeroStoppingTimeout() throws Exception {
      startGroup(0L);
      assertNoArgStopJoins(Thread.State.WAITING);
   }

   private void startGroup(long stoppingTimeout) throws Exception {
      endpoint = new BlockingBroadcastEndpoint();
      dg = new DiscoveryGroup(RandomUtil.randomUUIDString(), RandomUtil.randomUUIDString(), 500L, stoppingTimeout, endpoint, null);
      dg.start();
      assertTrue(dg.isStarted());
      assertTrue(endpoint.receiving.await(10, TimeUnit.SECONDS), "discovery thread should be receiving");
   }

   private void assertNoArgStopJoins(Thread.State expectedJoinState) throws Exception {
      stopper = new Thread(dg::stop, "discovery-group-stopper");
      stopper.start();

      assertTrue(endpoint.closed.await(10, TimeUnit.SECONDS), "endpoint should have been closed");

      // the discovery thread is held by the endpoint, so the stopper can only be parked here if it's joining it
      Wait.assertTrue(() -> "stopper should be joining the discovery thread but was " + stopper.getState(),
                      () -> stopper.getState() == expectedJoinState, 10_000, 10);
      assertTrue(endpoint.discoveryThread.isAlive());

      endpoint.release();

      stopper.join(TimeUnit.SECONDS.toMillis(10));
      assertFalse(stopper.isAlive(), "stop() should return once the discovery thread exits");
      assertFalse(dg.isStarted(), "DiscoveryGroup should be stopped after stop()");
      // stop() joined the discovery thread, so it must be gone by the time stop() returns
      assertFalse(endpoint.discoveryThread.isAlive(), "stop() should have joined the discovery thread");
   }

   /**
    * Endpoint whose {@link #receiveBroadcast()} blocks, ignoring interrupts, until {@link #release()} is called. This
    * keeps the discovery thread alive after {@link #close(boolean)} so that a join on it would actually block.
    */
   private static final class BlockingBroadcastEndpoint implements BroadcastEndpoint, BroadcastEndpointFactory {

      final CountDownLatch receiving = new CountDownLatch(1);
      final CountDownLatch closed = new CountDownLatch(1);
      private final CountDownLatch released = new CountDownLatch(1);
      volatile Thread discoveryThread;

      void release() {
         released.countDown();
      }

      @Override
      public BroadcastEndpoint createBroadcastEndpoint() {
         return this;
      }

      @Override
      public void openClient() {
      }

      @Override
      public void openBroadcaster() {
      }

      @Override
      public void close(boolean isBroadcaster) {
         closed.countDown();
      }

      @Override
      public byte[] receiveBroadcast() {
         discoveryThread = Thread.currentThread();
         receiving.countDown();
         boolean interrupted = false;
         while (true) {
            try {
               released.await();
               break;
            } catch (InterruptedException e) {
               // DiscoveryGroup.stop() interrupts the thread; ignore it to simulate a thread that is slow to exit
               interrupted = true;
            }
         }
         if (interrupted) {
            Thread.currentThread().interrupt();
         }
         return null;
      }

      @Override
      public byte[] receiveBroadcast(long time, TimeUnit unit) {
         return receiveBroadcast();
      }

      @Override
      public void broadcast(byte[] data) {
      }
   }
}
