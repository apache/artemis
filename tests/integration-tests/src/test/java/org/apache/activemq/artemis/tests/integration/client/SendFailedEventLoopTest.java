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
package org.apache.activemq.artemis.tests.integration.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.invoke.MethodHandles;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import io.netty.channel.Channel;
import org.apache.activemq.artemis.api.core.Message;
import org.apache.activemq.artemis.api.core.QueueConfiguration;
import org.apache.activemq.artemis.api.core.RoutingType;
import org.apache.activemq.artemis.api.core.SimpleString;
import org.apache.activemq.artemis.api.core.client.ClientMessage;
import org.apache.activemq.artemis.api.core.client.ClientProducer;
import org.apache.activemq.artemis.api.core.client.ClientSession;
import org.apache.activemq.artemis.api.core.client.ClientSessionFactory;
import org.apache.activemq.artemis.api.core.client.SendAcknowledgementHandler;
import org.apache.activemq.artemis.api.core.client.ServerLocator;
import org.apache.activemq.artemis.core.client.impl.ClientSessionInternal;
import org.apache.activemq.artemis.core.remoting.impl.netty.NettyConnection;
import org.apache.activemq.artemis.core.server.ActiveMQServer;
import org.apache.activemq.artemis.core.settings.impl.AddressFullMessagePolicy;
import org.apache.activemq.artemis.core.settings.impl.AddressSettings;
import org.apache.activemq.artemis.tests.util.ActiveMQTestBase;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class SendFailedEventLoopTest extends ActiveMQTestBase {

   private static final SimpleString ADDRESS = SimpleString.of("full-address");

   private ActiveMQServer server0;

   private AddressSettings fullPolicy() {
      return new AddressSettings().setMaxSizeMessages(10).setMaxSizeBytes(10000).setAddressFullMessagePolicy(AddressFullMessagePolicy.FAIL);
   }

   /**
    * Drives a real {@code ActiveMQAddressFullException} back to a core client and records where
    * {@link SendAcknowledgementHandler#sendFailed} is executed.
    */
   private Capture runSendFailed() throws Exception {
      server0 = createServer(false, createDefaultNettyConfig());
      server0.getConfiguration().clearAddressSettings();
      server0.getConfiguration().addAddressSetting("#", fullPolicy());
      server0.start();

      ServerLocator locator = createNettyNonHALocator().setConfirmationWindowSize(1024).setProducerWindowSize(-1).setBlockOnDurableSend(false).setBlockOnNonDurableSend(false);
      ClientSessionFactory sf = createSessionFactory(locator);
      ClientSession session = sf.createSession(false, true, true);
      session.createQueue(QueueConfiguration.of(ADDRESS).setRoutingType(RoutingType.ANYCAST));

      Channel channel = ((NettyConnection) ((ClientSessionInternal) session).getConnection().getTransportConnection()).getNettyChannel();

      Capture capture = new Capture(channel);
      session.setSendAcknowledgementHandler(capture);

      ClientProducer producer = session.createProducer(ADDRESS);

      for (int i = 0; i < 500 && capture.latch.getCount() > 0; i++) {
         ClientMessage message = session.createMessage(true);
         message.getBodyBuffer().writeBytes(new byte[1024]);
         producer.send(message);
      }

      assertTrue(capture.latch.await(30, TimeUnit.SECONDS), "sendFailed was never invoked - the address never reported full");
      return capture;
   }

   /**
    * The failure callback must not run on the Netty I/O thread that owns the connection. Everything the bridge does
    * from {@link SendAcknowledgementHandler#sendFailed} is blocking work that cannot safely run there.
    */
   @Test
   public void testSendFailedIsNotInvokedOnTheConnectionEventLoop() throws Exception {
      Capture capture = runSendFailed();

      assertFalse(capture.inEventLoop.get(), "sendFailed ran on the event loop owning its own connection (thread '" + capture.threadName.get() + "'). Stack was:\n" + capture.stack.get());
   }

   /**
    * While {@code sendFailed} is running, a task scheduled on the connection's event loop must still be able to
    * execute.
    */
   @Test
   public void testEventLoopStillRunsTasksWhileSendFailedExecutes() throws Exception {
      Capture capture = runSendFailed();

      Boolean ranDuringCallback = capture.taskRanDuringCallback.get();
      assertNotNull(ranDuringCallback, "no task was scheduled on the event loop");
      assertTrue(ranDuringCallback, "a task scheduled on the connection's event loop from within sendFailed never ran while sendFailed was still executing. Stack was:\n" + capture.stack.get());
   }

   private static final class Capture implements SendAcknowledgementHandler {

      private final Channel channel;
      private final CountDownLatch latch = new CountDownLatch(1);
      private final CountDownLatch scheduledTaskRan = new CountDownLatch(1);
      private final AtomicReference<Boolean> taskRanDuringCallback = new AtomicReference<>();
      private final AtomicReference<Boolean> inEventLoop = new AtomicReference<>();
      private final AtomicReference<String> threadName = new AtomicReference<>();
      private final AtomicReference<String> stack = new AtomicReference<>();

      private Capture(Channel channel) {
         this.channel = channel;
      }

      @Override
      public void sendAcknowledged(Message message) {
         // no-op
      }

      @Override
      public void sendFailed(Message message, Exception e) {
         if (!inEventLoop.compareAndSet(null, channel.eventLoop().inEventLoop())) {
            return;
         }
         threadName.set(Thread.currentThread().getName());
         stack.set(formatStack(Thread.currentThread().getStackTrace()));

         // Mirror SslHandler.safeClose: schedule a timer on the channel's executor and give it a
         // chance to run while we are still inside the callback.
         channel.eventLoop().schedule(scheduledTaskRan::countDown, 50, TimeUnit.MILLISECONDS);
         try {
            taskRanDuringCallback.set(scheduledTaskRan.await(3, TimeUnit.SECONDS));
         } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            taskRanDuringCallback.set(false);
         }

         latch.countDown();
      }

      private static String formatStack(StackTraceElement[] elements) {
         StringBuilder sb = new StringBuilder();
         for (StackTraceElement element : elements) {
            sb.append("\tat ").append(element).append('\n');
         }
         return sb.toString();
      }
   }
}
