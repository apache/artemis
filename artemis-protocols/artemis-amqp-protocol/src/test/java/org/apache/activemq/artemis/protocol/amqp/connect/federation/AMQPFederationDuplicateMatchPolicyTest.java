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
package org.apache.activemq.artemis.protocol.amqp.connect.federation;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;

import org.apache.activemq.artemis.api.core.ActiveMQException;
import org.apache.activemq.artemis.core.config.WildcardConfiguration;
import org.apache.activemq.artemis.core.config.impl.ConfigurationImpl;
import org.apache.activemq.artemis.core.server.ActiveMQServer;
import org.apache.activemq.artemis.core.server.plugin.ActiveMQServerBasePlugin;
import org.apache.activemq.artemis.protocol.amqp.connect.AMQPBrokerConnection;
import org.apache.activemq.artemis.protocol.amqp.federation.FederationReceiveFromAddressPolicy;
import org.apache.activemq.artemis.protocol.amqp.federation.FederationReceiveFromQueuePolicy;
import org.apache.qpid.proton.engine.Link;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests that a federation rejects a match policy added under a name it already holds instead of
 * silently replacing the existing policy manager. Duplicate policy names are not permitted by the
 * federation configuration definition, so on the federation target they can only arrive from a
 * remote peer over the control link. Silently replacing orphans the initialized manager which left
 * itself registered as a server binding plugin and on management while running, and those
 * registrations are only unwound through the manager tracked in the policy map, leaking them for
 * the life of the broker for every duplicate received.
 */
public class AMQPFederationDuplicateMatchPolicyTest {

   private ActiveMQServer server;
   private AMQPBrokerConnection brokerConnection;
   private TestFederationSource federation;

   @BeforeEach
   public void createResources() throws Exception {
      server = mock(ActiveMQServer.class);
      when(server.getConfiguration()).thenReturn(mock(ConfigurationImpl.class));
      when(server.getScheduledPool()).thenReturn(mock(ScheduledExecutorService.class));

      brokerConnection = mock(AMQPBrokerConnection.class);
      when(brokerConnection.getServer()).thenReturn(server);

      federation = new TestFederationSource(brokerConnection);
   }

   @Test
   public void testDuplicateQueueMatchPolicyIsRejected() throws Exception {
      federation.addQueueMatchPolicy(queuePolicy("dupe-policy"));

      assertThrows(ActiveMQException.class, () -> federation.addQueueMatchPolicy(queuePolicy("dupe-policy")),
                   "adding a queue match policy with an already used name must be rejected");

      // The duplicate must be refused before a second policy manager is initialized, the orphaned
      // leak starts with the server plugin registration the replaced manager would never unwind.
      verify(server, times(1)).registerBrokerPlugin(any(ActiveMQServerBasePlugin.class));
   }

   @Test
   public void testDuplicateAddressMatchPolicyIsRejected() throws Exception {
      federation.addAddressMatchPolicy(addressPolicy("dupe-policy"));

      assertThrows(ActiveMQException.class, () -> federation.addAddressMatchPolicy(addressPolicy("dupe-policy")),
                   "adding an address match policy with an already used name must be rejected");

      verify(server, times(1)).registerBrokerPlugin(any(ActiveMQServerBasePlugin.class));
   }

   @Test
   public void testDistinctPolicyNamesAreAcceptedAcrossTypes() throws Exception {
      federation.addQueueMatchPolicy(queuePolicy("policy-1"));
      federation.addQueueMatchPolicy(queuePolicy("policy-2"));

      // Queue and address policies live in separate namespaces, the same name across the two
      // types is legitimate and must keep working after the duplicate guard is in place.
      federation.addAddressMatchPolicy(addressPolicy("policy-1"));

      verify(server, times(3)).registerBrokerPlugin(any(ActiveMQServerBasePlugin.class));
   }

   private FederationReceiveFromQueuePolicy queuePolicy(String name) {
      return new FederationReceiveFromQueuePolicy(name, true, true, 0, 0, false, 0,
                                                  List.of(), List.of(), Map.of(), null, new WildcardConfiguration());
   }

   private FederationReceiveFromAddressPolicy addressPolicy(String name) {
      return new FederationReceiveFromAddressPolicy(name, true, true, 0, 0, 1, false, false,
                                                    List.of(), List.of(), Map.of(), null, new WildcardConfiguration());
   }

   /*
    * Federation source used as a concrete federation instance to exercise the shared match policy
    * registration paths. Capabilities are fixed to avoid depending on link properties that only
    * exist once a control link is open, none of the tested paths need them.
    */
   private static class TestFederationSource extends AMQPFederationSource {

      // Empty link properties leave the capabilities at the V1 defaults (no FQQN subscriptions).
      private final AMQPFederationCapabilities capabilities = new AMQPFederationCapabilities().initialize(mock(Link.class));

      TestFederationSource(AMQPBrokerConnection brokerConnection) {
         super("test-federation", Collections.emptyMap(), brokerConnection);
      }

      @Override
      public synchronized AMQPFederationCapabilities getCapabilities() {
         return capabilities;
      }
   }
}
