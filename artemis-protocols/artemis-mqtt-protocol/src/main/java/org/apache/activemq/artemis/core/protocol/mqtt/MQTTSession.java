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
package org.apache.activemq.artemis.core.protocol.mqtt;

import java.lang.invoke.MethodHandles;
import java.util.Collection;
import java.util.UUID;

import io.netty.buffer.EmptyByteBuf;
import io.netty.buffer.PooledByteBufAllocator;
import io.netty.handler.codec.mqtt.MqttMessageBuilders;
import io.netty.handler.codec.mqtt.MqttPublishMessage;
import io.netty.handler.codec.mqtt.MqttQoS;
import org.apache.activemq.artemis.api.core.ActiveMQSecurityException;
import org.apache.activemq.artemis.core.config.WildcardConfiguration;
import org.apache.activemq.artemis.core.persistence.CoreMessageObjectPools;
import org.apache.activemq.artemis.core.persistence.OperationContext;
import org.apache.activemq.artemis.core.server.ActiveMQServer;
import org.apache.activemq.artemis.core.server.ServerConsumer;
import org.apache.activemq.artemis.core.server.impl.ServerSessionImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class MQTTSession {

   private static final Logger logger = LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

   private final String id = UUID.randomUUID().toString();

   private MQTTProtocolHandler protocolHandler;

   private MQTTSubscriptionManager subscriptionManager;

   private MQTTSessionCallback sessionCallback;

   private ServerSessionImpl serverSession;

   private MQTTPublishManager mqttPublishManager;

   private MQTTConnectionManager mqttConnectionManager;

   private MQTTRetainMessageManager retainMessageManager;

   private MQTTConnection connection;

   protected MQTTSessionState state;

   private volatile boolean stopped = false;

   private MQTTProtocolManager protocolManager;

   private MQTTStateManager stateManager;

   private boolean clean;

   private WildcardConfiguration wildcardConfiguration;

   private CoreMessageObjectPools coreMessageObjectPools = new CoreMessageObjectPools();

   private MQTTVersion version = null;

   private boolean usingServerKeepAlive = false;

   private final OperationContext inboundContext;

   private final OperationContext outboundContext;

   public MQTTSession(MQTTProtocolHandler protocolHandler,
                      MQTTConnection connection,
                      MQTTProtocolManager protocolManager,
                      WildcardConfiguration wildcardConfiguration) {
      this.protocolHandler = protocolHandler;
      this.protocolManager = protocolManager;
      this.stateManager = protocolManager.getStateManager();
      this.wildcardConfiguration = wildcardConfiguration;
      this.connection = connection;
      connection.setSession(this);
      this.inboundContext = protocolHandler.getServer().newOperationContext();
      this.outboundContext = protocolHandler.getServer().newOperationContext();

      mqttConnectionManager = new MQTTConnectionManager(this);
      mqttPublishManager = new MQTTPublishManager(this, protocolManager.isCloseMqttConnectionOnPublishAuthorizationFailure());
      sessionCallback = new MQTTSessionCallback(this, connection, protocolManager.getDefaultMaximumInFlightPublishMessages());
      subscriptionManager = new MQTTSubscriptionManager(this);
      retainMessageManager = new MQTTRetainMessageManager(this);

      // placeholder state until CONNECT is processed and the real state is attached
      state = new MQTTSessionState((String) null);

      logger.debug("MQTT session created: {}", id);
   }

   void start() throws Exception {
      if (stopped) {
         logger.debug("Not starting MQTT session {} because it has already been stopped", this);
         return;
      }
      subscriptionManager.start();
   }

   /*
    * This method is only called by MQTTConnectionManager.disconnect
    * which is synchronized with MQTTConnectionManager.connect
    */
   void stop(boolean failure) throws Exception {
      assert Thread.holdsLock(mqttConnectionManager) : "MQTT session may only be stopped while holding the lock on its connection manager";

      if (!stopped) {
         protocolHandler.stop();
         mqttPublishManager.stop();

         final MQTTSessionState state = this.state;
         synchronized (state) {
            /*
             * Another connection may have taken this client's state over (e.g. via link stealing) in which case the
             * state - along with its subscriptions, their consumers, and its clean-up - belongs to that connection
             * now, so this session must only tear down what is strictly its own.
             */
            if (!ownsState(state)) {
               logger.debug("Leaving MQTT session state for {} alone because another session has taken it over", state.getClientId());
               closeServerSession(failure);
            } else {
               state.setFailed(failure);
               subscriptionManager.stop();

               closeServerSession(failure);

               state.detach();
               state.clearTopicAliases();
               state.resetSendQuota();
               state.clearCoreDeliveryInfo();

               if (getVersion() == MQTTVersion.MQTT_5) {
                  if (state.getClientSessionExpiryInterval() == 0) {
                     if (state.isWill() && failure) {
                        // If the session expires the will message must be sent no matter the will delay
                        sendWillMessage();
                     }
                     stateManager.cleanUpAndUnregister(state);
                  }
               } else {
                  if (state.isWill() && failure) {
                     sendWillMessage();
                  }
                  if (isClean() || state.getClientSessionExpiryInterval() == 0) {
                     stateManager.cleanUpAndUnregister(state);
                  }
               }
            }
         }
      }
      stopped = true;
   }

   private void closeServerSession(boolean failure) throws Exception {
      if (serverSession != null) {
         serverSession.stop();
         serverSession.close(failure);
      }
   }

   /**
    * {@return whether this session is the one currently attached to the given state; a session which hasn't attached
    * yet carries a placeholder state which no other session can own}
    */
   private boolean ownsState(MQTTSessionState state) {
      MQTTSession attached = state.getSession();
      return attached == null || attached == this;
   }

   boolean getStopped() {
      return stopped;
   }

   void setStopped(boolean stopped) {
      this.stopped = stopped;
   }

   boolean isClean() {
      return clean;
   }

   void setClean(boolean clean) {
      this.clean = clean;
   }

   MQTTPublishManager getMqttPublishManager() {
      return mqttPublishManager;
   }

   MQTTSessionState getState() {
      return state;
   }

   MQTTConnectionManager getConnectionManager() {
      return mqttConnectionManager;
   }

   ServerSessionImpl getServerSession() {
      return serverSession;
   }

   ActiveMQServer getServer() {
      return protocolHandler.getServer();
   }

   MQTTSubscriptionManager getSubscriptionManager() {
      return subscriptionManager;
   }

   MQTTProtocolHandler getProtocolHandler() {
      return protocolHandler;
   }

   MQTTSessionCallback getSessionCallback() {
      return sessionCallback;
   }

   private int promptOffset;

   /**
    * Prompt all consumers for delivery if we were at or near the in-flight limit. Call this after freeing quota to wake
    * waiting subscriptions.
    *
    * @param quota the relevant in-flight quota value
    */
   void promptDelivery(int quota) {
      int max = sessionCallback.getMaxInFlightPublishMessages();
      if (quota >= max) {
         Collection<ServerConsumer> consumers = serverSession.getServerConsumers();
         ServerConsumer[] arr = consumers.toArray(ServerConsumer[]::new);
         int start = promptOffset;
         promptOffset = (start + 1) % arr.length;

         // rotate the starting consumer each call to avoid starvation from deterministic iteration order
         for (int i = 0; i < arr.length; i++) {
            arr[(start + i) % arr.length].promptDelivery();
         }
      }
   }

   void setServerSession(ServerSessionImpl serverSession) {
      this.serverSession = serverSession;
   }

   void setSessionState(MQTTSessionState state) {
      this.state = state;
   }

   MQTTRetainMessageManager getRetainMessageManager() {
      return retainMessageManager;
   }

   MQTTConnection getConnection() {
      return connection;
   }

   MQTTProtocolManager getProtocolManager() {
      return protocolManager;
   }

   MQTTStateManager getStateManager() {
      return stateManager;
   }

   void clean(boolean enforceSecurity) throws Exception {
      subscriptionManager.clean(enforceSecurity);
      state.clear();
   }

   public WildcardConfiguration getWildcardConfiguration() {
      return wildcardConfiguration;
   }

   public void setWildcardConfiguration(WildcardConfiguration wildcardConfiguration) {
      this.wildcardConfiguration = wildcardConfiguration;
   }

   public OperationContext getInboundContext() {
      return inboundContext;
   }

   public OperationContext getOutboundContext() {
      return outboundContext;
   }

   public CoreMessageObjectPools getCoreMessageObjectPools() {
      return coreMessageObjectPools;
   }

   public void setVersion(MQTTVersion version) {
      this.version = version;
   }

   public MQTTVersion getVersion() {
      return this.version;
   }

   public boolean isUsingServerKeepAlive() {
      return usingServerKeepAlive;
   }

   public void setUsingServerKeepAlive(boolean usingServerKeepAlive) {
      this.usingServerKeepAlive = usingServerKeepAlive;
   }

   public void sendWillMessage() {
      final MQTTSessionState state = getState();
      synchronized (state) {
         if (state.getWillStatus() == MQTTSessionState.WillStatus.NOT_SENT) {
            try {
               state.setWillStatus(MQTTSessionState.WillStatus.SENDING);
               MqttPublishMessage publishMessage = MqttMessageBuilders
                       .publish()
                       .messageId(0)
                       .qos(MqttQoS.valueOf(state.getWillQoSLevel()))
                       .retained(state.isWillRetain())
                       .topicName(state.getWillTopic())
                       .payload(state.getWillMessage() == null ? new EmptyByteBuf(PooledByteBufAllocator.DEFAULT) : state.getWillMessage())
                       .properties(state.getWillPublishProperties()).build();
               logger.debug("{} sending will message: {}", this, publishMessage);
               getMqttPublishManager().sendToQueue(publishMessage, true);
               state.setWillStatus(MQTTSessionState.WillStatus.SENT);
               state.setWillMessage(null);
            } catch (ActiveMQSecurityException e) {
               state.setWillStatus(MQTTSessionState.WillStatus.NOT_SENT);
               MQTTLogger.LOGGER.authorizationFailureSendingWillMessage(e.getMessage());
            } catch (Exception e) {
               state.setWillStatus(MQTTSessionState.WillStatus.NOT_SENT);
               MQTTLogger.LOGGER.errorSendingWillMessage(e);
            }
         }
      }
   }

   @Override
   public String toString() {
      return "MQTTSession[" +
         "coreSessionId: " + (serverSession != null ? serverSession.getName() : "null") +
         ", clientId: " + state.getClientId() +
         "]";
   }
}
