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
package org.apache.activemq.artemis.tests.integration.mqtt5;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import io.netty.handler.codec.mqtt.MqttMessageType;
import io.netty.handler.codec.mqtt.MqttSubAckMessage;

import org.apache.activemq.artemis.core.protocol.mqtt.MQTTInterceptor;
import org.apache.activemq.artemis.core.protocol.mqtt.MQTTReasonCodes;
import org.apache.activemq.artemis.core.security.Role;
import org.apache.activemq.artemis.core.settings.impl.AddressSettings;
import org.apache.activemq.artemis.utils.RandomUtil;
import org.apache.activemq.artemis.utils.Wait;
import org.eclipse.paho.mqttv5.client.MqttClient;
import org.eclipse.paho.mqttv5.client.MqttConnectionOptionsBuilder;
import org.eclipse.paho.mqttv5.common.MqttException;
import org.eclipse.paho.mqttv5.common.MqttMessage;
import org.eclipse.paho.mqttv5.common.MqttSubscription;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Regression tests for the consumer replacement the broker performs when a re-subscribe flips the no-local option.
 * <p>
 * The replacement reuses the existing consumer ID, so the old consumer must be deregistered from the session by
 * identity rather than by ID alone. Doing that lets the replacement be created before the old consumer is closed,
 * which is what these tests pin down: the queue must never be left without a consumer, and a replacement that cannot
 * be created must leave the existing consumer in place.
 */
public class ConsumerReplacementTest extends MQTT5TestSupport {

   private static final String SUBSCRIBER_CLIENT_ID = "replacement-subscriber";
   private static final String PUBLISHER_CLIENT_ID = "replacement-publisher";

   private static final String PURGE_TOPIC = "replacement/purge";
   private static final String SECURITY_TOPIC = "replacement/security";

   @Override
   public boolean isSecurityEnabled() {
      return true;
   }

   @Override
   public void configureBroker() throws Exception {
      super.configureBroker();

      // scoped to the one topic so the other test is unaffected
      AddressSettings purgeOnNoConsumers = new AddressSettings()
         .setMaxSizeBytes(999999999)
         .setAutoCreateQueues(true)
         .setAutoCreateAddresses(true)
         .setDefaultPurgeOnNoConsumers(true);
      server.getAddressSettingsRepository().addMatch("replacement.purge", purgeOnNoConsumers);
   }

   /**
    * On a queue configured with purge-on-no-consumers, replacing the consumer must not leave the queue without one
    * even briefly. The refs cancelled by closing the old consumer are returned to the queue asynchronously, so a queue
    * that has dropped to zero consumers by then purges them, silently discarding unacknowledged QoS 1 messages.
    */
   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testInFlightMessageSurvivesReplacementWithPurgeOnNoConsumers() throws Exception {
      final List<Integer> arrived = Collections.synchronizedList(new ArrayList<>());

      MqttClient subscriber = connect(SUBSCRIBER_CLIENT_ID, true, message -> arrived.add(message.getId()));
      MqttClient publisher = connect(PUBLISHER_CLIENT_ID, false, null);

      subscriber.subscribe(new MqttSubscription[]{subscription(PURGE_TOPIC, false)});

      publisher.publish(PURGE_TOPIC, RandomUtil.randomBytes(), AT_LEAST_ONCE, false);
      Wait.assertEquals(1, arrived::size, 10000, 25);

      // flipping no-local makes the broker replace the consumer on the very same subscription queue
      subscriber.subscribe(new MqttSubscription[]{subscription(PURGE_TOPIC, true)});

      // the unacknowledged message must be redelivered through the replacement rather than purged
      Wait.assertEquals(2, arrived::size, 10000, 25);

      subscriber.messageArrivedComplete(arrived.get(1), AT_LEAST_ONCE);
      Wait.assertEquals(0, () -> getProtocolManager().getStateManager().getPacketIdCorrelationSize(SUBSCRIBER_CLIENT_ID), 10000, 25);

      disconnect(subscriber, publisher);
   }

