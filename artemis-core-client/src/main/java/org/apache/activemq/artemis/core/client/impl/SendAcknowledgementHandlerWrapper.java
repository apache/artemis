/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.activemq.artemis.core.client.impl;

import java.util.concurrent.Executor;

import org.apache.activemq.artemis.api.core.ICoreMessage;
import org.apache.activemq.artemis.api.core.Message;
import org.apache.activemq.artemis.api.core.client.SendAcknowledgementHandler;
import org.apache.activemq.artemis.utils.actors.Actor;

public class SendAcknowledgementHandlerWrapper implements SendAcknowledgementHandler {

   /**
    * A single callback to hand off to {@link #messageActor}. A {@code null} {@link #exception} means the send was
    * acknowledged, otherwise it failed.
    */
   private record Callback(Message message, Exception exception) { }

   private SendAcknowledgementHandler wrapped;

   private final Actor<Callback> messageActor;

   public SendAcknowledgementHandlerWrapper(SendAcknowledgementHandler wrapped, Executor executor) {
      this.wrapped = wrapped;
      messageActor = new Actor<>(executor, this::onCallback);
   }

   private void onCallback(Callback callback) {
      if (callback.exception() == null) {
         wrapped.sendAcknowledged(callback.message());
      } else {
         wrapped.sendFailed(callback.message(), callback.exception());
      }
   }

   @Override
   public void sendAcknowledged(Message message) {
      act(message, null);
   }

   @Override
   public void sendFailed(Message message, Exception e) {
      act(message, e);
   }

   /**
    * Both callbacks are dispatched through the same {@link Actor} so that neither ever runs on the Netty event loop
    * which delivered the response. Running them inline there risks deadlocking the event loop.
    */
   private void act(Message message, Exception e) {
      ICoreMessage msg = message.toCore();

      // It is possible that a SendAcknowledgementHandler might be called twice due to subsequent
      // packet confirmations on the same connection. Using this flag avoids that possibility.
      if (!msg.isConfirmed()) {
         try {
            messageActor.act(new Callback(message, e));
         } finally {
            msg.setConfirmed(true);
         }
      }
   }
}
