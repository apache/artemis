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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicIntegerFieldUpdater;

import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.mqtt.MqttProperties;
import io.netty.handler.codec.mqtt.MqttQoS;
import io.netty.handler.codec.mqtt.MqttSubscriptionOption;
import io.netty.handler.codec.mqtt.MqttTopicSubscription;
import org.apache.activemq.artemis.api.core.ActiveMQBuffer;
import org.apache.activemq.artemis.api.core.Message;
import org.apache.activemq.artemis.api.core.SimpleString;
import org.apache.activemq.artemis.core.message.impl.CoreMessage;
import org.apache.activemq.artemis.core.postoffice.Address;
import org.apache.activemq.artemis.core.postoffice.impl.AddressImpl;
import org.apache.activemq.artemis.core.server.ServerConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class MQTTSessionState {

   private static final Logger logger = LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

   private volatile MQTTSession session;

   private final String clientId;

   private final ConcurrentMap<String, SubscriptionItem> subscriptionItems = new ConcurrentHashMap<>();

   /**
    * Records packet IDs of inbound QoS2 PUBLISH messages (client &rarr; broker). The ID is added when the broker
    * receives the PUBLISH and removed when the client completes the handshake with PUBREL, preventing duplicate
    * processing of the same message.
    */
   protected PacketIdCache publishCache;

   /**
    * Records packet IDs of outbound QoS2 messages (broker &rarr; client) that have reached the PUBREC stage. The
    * ID is added when the broker receives PUBREC and removed when the client sends PUBCOMP, ensuring the broker can
    * resume the handshake after a reconnect.
    */
   protected PacketIdCache pubRecCache;

   private volatile boolean attached = false;

   private boolean defunct = false;

   private volatile long disconnectedTime = 0;

   private PacketIdGenerator packetIdGenerator;

   private int clientSessionExpiryInterval;

   private boolean isWill = false;

   private ByteBuf willMessage;

   private String willTopic;

   private int willQoSLevel;

   private boolean willRetain = false;

   private long willDelayInterval = 0;

   private MqttProperties willPublishProperties = MqttProperties.NO_PROPERTIES;

   private WillStatus willStatus = WillStatus.NOT_SENT;

   private boolean failed = false;

   private int clientMaxPacketSize = 0;

   private Map<Integer, String> clientTopicAliases;

   private Integer clientTopicAliasMaximum;

   private Map<String, Integer> serverTopicAliases;

   private Deque<Integer> releasedServerTopicAliases;

   private Map<Integer, CoreDeliveryInfo> coreDeliveryInfos;

   private static final AtomicIntegerFieldUpdater<MQTTSessionState> SEND_QUOTA_UPDATER = AtomicIntegerFieldUpdater.newUpdater(MQTTSessionState.class, "sendQuota");
   private volatile int sendQuota = 0;

   public MQTTSessionState(String clientId) {
      this.clientId = clientId;
   }

   /**
    * This constructor deserializes subscription data from a message. The format is as follows.
    * <ul>
    * <li>byte: version
    * <li>int: subscription count
    * </ul>
    *  There may be 0 or more subscriptions. The subscription format is as follows.
    * <ul>
    * <li>String: topic name
    * <li>int: QoS
    * <li>boolean: no-local
    * <li>boolean: retain as published
    * <li>int: retain handling
    * <li>int (nullable): subscription identifier
    * </ul>
    *
    * @param message the message holding the MQTT session data
    */
   public MQTTSessionState(CoreMessage message) {
      logger.debug("Deserializing MQTT subscriptions from {}", message);
      this.clientId = message.getStringProperty(Message.HDR_LAST_VALUE_NAME);
      ActiveMQBuffer buf = message.getDataBuffer();

      // no need to use the version at this point
      byte version = buf.readByte();

      int subscriptionCount = buf.readInt();
      logger.debug("Deserializing {} subscriptions", subscriptionCount);
      for (int i = 0; i < subscriptionCount; i++) {
         String topicName = buf.readString();
         MqttQoS qos = MqttQoS.valueOf(buf.readInt());
         boolean nolocal = buf.readBoolean();
         boolean retainAsPublished = buf.readBoolean();
         MqttSubscriptionOption.RetainedHandlingPolicy retainedHandlingPolicy = MqttSubscriptionOption.RetainedHandlingPolicy.valueOf(buf.readInt());
         Integer subscriptionId = buf.readNullableInt();

         subscriptionItems.put(topicName, SubscriptionItem.of(new MqttTopicSubscription(topicName, new MqttSubscriptionOption(qos, nolocal, retainAsPublished, retainedHandlingPolicy)), subscriptionId));
      }

      if (buf.readable()) {
         clientSessionExpiryInterval = buf.readInt();
         disconnectedTime = System.currentTimeMillis();
      }
   }

   public MQTTSession getSession() {
      return session;
   }

   /**
    * Attach the given session to this state.
    * <p>
    * Attaching is {@code synchronized} on {@code this} which makes it mutually exclusive with
    * {@link MQTTStateManager#cleanUpAndUnregister}.
    *
    * @return {@code true} if attached; {@code false} if a cleanup has unregistered this state, in which case the caller
    * must look the client ID up again and attach to the state it gets back
    */
   synchronized boolean attach(MQTTSession session) {
      if (defunct) {
         return false;
      }
      this.session = session;
      this.disconnectedTime = 0;
      this.attached = true;
      session.setSessionState(this);
      return true;
   }

   public synchronized void detach() {
      this.disconnectedTime = System.currentTimeMillis();
      this.attached = false;
   }

   /**
    * Mark this state as no longer registered with the {@link MQTTStateManager} so that nothing can attach to it. Only
    * called while unregistering the state, which happens under this same lock.
    */
   synchronized void markDefunct() {
      this.defunct = true;
   }

   synchronized boolean isDefunct() {
      return defunct;
   }

   public synchronized void clear() throws Exception {
      subscriptionItems.clear();
      if (session != null) {
         getPublishCache().clear();
         getPubRecCache().clear();
      }
      if (packetIdGenerator != null) {
         packetIdGenerator.clear();
      }
      disconnectedTime = 0;
      if (willMessage != null) {
         willMessage.clear();
         willMessage = null;
      }
      willStatus = WillStatus.NOT_SENT;
      failed = false;
      willDelayInterval = 0;
      willPublishProperties = MqttProperties.NO_PROPERTIES;
      willRetain = false;
      willTopic = null;
      clientMaxPacketSize = 0;
      clearTopicAliases();
      clientTopicAliasMaximum = 0;
   }

   public int generatePacketId() {
      if (packetIdGenerator == null) {
         packetIdGenerator = new PacketIdGenerator();
      }
      int result = packetIdGenerator.generatePacketId();
      return result;
   }

   public boolean isAttached() {
      return attached;
   }

   public Map<String, SubscriptionItem> getSubscriptionsPlusID() {
      return new HashMap<>(subscriptionItems);
   }

   public Collection<SubscriptionItem> getSubscriptionItems() {
      return new HashSet(subscriptionItems.values());
   }

   public void addSubscription(SubscriptionItem item) {
      subscriptionItems.put(item.getSubscription().topicFilter(), item);
   }

   public void removeSubscription(String topicFilter) throws Exception {
      subscriptionItems.remove(topicFilter);
   }

   public SubscriptionItem getSubscriptionItem(String topicFilter) {
      return subscriptionItems.get(topicFilter);
   }

   /**
    * {@return the subscription whose consumer has the given ID, or {@code null} if none does}
    */
   public SubscriptionItem getSubscriptionItemForConsumer(long consumerId) {
      for (SubscriptionItem item : subscriptionItems.values()) {
         ServerConsumer consumer = item.getConsumer();
         if (consumer != null && consumer.getID() == consumerId) {
            return item;
         }
      }
      return null;
   }

   public List<Integer> getMatchingSubscriptionIdentifiers(String address) {
      String topic = MQTTUtil.getMqttTopicFromCoreAddress(address, session.getServer().getConfiguration().getWildcardConfiguration());
      Address topicToMatch = new AddressImpl(SimpleString.of(topic), MQTTUtil.MQTT_WILDCARD);
      List<Integer> result = null;
      for (SubscriptionItem item : subscriptionItems.values()) {
         Integer matchingId = item.getMatchingId(topicToMatch);
         if (matchingId != null) {
            if (result == null) {
               result = new ArrayList<>();
            }
            result.add(matchingId);
         }
      }
      return result;
   }

   public String getClientId() {
      return clientId;
   }

   public long getDisconnectedTime() {
      return disconnectedTime;
   }

   public int getClientSessionExpiryInterval() {
      return clientSessionExpiryInterval;
   }

   public void setClientSessionExpiryInterval(int sessionExpiryInterval) {
      this.clientSessionExpiryInterval = sessionExpiryInterval;
   }

   public boolean isWill() {
      return isWill;
   }

   public void setWill(boolean will) {
      isWill = will;
   }

   public ByteBuf getWillMessage() {
      return willMessage;
   }

   public void setWillMessage(ByteBuf willMessage) {
      this.willMessage = willMessage;
   }

   public String getWillTopic() {
      return willTopic;
   }

   public void setWillTopic(String willTopic) {
      this.willTopic = willTopic;
   }

   public int getWillQoSLevel() {
      return willQoSLevel;
   }

   public void setWillQoSLevel(int willQoSLevel) {
      this.willQoSLevel = willQoSLevel;
   }

   public boolean isWillRetain() {
      return willRetain;
   }

   public void setWillRetain(boolean willRetain) {
      this.willRetain = willRetain;
   }

   public long getWillDelayInterval() {
      return willDelayInterval;
   }

   public void setWillDelayInterval(long willDelayInterval) {
      this.willDelayInterval = willDelayInterval;
   }

   public void setWillPublishProperties(MqttProperties willPublishProperties) {
      this.willPublishProperties = willPublishProperties;
   }

   public MqttProperties getWillPublishProperties() {
      return willPublishProperties;
   }

   public WillStatus getWillStatus() {
      return willStatus;
   }

   public void setWillStatus(WillStatus willStatus) {
      this.willStatus = willStatus;
   }

   public boolean isFailed() {
      return failed;
   }

   public void setFailed(boolean failed) {
      this.failed = failed;
   }

   public int getClientMaxPacketSize() {
      return clientMaxPacketSize;
   }

   public void setClientMaxPacketSize(int clientMaxPacketSize) {
      this.clientMaxPacketSize = clientMaxPacketSize;
   }

   public void putClientTopicAlias(Integer alias, String topicName) {
      if (clientTopicAliases == null) {
         clientTopicAliases = new HashMap<>();
      }
      clientTopicAliases.put(alias, topicName);
   }

   public String getClientTopicAlias(Integer alias) {
      String result;

      if (clientTopicAliases == null) {
         result = null;
      } else {
         result = clientTopicAliases.get(alias);
      }

      return result;
   }

   public Integer getClientTopicAliasMaximum() {
      return clientTopicAliasMaximum;
   }

   public void setClientTopicAliasMaximum(Integer clientTopicAliasMaximum) {
      this.clientTopicAliasMaximum = clientTopicAliasMaximum;
   }

   public synchronized Integer addServerTopicAlias(String topicName) {
      if (serverTopicAliases == null) {
         serverTopicAliases = new ConcurrentHashMap<>();
      }
      if (releasedServerTopicAliases != null && !releasedServerTopicAliases.isEmpty()) {
         Integer releasedAlias = releasedServerTopicAliases.pop();
         serverTopicAliases.put(topicName, releasedAlias);
         return releasedAlias;
      }
      Integer alias = serverTopicAliases.size() + 1;
      if (alias <= clientTopicAliasMaximum) {
         serverTopicAliases.put(topicName, alias);
         return alias;
      } else {
         return null;
      }
   }

   public Integer getServerTopicAlias(String topicName) {
      return serverTopicAliases == null ? null : serverTopicAliases.get(topicName);
   }

   /**
    * Forget an alias the client was never told about, e.g. because the packet that introduced it was discarded. The
    * alias can then be used for another topic.
    */
   public synchronized void removeServerTopicAlias(String topicName) {
      Integer alias = serverTopicAliases == null ? null : serverTopicAliases.remove(topicName);
      if (alias != null) {
         if (releasedServerTopicAliases == null) {
            releasedServerTopicAliases = new ArrayDeque<>();
         }
         releasedServerTopicAliases.push(alias);
      }
   }

   public synchronized void clearTopicAliases() {
      if (clientTopicAliases != null) {
         clientTopicAliases.clear();
         clientTopicAliases = null;
      }
      if (serverTopicAliases != null) {
         serverTopicAliases.clear();
         serverTopicAliases = null;
      }
      releasedServerTopicAliases = null;
   }

   public CoreDeliveryInfo getCoreDeliveryInfo(Integer packetId) {
      return coreDeliveryInfos == null ? null : coreDeliveryInfos.get(packetId);
   }

   public void putCoreDeliveryInfo(Integer packetId, CoreDeliveryInfo coreDeliveryInfo) {
      if (coreDeliveryInfos == null) {
         coreDeliveryInfos = new ConcurrentHashMap<>();
      }
      coreDeliveryInfos.put(packetId, coreDeliveryInfo);
   }

   public CoreDeliveryInfo removeCoreDeliveryInfo(Integer packetId) {
      if (coreDeliveryInfos != null) {
         return coreDeliveryInfos.remove(packetId);
      } else {
         return null;
      }
   }

   public boolean coreDeliveryInfoExists(Integer packetId) {
      return coreDeliveryInfos == null ? false : coreDeliveryInfos.containsKey(packetId);
   }

   public void removeCoreDeliveryInfos(SimpleString queueName) {
      if (coreDeliveryInfos == null) {
         return;
      }
      int removed = 0;
      int originalSendQuota = -1;
      Iterator<CoreDeliveryInfo> iterator = coreDeliveryInfos.values().iterator();
      while (iterator.hasNext()) {
         if (queueName.equals(iterator.next().getQueueName())) {
            iterator.remove();
            int currentSendQuota = getAndDecrementSendQuota();
            if (removed == 0) {
               originalSendQuota = currentSendQuota;
            }
            removed++;
         }
      }
      if (removed > 0) {
         logger.debug("Discarded {} in-delivery info(s) for client {} on queue {}", removed, clientId, queueName);
         if (session != null) {
            session.promptDelivery(originalSendQuota);
         }
      }
   }

   public void clearCoreDeliveryInfo() {
      if (coreDeliveryInfos != null) {
         coreDeliveryInfos.clear();
      }
   }

   @Override
   public String toString() {
      return "MQTTSessionState[session=" + session +
         ", clientId=" + clientId +
         ", subscriptionItems=" + subscriptionItems +
         ", publishCache=" + publishCache +
         ", pubRecCache=" + pubRecCache +
         ", attached=" + attached +
         ", packetIdGenerator=" + packetIdGenerator +
         ", disconnectedTime=" + disconnectedTime +
         ", sessionExpiryInterval=" + clientSessionExpiryInterval +
         ", isWill=" + isWill +
         ", willMessage=" + willMessage +
         ", willTopic=" + willTopic +
         ", willQoSLevel=" + willQoSLevel +
         ", willRetain=" + willRetain +
         ", willDelayInterval=" + willDelayInterval +
         ", failed=" + failed +
         ", maxPacketSize=" + clientMaxPacketSize +
         "]@" + System.identityHashCode(this);
   }

   public PacketIdCache getPublishCache() {
      Objects.requireNonNull(session, "session is null");
      if (publishCache == null) {
         publishCache = new PacketIdCache(session, PacketIdCache.TYPE.PUBLISH);
      }
      return publishCache;
   }

   public PacketIdCache getPubRecCache() {
      Objects.requireNonNull(session, "session is null");
      if (pubRecCache == null) {
         pubRecCache = new PacketIdCache(session, PacketIdCache.TYPE.PUBREC);
      }
      return pubRecCache;
   }

   public int getSendQuota() {
      return sendQuota;
   }

   /**
    * Reserves one unit of send quota if, and only if, doing so would not exceed {@code max}. Done atomically so that
    * concurrent deliveries across different subscriptions on this session can't race past the limit.
    *
    * @return {@code true} if a unit of quota was reserved, {@code false} if {@code max} would have been exceeded
    */
   public boolean tryReserveSendQuota(int max) {
      while (true) {
         int current = sendQuota;
         if (current >= max) {
            return false;
         }
         if (SEND_QUOTA_UPDATER.compareAndSet(this, current, current + 1)) {
            return true;
         }
      }
   }

   public int getAndDecrementSendQuota() {
      return SEND_QUOTA_UPDATER.getAndDecrement(this);
   }

   public void resetSendQuota() {
      SEND_QUOTA_UPDATER.set(this, 0);
   }

   private class PacketIdGenerator {
      private static final int INITIAL_ID = 0;

      private int currentId = INITIAL_ID;

      private int generatePacketId() {
         final int start = currentId;
         do {
            // wrap around to the start if we reach the max
            if (++currentId > MQTTUtil.TWO_BYTE_INT_MAX) {
               currentId = INITIAL_ID;
            }
            // check to see if we looped all the way back around to where we started
            if (start == currentId) {
               // this detects an edge case where the same ID is acked & then generated again
               if (currentId != INITIAL_ID && !packetIdInUse(currentId)) {
                  break;
               }
               throw MQTTBundle.BUNDLE.unableToGenerateID();
            }
         }
         while (packetIdInUse(currentId) || currentId == INITIAL_ID);
         return currentId;
      }

      /**
       * Checks to see if the packet ID is in use already for either QoS 1 or QoS 2
       */
      private boolean packetIdInUse(int packetId) {
         return coreDeliveryInfoExists(packetId) ||
            (session != null &&
               session.getStateManager() != null &&
               session.getStateManager().packetIdCorrelationExistsForClient(clientId) &&
               session.getStateManager().packetIdCorrelationExists(clientId, packetId)) ||
            (pubRecCache != null &&
               pubRecCache.contains(packetId));
      }

      private void clear() {
         currentId = INITIAL_ID;
      }
   }

   public enum WillStatus {
      NOT_SENT, SENT, SENDING;

      public byte getStatus() {
         return switch (this) {
            case NOT_SENT -> 0;
            case SENT -> 1;
            case SENDING -> 2;
            default -> -1;
         };
      }

      public static WillStatus getStatus(byte status) {
         return switch (status) {
            case 0 -> NOT_SENT;
            case 1 -> SENT;
            case 2 -> SENDING;
            default -> null;
         };
      }
   }
}
