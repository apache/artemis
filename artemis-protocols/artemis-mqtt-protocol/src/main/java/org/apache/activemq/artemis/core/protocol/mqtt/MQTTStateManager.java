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

import java.lang.invoke.MethodHandles;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import io.netty.handler.codec.mqtt.MqttTopicSubscription;
import org.apache.activemq.artemis.api.core.ActiveMQBuffer;
import org.apache.activemq.artemis.api.core.Message;
import org.apache.activemq.artemis.api.core.QueueConfiguration;
import org.apache.activemq.artemis.api.core.RoutingType;
import org.apache.activemq.artemis.core.filter.Filter;
import org.apache.activemq.artemis.api.core.SimpleString;
import org.apache.activemq.artemis.core.filter.impl.FilterImpl;
import org.apache.activemq.artemis.core.journal.RecordInfo;
import org.apache.activemq.artemis.core.journal.collections.JournalHashMap;
import org.apache.activemq.artemis.core.journal.collections.JournalHashMapProvider;
import org.apache.activemq.artemis.core.message.impl.CoreMessage;
import org.apache.activemq.artemis.core.persistence.StorageManager;
import org.apache.activemq.artemis.core.persistence.impl.journal.JournalRecordIds;
import org.apache.activemq.artemis.core.persistence.impl.journal.OperationContextImpl;
import org.apache.activemq.artemis.core.server.ActiveMQServer;
import org.apache.activemq.artemis.core.server.MessageReference;
import org.apache.activemq.artemis.core.server.Queue;
import org.apache.activemq.artemis.utils.collections.LinkedListIterator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class MQTTStateManager {

   private static final Logger logger = LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());
   private static final Map<Integer, MQTTStateManager> INSTANCES = new ConcurrentHashMap<>();
   private final ActiveMQServer server;
   private final Map<String, MQTTSessionState> sessionStates = new ConcurrentHashMap<>();
   private Queue sessionStore;
   private final Map<String, MQTTConnection> connectedClients = new ConcurrentHashMap<>();
   private final boolean subscriptionPersistenceEnabled;
   private final JournalHashMapProvider<String, PacketIdCorrelationKey, Integer, Object> journalHashMapProvider;
   private final PacketIdCorrelationIndex packetIdCorrelationIndex;

   /**
    * {@link JournalHashMap#containsValue} is used to check whether a given packet ID is currently correlated. However,
    * since it's keyed by {@link PacketIdCorrelationKey} rather than by packet ID the check is O(n). Therefore, this
    * class maintains a plain O(1) reverse index of packet IDs.
    */
   private static final class PacketIdCorrelationIndex {

      private final Map<String, Set<Integer>> packetIdsByClientId = new ConcurrentHashMap<>();

      private final JournalHashMapProvider<String, PacketIdCorrelationKey, Integer, Object> provider;

      PacketIdCorrelationIndex(JournalHashMapProvider<String, PacketIdCorrelationKey, Integer, Object> provider) {
         this.provider = provider;
      }

      private Set<Integer> computeIfAbsent(String clientId) {
         return packetIdsByClientId.computeIfAbsent(clientId, id -> {
            Set<Integer> packetIds = ConcurrentHashMap.newKeySet();
            if (provider.containsMap(id)) {
               packetIds.addAll(provider.getMap(id).valuesCopy());
            }
            return packetIds;
         });
      }

      void add(String clientId, Integer packetId) {
         computeIfAbsent(clientId).add(packetId);
      }

      void remove(String clientId, Integer packetId) {
         if (packetId == null) {
            return;
         }
         Set<Integer> packetIds = packetIdsByClientId.get(clientId);
         if (packetIds != null) {
            packetIds.remove(packetId);
         }
      }

      boolean contains(String clientId, int packetId) {
         return computeIfAbsent(clientId).contains(packetId);
      }

      void clear(String clientId) {
         packetIdsByClientId.remove(clientId);
      }
   }

   /*
    * Even though there may be multiple instances of MQTTProtocolManager (e.g. for MQTT on different ports) we only want
    * one instance of MQTTSessionStateManager per-broker with the understanding that there can be multiple brokers in
    * the same JVM.
    */
   public static MQTTStateManager getInstance(ActiveMQServer server) {
      return INSTANCES.computeIfAbsent(System.identityHashCode(server), id -> new MQTTStateManager(server));
   }

   public static void removeInstance(ActiveMQServer server) {
      INSTANCES.remove(System.identityHashCode(server));
   }

   private MQTTStateManager(ActiveMQServer server) {
      this.server = server;
      this.subscriptionPersistenceEnabled = server.getConfiguration().isMqttSubscriptionPersistenceEnabled();
      this.journalHashMapProvider = new JournalHashMapProvider<>(server.getStorageManager()::generateID, server.getStorageManager(), PacketIdCorrelationKey.getPersister(), JournalRecordIds.MQTT_PACKET_ID_CORRELATION, OperationContextImpl::getContext, null, server.getIoCriticalErrorListener());
      this.packetIdCorrelationIndex = new PacketIdCorrelationIndex(journalHashMapProvider);
   }

   public void scanSessions() {
      List<MQTTSessionState> toRemove = new ArrayList<>();
      for (Map.Entry<String, MQTTSessionState> entry : sessionStates.entrySet()) {
         MQTTSessionState state = entry.getValue();
         logger.debug("Inspecting session: {}", state);
         int sessionExpiryInterval = state.getClientSessionExpiryInterval();
         if (!state.isAttached() && (sessionExpiryInterval == 0 || (sessionExpiryInterval > 0 && state.getDisconnectedTime() + (sessionExpiryInterval * 1000) < System.currentTimeMillis()))) {
            toRemove.add(state);
         }
         if (state.isWill() && !state.isAttached() && state.isFailed() && state.getWillDelayInterval() > 0 && state.getDisconnectedTime() + (state.getWillDelayInterval() * 1000) < System.currentTimeMillis()) {
            state.getSession().sendWillMessage();
         }
      }

      for (MQTTSessionState state : toRemove) {
         try {
            cleanUpAndUnregister(state);
         } catch (Exception e) {
            MQTTLogger.LOGGER.failedToRemoveSessionState(state.getClientId(), e);
         }
      }
   }

   /**
    * Clean up the session attached to the given state and then unregister the state.
    * <p>
    * Holding the lock for both steps mitigates a race with a client reconnecting with the same client ID. See
    * {@link MQTTSessionState#attach}.
    *
    * @param state the state to clean up and unregister
    */
   void cleanUpAndUnregister(MQTTSessionState state) throws Exception {
      synchronized (state) {
         // Bail out if the state is defunct (i.e. already cleaned up), if a client reconnected and reattached, or if
         // this is the placeholder state a session carries until its CONNECT is fully processed.
         if (state.isDefunct() || state.isAttached() || state.getClientId() == null) {
            return;
         }

         MQTTSession session = state.getSession();
         if (session != null) {
            if (state.isWill() && state.isFailed()) {
               session.sendWillMessage();
            }
            session.clean(false);
         } else {
            cleanDurableStateManually(state.getClientId(), state.getSubscriptionItems());
         }

         removeSessionState(state.getClientId(), state);
      }
   }

   /**
    * If the {@code MQTTSessionState} exists, but the corresponding {@code MQTTSession} doesn't then we must "manually"
    * clean up any left-over durable state.
    */
   private void cleanDurableStateManually(String clientId, Collection<SubscriptionItem> subs) throws Exception {
      removeDurableSubscriptionState(clientId);

      for (SubscriptionItem item : subs) {
         MQTTSubscriptionManager.cleanSubscriptionQueue(item.getSubscription().topicFilter(), clientId, server, (q) -> server.destroyQueue(q, null, true, false, true));
      }

      if (packetIdCorrelationExistsForClient(clientId)) {
         clearPacketIdCorrelation(clientId);
      }

      server.getPostOffice().deleteDuplicateCache(PacketIdCache.getCacheName(server.getInternalNamingPrefix(), clientId, PacketIdCache.TYPE.PUBLISH));
      server.getPostOffice().deleteDuplicateCache(PacketIdCache.getCacheName(server.getInternalNamingPrefix(), clientId, PacketIdCache.TYPE.PUBREC));
   }

   public record AttachResult(MQTTSessionState state, boolean sessionPresent) { }

   /**
    * Look up (creating one if necessary) the state for the specified client ID and attach the given session to it.
    * <p>
    * If {@link MQTTSessionState#attach} doesn't succeed the lookup starts over and the client gets a new state.
    */
   public AttachResult attachSession(String clientId, MQTTSession session) {
      while (true) {
         MQTTSessionState candidate = new MQTTSessionState(clientId);
         MQTTSessionState state = sessionStates.computeIfAbsent(clientId, key -> candidate);
         // [MQTT-3.1.2-4] the session is present if the state was already there, i.e. the candidate wasn't needed
         boolean sessionPresent = state != candidate;
         if (!sessionPresent) {
            logger.debug("Adding MQTT session state for: {}", clientId);
         }
         if (state.attach(session)) {
            return new AttachResult(state, sessionPresent);
         }
         // a concurrent cleanup unregistered the state before it could be attached, so start over with a new one
      }
   }

   /**
    * Get the state for the specified client ID, but only if it already exists.
    */
   public MQTTSessionState getSessionStateIfExists(String clientId) {
      return clientId != null ? sessionStates.get(clientId) : null;
   }

   /**
    * Remove the state for the specified client ID, but only if it is still mapped to the given state.
    * <p>
    * This is the only way to remove an entry from {@link #sessionStates}, which is why marking it defunct here is
    * enough to keep anything from attaching to a state which is no longer registered.
    *
    * @return {@code true} if the state was removed
    */
   public boolean removeSessionState(String clientId, MQTTSessionState state) {
      assert Thread.holdsLock(state) : "MQTT session state may only be unregistered while holding the lock on it";
      // the client ID is null for the placeholder state a session carries until its CONNECT is processed
      if (clientId == null) {
         return false;
      }
      logger.debug("Removing MQTT session state for: {}", clientId);
      boolean removed = sessionStates.remove(clientId, state);
      if (removed) {
         state.markDefunct();
      }
      return removed;
   }

   public void removeDurableSubscriptionState(String clientId) throws Exception {
      if (subscriptionPersistenceEnabled) {
         int deletedCount = sessionStore.deleteMatchingReferences(FilterImpl.createFilter(new StringBuilder(Message.HDR_LAST_VALUE_NAME).append(" = '").append(Filter.escapeLiteral(clientId)).append("'").toString()));
         logger.debug("Removed {} durable MQTT subscription record(s) for: {}", deletedCount, clientId);
      }
   }

   public Map<String, MQTTSessionState> getSessionStates() {
      return Collections.unmodifiableMap(sessionStates);
   }

   @Override
   public String toString() {
      return "MQTTSessionStateManager@" + Integer.toHexString(System.identityHashCode(this));
   }

   public void storeDurableState(MQTTSessionState state) throws Exception {
      if (subscriptionPersistenceEnabled) {
         logger.debug("Adding durable MQTT record for: {}", state.getClientId());
         StorageManager storageManager = server.getStorageManager();
         MQTTUtil.sendMessageDirectlyToQueue(storageManager, server.getPostOffice(), serializeState(state, storageManager.generateID()), sessionStore, null);
      }
   }

   public static CoreMessage serializeState(MQTTSessionState state, long messageID) {
      CoreMessage message = new CoreMessage().initBuffer(50).setMessageID(messageID);
      message.setAddress(MQTTUtil.MQTT_SESSION_STORE);
      message.setDurable(true);
      message.putStringProperty(Message.HDR_LAST_VALUE_NAME, state.getClientId());
      Map<String, SubscriptionItem> subscriptions = state.getSubscriptionsPlusID();
      ActiveMQBuffer buf = message.getBodyBuffer();

      /*
       * This byte represents the "version". If the payload changes at any point in the future then we can detect that
       * and adjust so that when users are upgrading we can still read the old data format.
       */
      buf.writeByte((byte) 0);

      buf.writeInt(subscriptions.size());
      logger.debug("Serializing {} subscriptions", subscriptions.size());
      for (SubscriptionItem item : subscriptions.values()) {
         MqttTopicSubscription sub = item.getSubscription();
         buf.writeString(sub.topicFilter());
         buf.writeInt(sub.option().qos().value());
         buf.writeBoolean(sub.option().isNoLocal());
         buf.writeBoolean(sub.option().isRetainAsPublished());
         buf.writeInt(sub.option().retainHandling().value());
         buf.writeNullableInt(item.getId());
      }

      buf.writeInt(state.getClientSessionExpiryInterval());

      return message;
   }

   public long getDurableSessionStateCount() {
      if (subscriptionPersistenceEnabled) {
         return sessionStore.getMessageCount();
      } else {
         return 0;
      }
   }

   public boolean isClientConnected(String clientId, MQTTConnection connection) {
      MQTTConnection connectedConn = connectedClients.get(clientId);

      if (connectedConn != null) {
         return connectedConn.equals(connection);
      }

      return false;
   }

   public boolean isClientConnected(String clientId) {
      return connectedClients.containsKey(clientId);
   }

   public void removeConnectedClient(String clientId) {
      connectedClients.remove(clientId);
   }

   /**
    * Claim the client ID for the given connection, but only if no other connection has already claimed it.
    *
    * @return {@code null} if the client ID was successfully claimed, otherwise the connection which already claimed it
    */
   public MQTTConnection claimClientId(String clientId, MQTTConnection connection) {
      return connectedClients.putIfAbsent(clientId, connection);
   }

   /**
    * Take the client ID over from the connection it was stolen from, but only if that connection still holds it.
    *
    * @return {@code true} if the client ID was taken over
    */
   public boolean takeOverClientId(String clientId, MQTTConnection stolenFrom, MQTTConnection connection) {
      return connectedClients.replace(clientId, stolenFrom, connection);
   }

   public MQTTConnection getConnectedClient(String clientId) {
      return connectedClients.get(clientId);
   }

   /**
    * For DEBUG only
    */
   public Map<String, MQTTConnection> getConnectedClients() {
      return connectedClients;
   }

   public void reload(RecordInfo recordInfo) {
      if (recordInfo.userRecordType == JournalRecordIds.MQTT_PACKET_ID_CORRELATION) {
         journalHashMapProvider.reload(recordInfo);
      }
   }

   public void putPacketIdCorrelation(String clientId, PacketIdCorrelationKey key, Integer packetId) {
      journalHashMapProvider.getMap(clientId).put(key, packetId);
      packetIdCorrelationIndex.add(clientId, packetId);
   }

   public Integer getPacketIdCorrelation(String clientId, PacketIdCorrelationKey key) {
      return journalHashMapProvider.getMap(clientId).get(key);
   }

   public Integer removePacketIdCorrelation(String clientId, PacketIdCorrelationKey key, long transactionId) {
      Integer removed = journalHashMapProvider.getMap(clientId).remove(key, transactionId);
      packetIdCorrelationIndex.remove(clientId, removed);
      return removed;
   }

   public void removePacketIdCorrelations(String clientId, SimpleString queueName) {
      if (clientId == null || queueName == null || !journalHashMapProvider.containsMap(clientId)) {
         return;
      }
      JournalHashMap<String, PacketIdCorrelationKey, Integer, Object> map = journalHashMapProvider.getMap(clientId);
      int released = 0;
      for (Map.Entry<PacketIdCorrelationKey, Integer> entry : map.entrySetCopy()) {
         if (queueName.equals(entry.getKey().getQueueName())) {
            Integer packetId = map.remove(entry.getKey());
            if (packetId != null) {
               packetIdCorrelationIndex.remove(clientId, packetId);
               released++;
            }
         }
      }
      if (released > 0) {
         logger.debug("Released {} packet ID correlation(s) for client {} on queue {}", released, clientId, queueName);
      }
   }

   public void clearPacketIdCorrelation(String clientId) {
      journalHashMapProvider.getMap(clientId).clear();
      journalHashMapProvider.removeMap(clientId);
      packetIdCorrelationIndex.clear(clientId);
   }

   public boolean packetIdCorrelationExists(String clientId, int packetId) {
      return packetIdCorrelationIndex.contains(clientId, packetId);
   }

   public boolean packetIdCorrelationExistsForClient(String clientId) {
      return journalHashMapProvider.containsMap(clientId);
   }

   public int getPacketIdCorrelationSize(String clientId) {
      return journalHashMapProvider.getMap(clientId).size();
   }

   public void init() throws Exception {
      if (subscriptionPersistenceEnabled) {
         this.sessionStore = server.createQueue(QueueConfiguration.of(MQTTUtil.MQTT_SESSION_STORE).setRoutingType(RoutingType.ANYCAST).setLastValue(true).setDurable(true).setInternal(true).setAutoCreateAddress(true), true);

         // load subscription data from queue
         try (LinkedListIterator<MessageReference> iterator = sessionStore.browserIterator()) {
            while (iterator.hasNext()) {
               Message message = iterator.next().getMessage();
               if (!(message instanceof CoreMessage)) {
                  MQTTLogger.LOGGER.sessionStateMessageIncorrectType(message.getClass().getName());
                  continue;
               }
               String clientId = message.getStringProperty(Message.HDR_LAST_VALUE_NAME);
               if (clientId == null || clientId.isEmpty()) {
                  MQTTLogger.LOGGER.sessionStateMessageBadClientId();
                  continue;
               }
               MQTTSessionState sessionState;
               try {
                  sessionState = new MQTTSessionState((CoreMessage) message);
               } catch (Exception e) {
                  MQTTLogger.LOGGER.errorDeserializingStateMessage(e);
                  continue;
               }
               sessionStates.put(clientId, sessionState);
            }
         } catch (NoSuchElementException ignored) {
            // this could happen through paging browsing
         }
         // scan now to clean out anything leftover from an ungraceful broker shutdown
         scanSessions();
      }
   }
}