   /**
    * A replacement consumer that cannot be created must leave the subscription working. If the existing consumer were
    * closed first, a revoked CONSUME permission would close it and then fail, and because the stored subscription
    * still carries the original options a later re-subscribe with those options is treated as a no-op, so the
    * subscription would report success while delivering nothing.
    */
   @Test
   @Timeout(DEFAULT_TIMEOUT_SEC)
   public void testFailedReplacementLeavesSubscriptionWorking() throws Exception {
      final List<Integer> arrived = Collections.synchronizedList(new ArrayList<>());

      MqttClient subscriber = connect(SUBSCRIBER_CLIENT_ID, false, message -> arrived.add(message.getId()));
      MqttClient publisher = connect(PUBLISHER_CLIENT_ID, false, null);

      subscriber.subscribe(new MqttSubscription[]{subscription(SECURITY_TOPIC, false)});

      // read the reason code off the wire so the assertion reflects what the broker actually answered
      List<Integer> subAckReasonCodes = Collections.synchronizedList(new ArrayList<>());
      MQTTInterceptor subAckWatcher = (packet, connection) -> {
         if (packet.fixedHeader().messageType() == MqttMessageType.SUBACK && packet instanceof MqttSubAckMessage subAck) {
            subAckReasonCodes.addAll(subAck.payload().reasonCodes());
         }
         return true;
      };
      server.getRemotingService().addOutgoingInterceptor(subAckWatcher);

      setConsumeAllowed(false);
      // the replacement cannot be created, so the SUBSCRIBE must fail without disturbing the existing consumer
      try {
         subscriber.subscribe(new MqttSubscription[]{subscription(SECURITY_TOPIC, true)});
      } catch (MqttException expected) {
         // Paho surfaces an unsuccessful SUBACK as an exception; the reason code is asserted from the SUBACK itself
      }
      // asserted so that the test cannot pass vacuously if the revocation ever stops taking effect
      Wait.assertEquals(1, subAckReasonCodes::size, 10000, 25);
      assertEquals(Byte.toUnsignedInt(MQTTReasonCodes.NOT_AUTHORIZED), subAckReasonCodes.get(0), "the replacement SUBSCRIBE should have been refused");
      setConsumeAllowed(true);

      // re-subscribing with the original options is a no-op for the broker, so the original consumer has to be alive
      subscriber.subscribe(new MqttSubscription[]{subscription(SECURITY_TOPIC, false)});

      publisher.publish(SECURITY_TOPIC, RandomUtil.randomBytes(), AT_LEAST_ONCE, false);
      Wait.assertEquals(1, arrived::size, 10000, 25);

      disconnect(subscriber, publisher);
   }

   private MqttSubscription subscription(String topic, boolean noLocal) {
      MqttSubscription subscription = new MqttSubscription(topic, AT_LEAST_ONCE);
      subscription.setNoLocal(noLocal);
      return subscription;
   }

   private void setConsumeAllowed(boolean allowed) {
      Set<Role> roles = new HashSet<>();
      roles.add(new Role("full", true, allowed, true, true, true, true, true, true, true, true, false, false));
      // SecurityStoreImpl listens on the repository and invalidates its authorization cache on change
      server.getSecurityRepository().addMatch("#", roles);
   }

   private MqttClient connect(String clientId, boolean manualAcks, Consumer<MqttMessage> onMessage) throws Exception {
      MqttClient client = createPahoClient(clientId);
      client.setManualAcks(manualAcks);
      if (onMessage != null) {
         client.setCallback(new DefaultMqttCallback() {
            @Override
            public void messageArrived(String topic, MqttMessage message) {
               onMessage.accept(message);
            }
         });
      }
      client.connect(new MqttConnectionOptionsBuilder()
                        .username(fullUser)
                        .password(fullPass.getBytes(StandardCharsets.UTF_8))
                        .cleanStart(false)
                        .sessionExpiryInterval(300L)
                        .build());
      return client;
   }

   private void disconnect(MqttClient... clients) throws Exception {
      for (MqttClient client : clients) {
         client.disconnect();
         client.close();
      }
   }
}
