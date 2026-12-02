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
package org.apache.activemq.artemis.tests.unit.core.client.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.apache.activemq.artemis.api.core.Message;
import org.apache.activemq.artemis.api.core.client.SendAcknowledgementHandler;
import org.apache.activemq.artemis.core.client.impl.ClientMessageImpl;
import org.apache.activemq.artemis.core.client.impl.SendAcknowledgementHandlerWrapper;
import org.apache.activemq.artemis.tests.util.ActiveMQTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class SendAcknowledgementHandlerWrapperTest extends ActiveMQTestBase {

   private static final String EXECUTOR_THREAD_NAME = "send-ack-handler-wrapper-test";

   private ExecutorService executor;

   @BeforeEach
   public void setUpExecutor() {
      executor = Executors.newSingleThreadExecutor(r -> new Thread(r, EXECUTOR_THREAD_NAME));
   }

   @AfterEach
   public void tearDownExecutor() {
      if (executor != null) {
         executor.shutdownNow();
      }
   }

   /**
    * {@link ClientMessageImpl} is used deliberately: it is the only {@code ICoreMessage} which actually implements the
    * {@code confirmed} flag the wrapper relies on to suppress duplicate callbacks.
    */
   private static Message newMessage(long id) {
      ClientMessageImpl message = new ClientMessageImpl();
      message.setMessageID(id);
      message.setConfirmed(false);
      return message;
   }

   @Test
   public void testSendFailedIsNotCalledOnTheCallingThread() throws Exception {
      CountDownLatch latch = new CountDownLatch(1);
      AtomicReference<Thread> handlerThread = new AtomicReference<>();
      AtomicReference<Exception> handlerException = new AtomicReference<>();

      SendAcknowledgementHandler wrapper = new SendAcknowledgementHandlerWrapper(new SendAcknowledgementHandler() {
         @Override
         public void sendAcknowledged(Message message) {
         }

         @Override
         public void sendFailed(Message message, Exception e) {
            handlerThread.set(Thread.currentThread());
            handlerException.set(e);
            latch.countDown();
         }
      }, executor);

      Exception failure = new Exception("it failed");
      wrapper.sendFailed(newMessage(1), failure);

      assertTrue(latch.await(5, TimeUnit.SECONDS), "sendFailed was never dispatched");
      assertNotSame(Thread.currentThread(), handlerThread.get(), "sendFailed ran inline on the calling thread");
      assertEquals(EXECUTOR_THREAD_NAME, handlerThread.get().getName());
      assertSame(failure, handlerException.get());
   }

   @Test
   public void testSendAcknowledgedIsNotCalledOnTheCallingThread() throws Exception {
      CountDownLatch latch = new CountDownLatch(1);
      AtomicReference<Thread> handlerThread = new AtomicReference<>();

      SendAcknowledgementHandler wrapper = new SendAcknowledgementHandlerWrapper(message -> {
         handlerThread.set(Thread.currentThread());
         latch.countDown();
      }, executor);

      wrapper.sendAcknowledged(newMessage(1));

      assertTrue(latch.await(5, TimeUnit.SECONDS), "sendAcknowledged was never dispatched");
      assertNotSame(Thread.currentThread(), handlerThread.get(), "sendAcknowledged ran inline on the calling thread");
      assertEquals(EXECUTOR_THREAD_NAME, handlerThread.get().getName());
   }

   /**
    * Both callbacks share one actor, so a failure which follows an ack for the same message must still be suppressed
    * and callbacks must be delivered in the order they were raised.
    */
   @Test
   public void testCallbacksAreOrderedAndDeliveredOnlyOnce() throws Exception {
      final int numMessages = 100;
      CountDownLatch latch = new CountDownLatch(numMessages);
      List<String> calls = new ArrayList<>();

      SendAcknowledgementHandler wrapper = new SendAcknowledgementHandlerWrapper(new SendAcknowledgementHandler() {
         @Override
         public void sendAcknowledged(Message message) {
            calls.add("ack-" + message.getMessageID());
            latch.countDown();
         }

         @Override
         public void sendFailed(Message message, Exception e) {
            calls.add("fail-" + message.getMessageID());
            latch.countDown();
         }
      }, executor);

      List<String> expected = new ArrayList<>();
      for (int i = 0; i < numMessages; i++) {
         Message message = newMessage(i);
         if (i % 2 == 0) {
            wrapper.sendAcknowledged(message);
            expected.add("ack-" + i);
            // a duplicate confirmation on the same connection must be ignored
            wrapper.sendFailed(message, new Exception("duplicate"));
         } else {
            wrapper.sendFailed(message, new Exception("it failed"));
            expected.add("fail-" + i);
            wrapper.sendAcknowledged(message);
         }
      }

      assertTrue(latch.await(10, TimeUnit.SECONDS), "not every callback was dispatched");
      assertEquals(expected, calls);
   }
}
