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
package org.apache.activemq.artemis.tests.integration.amqp.connect;

import javax.jms.Connection;
import javax.jms.ConnectionFactory;
import javax.jms.Message;
import javax.jms.MessageConsumer;
import javax.jms.MessageProducer;
import javax.jms.Session;
import javax.jms.TextMessage;
import java.lang.invoke.MethodHandles;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.apache.activemq.artemis.api.core.QueueConfiguration;
import org.apache.activemq.artemis.api.core.RoutingType;
import org.apache.activemq.artemis.api.core.SimpleString;
import org.apache.activemq.artemis.api.core.management.BrokerConnectionControl;
import org.apache.activemq.artemis.api.core.management.RemoteBrokerConnectionControl;
import org.apache.activemq.artemis.core.config.amqpBrokerConnectivity.AMQPBrokerConnectConfiguration;
import org.apache.activemq.artemis.core.config.amqpBrokerConnectivity.AMQPFederatedBrokerConnectionElement;
import org.apache.activemq.artemis.core.config.amqpBrokerConnectivity.AMQPFederationAddressPolicyElement;
import org.apache.activemq.artemis.core.config.amqpBrokerConnectivity.AMQPFederationQueuePolicyElement;
import org.apache.activemq.artemis.core.server.ActiveMQServer;
import org.apache.activemq.artemis.core.server.impl.AddressInfo;
import org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConsumerControl;
import org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationControl;
import org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationLocalPolicyControl;
import org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationLocalPolicyControlType;
import org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationManagementSupport;
import org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationProducerControl;
import org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationRemotePolicyControlType;
import org.apache.activemq.artemis.protocol.amqp.proton.AmqpSupport;
import org.apache.activemq.artemis.tests.integration.amqp.AmqpClientTestSupport;
import org.apache.activemq.artemis.tests.util.CFUtil;
import org.apache.activemq.artemis.utils.Wait;
import org.apache.qpid.protonj2.test.driver.ProtonTestClient;
import org.apache.qpid.protonj2.test.driver.ProtonTestServer;
import org.apache.qpid.protonj2.test.driver.matchers.messaging.MessageAnnotationsMatcher;
import org.apache.qpid.protonj2.test.driver.matchers.transport.TransferPayloadCompositeMatcher;
import org.apache.qpid.protonj2.test.driver.matchers.types.EncodedAmqpValueMatcher;
import org.hamcrest.Matchers;
import org.jgroups.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.apache.activemq.artemis.protocol.amqp.connect.AMQPBrokerConnectionConstants.BROKER_CONNECTION_INFO;
import static org.apache.activemq.artemis.protocol.amqp.connect.AMQPBrokerConnectionConstants.CONNECTION_NAME;
import static org.apache.activemq.artemis.protocol.amqp.connect.AMQPBrokerConnectionConstants.NODE_ID;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConstants.AUTO_CREATE;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConstants.AUTO_DELETE;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConstants.AUTO_DELETE_DELAY;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConstants.AUTO_DELETE_MSG_COUNT;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConstants.ENABLE_DIVERT_BINDINGS;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConstants.ALLOW_WILDCARD_GROUPINGS;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConstants.ADDRESS_INCLUDES;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConstants.MAX_HOPS;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConstants.ADDRESS_RECEIVER_IDLE_TIMEOUT;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConstants.ADD_ADDRESS_POLICY;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConstants.ADD_QUEUE_POLICY;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConstants.FEDERATION_ADDRESS_RECEIVER;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConstants.FEDERATION_CONFIGURATION;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConstants.FEDERATION_CONTROL_LINK;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConstants.FEDERATION_EVENT_LINK;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConstants.FEDERATION_NAME;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConstants.FEDERATION_POLICY_NAME;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConstants.FEDERATION_QUEUE_RECEIVER;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConstants.FEDERATION_RECEIVER_PRIORITY;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConstants.OPERATION_TYPE;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConstants.POLICY_NAME;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConstants.QUEUE_INCLUDES;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConstants.QUEUE_INCLUDE_FEDERATED;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConstants.QUEUE_PRIORITY_ADJUSTMENT;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConstants.QUEUE_RECEIVER_IDLE_TIMEOUT;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConstants.RECEIVER_CREDITS;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationConstants.RECEIVER_CREDITS_LOW;
import static org.apache.activemq.artemis.protocol.amqp.connect.federation.AMQPFederationPolicySupport.DEFAULT_QUEUE_RECEIVER_PRIORITY_ADJUSTMENT;
import static org.hamcrest.CoreMatchers.allOf;
import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.CoreMatchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Tests that the broker create management objects for federation configurations.
 */
class AMQPFederationManagementTest extends AmqpClientTestSupport {

   private static final Logger logger = LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

   @Override
   protected String getConfiguredProtocols() {
      return "AMQP,CORE";
   }

   @Override
   protected ActiveMQServer createServer() throws Exception {
      // Creates the broker used to make the outgoing connection. The port passed is for
      // that brokers acceptor. The test server connected to by the broker binds to a random port.
      return createServer(AMQP_PORT, false);
   }

   @Test
   @Timeout(20)
   public void testFederationCreatesManagementResourcesForAddressPolicyConfigurations() throws Exception {
      try (ProtonTestServer peer = new ProtonTestServer()) {
         peer.expectSASLAnonymousConnect();
         peer.expectOpen().respond();
         peer.expectBegin().respond();
         peer.expectAttach().ofSender()
                            .withDesiredCapability(FEDERATION_CONTROL_LINK.toString())
                            .respond()
                            .withOfferedCapabilities(FEDERATION_CONTROL_LINK.toString());
         peer.expectAttach().ofReceiver()
                            .withSenderSettleModeSettled()
                            .withSource().withDynamic(true)
                            .and()
                            .withDesiredCapability(FEDERATION_EVENT_LINK.toString())
                            .respondInKind()
                            .withTarget().withAddress("test-dynamic-events");
         peer.expectFlow().withLinkCredit(10);
         peer.start();

         final URI remoteURI = peer.getServerURI();
         logger.info("Test started, peer listening on: {}", remoteURI);

         final AMQPFederationAddressPolicyElement receiveFromAddress = new AMQPFederationAddressPolicyElement();
         receiveFromAddress.setName("address-policy");
         receiveFromAddress.addToIncludes(getTestName());

         final AMQPFederatedBrokerConnectionElement element = new AMQPFederatedBrokerConnectionElement();
         element.setName(getTestName());
         element.addLocalAddressPolicy(receiveFromAddress);

         final AMQPBrokerConnectConfiguration amqpConnection =
            new AMQPBrokerConnectConfiguration(getTestName(), "tcp://" + remoteURI.getHost() + ":" + remoteURI.getPort());
         amqpConnection.setReconnectAttempts(0);// No reconnects
         amqpConnection.addElement(element);

         server.getConfiguration().addAMQPConnection(amqpConnection);
         server.start();

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         peer.expectAttach().ofReceiver()
                            .withDesiredCapability(FEDERATION_ADDRESS_RECEIVER.toString())
                            .withName(allOf(containsString(getTestName()),
                                            containsString("address-receiver"),
                                            containsString(server.getNodeID().toString())))
                            .respond()
                            .withOfferedCapabilities(FEDERATION_ADDRESS_RECEIVER.toString());
         peer.expectFlow().withLinkCredit(1000);

         server.createQueue(QueueConfiguration.of(getTestName()).setRoutingType(RoutingType.MULTICAST)
                                                                .setAddress(getTestName())
                                                                .setAutoCreated(false));

         Wait.assertTrue(() -> server.queueQuery(SimpleString.of(getTestName())).isExists());

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         final String brokerConnectionName = getTestName();

         final BrokerConnectionControl brokerConnection =
            server.getManagementService().getBrokerConnectionControl(brokerConnectionName);

         assertNotNull(brokerConnection);
         assertTrue(brokerConnection.isConnected());

         final String federationResourceName = AMQPFederationManagementSupport.getFederationSourceResourceName(getTestName(), getTestName());
         final String policyResourceName = AMQPFederationManagementSupport.getFederationSourcePolicyResourceName(getTestName(), getTestName(), "address-policy");
         final String consumerResourceName = AMQPFederationManagementSupport.getFederationSourceAddressConsumerResourceName(getTestName(), getTestName(), "address-policy", getTestName());

         final AMQPFederationControl federationControl =
            (AMQPFederationControl) server.getManagementService().getUntypedControl(federationResourceName);
         final AMQPFederationLocalPolicyControl addressPolicyControl =
            (AMQPFederationLocalPolicyControl) server.getManagementService().getUntypedControl(policyResourceName);

         assertNotNull(federationControl);
         assertEquals(getTestName(), federationControl.getName());
         assertEquals(0, federationControl.getMessagesReceived());
         assertEquals(0, federationControl.getMessagesSent());

         assertNotNull(addressPolicyControl);
         assertEquals("address-policy", addressPolicyControl.getName());
         assertEquals(0, addressPolicyControl.getMessagesReceived());

         final AMQPFederationConsumerControl consumerControl = (AMQPFederationConsumerControl)
            server.getManagementService().getUntypedControl(consumerResourceName);

         assertNotNull(consumerControl);
         assertEquals(getTestName(), consumerControl.getAddress());
         assertEquals(0, consumerControl.getMessagesReceived());

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         brokerConnection.stop();

         // Stopping the connection should remove the federation consumer management objects.
         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(consumerResourceName) == null, 5_000, 100);

         assertNotNull(server.getManagementService().getUntypedControl(policyResourceName));

         server.getBrokerConnections().forEach((connection) -> {
            try {
               connection.shutdown();
            } catch (Exception e) {
               fail("Broker connection shutdown should not have thrown an exception");
            }
         });

         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(policyResourceName) == null, 5_000, 100);
         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(federationResourceName) == null, 5_000, 100);
         Wait.assertTrue(() -> server.getManagementService().getBrokerConnectionControl(brokerConnectionName) == null, 5_000, 100);

         peer.close();
      }
   }

   @Test
   @Timeout(20)
   public void testFederationRemovesAddressConsumerManagementWhenConnectionDrops() throws Exception {
      try (ProtonTestServer peer = new ProtonTestServer()) {
         peer.expectSASLAnonymousConnect();
         peer.expectOpen().respond();
         peer.expectBegin().respond();
         peer.expectAttach().ofSender()
                            .withDesiredCapability(FEDERATION_CONTROL_LINK.toString())
                            .respond()
                            .withOfferedCapabilities(FEDERATION_CONTROL_LINK.toString());
         peer.expectAttach().ofReceiver()
                            .withSenderSettleModeSettled()
                            .withSource().withDynamic(true)
                            .and()
                            .withDesiredCapability(FEDERATION_EVENT_LINK.toString())
                            .respondInKind()
                            .withTarget().withAddress("test-dynamic-events");
         peer.expectFlow().withLinkCredit(10);
         peer.start();

         final URI remoteURI = peer.getServerURI();
         logger.info("Test started, peer listening on: {}", remoteURI);

         final AMQPFederationAddressPolicyElement receiveFromAddress = new AMQPFederationAddressPolicyElement();
         receiveFromAddress.setName("address-policy");
         receiveFromAddress.addToIncludes(getTestName());

         final AMQPFederatedBrokerConnectionElement element = new AMQPFederatedBrokerConnectionElement();
         element.setName(getTestName());
         element.addLocalAddressPolicy(receiveFromAddress);

         final AMQPBrokerConnectConfiguration amqpConnection =
            new AMQPBrokerConnectConfiguration(getTestName(), "tcp://" + remoteURI.getHost() + ":" + remoteURI.getPort());
         amqpConnection.setReconnectAttempts(0);// No reconnects
         amqpConnection.addElement(element);

         server.getConfiguration().addAMQPConnection(amqpConnection);
         server.start();

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         peer.expectAttach().ofReceiver()
                            .withDesiredCapability(FEDERATION_ADDRESS_RECEIVER.toString())
                            .withName(allOf(containsString(getTestName()),
                                            containsString("address-receiver"),
                                            containsString(server.getNodeID().toString())))
                            .respond()
                            .withOfferedCapabilities(FEDERATION_ADDRESS_RECEIVER.toString());
         peer.expectFlow().withLinkCredit(1000);

         server.createQueue(QueueConfiguration.of(getTestName()).setRoutingType(RoutingType.MULTICAST)
                                                                .setAddress(getTestName())
                                                                .setAutoCreated(false));

         Wait.assertTrue(() -> server.queueQuery(SimpleString.of(getTestName())).isExists());

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         final BrokerConnectionControl brokerConnection =
            server.getManagementService().getBrokerConnectionControl(getTestName());

         assertNotNull(brokerConnection);
         assertTrue(brokerConnection.isConnected());

         final String federationResourceName = AMQPFederationManagementSupport.getFederationSourceResourceName(getTestName(), getTestName());
         final String policyResourceName = AMQPFederationManagementSupport.getFederationSourcePolicyResourceName(getTestName(), getTestName(), "address-policy");
         final String consumerResourceName = AMQPFederationManagementSupport.getFederationSourceAddressConsumerResourceName(getTestName(), getTestName(), "address-policy", getTestName());

         final AMQPFederationControl federationControl =
            (AMQPFederationControl) server.getManagementService().getUntypedControl(federationResourceName);
         final AMQPFederationLocalPolicyControl addressPolicyControl =
            (AMQPFederationLocalPolicyControl) server.getManagementService().getUntypedControl(policyResourceName);
         final AMQPFederationConsumerControl consumerControl = (AMQPFederationConsumerControl)
            server.getManagementService().getUntypedControl(consumerResourceName);

         assertNotNull(federationControl);
         assertNotNull(addressPolicyControl);
         assertNotNull(consumerControl);

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         peer.close();

         // Closing the connection without a detach or close frame should still cleanup the management
         // resources for the consumer but the policy views should still be in place
         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(consumerResourceName) == null, 5_000, 100);
         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(policyResourceName) != null, 5_000, 100);
      }
   }

   @Test
   @Timeout(20)
   public void testFederationRemovesAddressConsumerManagementWhenBrokerConnectionStopped() throws Exception {
      try (ProtonTestServer peer = new ProtonTestServer()) {
         peer.expectSASLAnonymousConnect();
         peer.expectOpen().respond();
         peer.expectBegin().respond();
         peer.expectAttach().ofSender()
                            .withDesiredCapability(FEDERATION_CONTROL_LINK.toString())
                            .respond()
                            .withOfferedCapabilities(FEDERATION_CONTROL_LINK.toString());
         peer.expectAttach().ofReceiver()
                            .withSenderSettleModeSettled()
                            .withSource().withDynamic(true)
                            .and()
                            .withDesiredCapability(FEDERATION_EVENT_LINK.toString())
                            .respondInKind()
                            .withTarget().withAddress("test-dynamic-events");
         peer.expectFlow().withLinkCredit(10);
         peer.start();

         final URI remoteURI = peer.getServerURI();
         logger.info("Test started, peer listening on: {}", remoteURI);

         final AMQPFederationAddressPolicyElement receiveFromAddress = new AMQPFederationAddressPolicyElement();
         receiveFromAddress.setName("address-policy");
         receiveFromAddress.addToIncludes(getTestName());

         final AMQPFederatedBrokerConnectionElement element = new AMQPFederatedBrokerConnectionElement();
         element.setName(getTestName());
         element.addLocalAddressPolicy(receiveFromAddress);

         final AMQPBrokerConnectConfiguration amqpConnection =
            new AMQPBrokerConnectConfiguration(getTestName(), "tcp://" + remoteURI.getHost() + ":" + remoteURI.getPort());
         amqpConnection.setReconnectAttempts(0);// No reconnects
         amqpConnection.addElement(element);

         server.getConfiguration().addAMQPConnection(amqpConnection);
         server.start();

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         peer.expectAttach().ofReceiver()
                            .withDesiredCapability(FEDERATION_ADDRESS_RECEIVER.toString())
                            .withName(allOf(containsString(getTestName()),
                                            containsString("address-receiver"),
                                            containsString(server.getNodeID().toString())))
                            .respond()
                            .withOfferedCapabilities(FEDERATION_ADDRESS_RECEIVER.toString());
         peer.expectFlow().withLinkCredit(1000);

         server.createQueue(QueueConfiguration.of(getTestName()).setRoutingType(RoutingType.MULTICAST)
                                                                .setAddress(getTestName())
                                                                .setAutoCreated(false));

         Wait.assertTrue(() -> server.queueQuery(SimpleString.of(getTestName())).isExists());

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         final BrokerConnectionControl brokerConnection =
            server.getManagementService().getBrokerConnectionControl(getTestName());

         assertNotNull(brokerConnection);
         assertTrue(brokerConnection.isConnected());

         final String federationResourceName = AMQPFederationManagementSupport.getFederationSourceResourceName(getTestName(), getTestName());
         final String policyResourceName = AMQPFederationManagementSupport.getFederationSourcePolicyResourceName(getTestName(), getTestName(), "address-policy");
         final String consumerResourceName = AMQPFederationManagementSupport.getFederationSourceAddressConsumerResourceName(getTestName(), getTestName(), "address-policy", getTestName());

         final AMQPFederationControl federationControl =
            (AMQPFederationControl) server.getManagementService().getUntypedControl(federationResourceName);
         final AMQPFederationLocalPolicyControl addressPolicyControl =
            (AMQPFederationLocalPolicyControl) server.getManagementService().getUntypedControl(policyResourceName);
         final AMQPFederationConsumerControl consumerControl = (AMQPFederationConsumerControl)
            server.getManagementService().getUntypedControl(consumerResourceName);

         assertNotNull(federationControl);
         assertNotNull(addressPolicyControl);
         assertNotNull(consumerControl);

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         peer.expectConnectionToDrop();

         brokerConnection.stop();

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         // Closing the connection without a detach or close frame should still cleanup the management
         // resources for the consumer but the policy views should still be in place
         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(consumerResourceName) == null, 5_000, 100);

         assertNotNull(server.getManagementService().getUntypedControl(policyResourceName));

         peer.close();
      }
   }

   @Test
   @Timeout(20)
   public void testFederationCreatesManagementResourcesForQueuePolicyConfigurations() throws Exception {
      try (ProtonTestServer peer = new ProtonTestServer()) {
         peer.expectSASLAnonymousConnect();
         peer.expectOpen().respond();
         peer.expectBegin().respond();
         peer.expectAttach().ofSender()
                            .withDesiredCapability(FEDERATION_CONTROL_LINK.toString())
                            .respond()
                            .withOfferedCapabilities(FEDERATION_CONTROL_LINK.toString());
         peer.expectAttach().ofReceiver()
                            .withSenderSettleModeSettled()
                            .withSource().withDynamic(true)
                            .and()
                            .withDesiredCapability(FEDERATION_EVENT_LINK.toString())
                            .respondInKind()
                            .withTarget().withAddress("test-dynamic-events");
         peer.expectFlow().withLinkCredit(10);
         peer.start();

         final URI remoteURI = peer.getServerURI();
         logger.info("Test started, peer listening on: {}", remoteURI);

         final AMQPFederationQueuePolicyElement receiveFromQueue = new AMQPFederationQueuePolicyElement();
         receiveFromQueue.setName("queue-policy");
         receiveFromQueue.addToIncludes("#", getTestName());
         receiveFromQueue.setPriorityAdjustment(1);

         final AMQPFederatedBrokerConnectionElement element = new AMQPFederatedBrokerConnectionElement();
         element.setName(getTestName());
         element.addLocalQueuePolicy(receiveFromQueue);

         final AMQPBrokerConnectConfiguration amqpConnection =
            new AMQPBrokerConnectConfiguration(getTestName(), "tcp://" + remoteURI.getHost() + ":" + remoteURI.getPort());
         amqpConnection.setReconnectAttempts(0);// No reconnects
         amqpConnection.addElement(element);

         server.getConfiguration().addAMQPConnection(amqpConnection);
         server.start();

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         peer.expectAttach().ofReceiver()
                            .withDesiredCapability(FEDERATION_QUEUE_RECEIVER.toString())
                            .withName(allOf(containsString(getTestName()),
                                            containsString("queue-receiver"),
                                            containsString(server.getNodeID().toString())))
                            .respond()
                            .withOfferedCapabilities(FEDERATION_QUEUE_RECEIVER.toString());
         peer.expectFlow().withLinkCredit(1000);

         server.createQueue(QueueConfiguration.of(getTestName()).setRoutingType(RoutingType.ANYCAST)
                                                                .setAddress(getTestName())
                                                                .setAutoCreated(false));

         Wait.assertTrue(() -> server.queueQuery(SimpleString.of(getTestName())).isExists());

         final ConnectionFactory factory = CFUtil.createConnectionFactory("AMQP", "tcp://localhost:" + AMQP_PORT);

         try (Connection connection = factory.createConnection()) {
            final Session session = connection.createSession(Session.AUTO_ACKNOWLEDGE);
            session.createConsumer(session.createQueue(getTestName()));

            connection.start();

            peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

            final String brokerConnectionName = getTestName();
            final String federationResourceName = AMQPFederationManagementSupport.getFederationSourceResourceName(getTestName(), getTestName());
            final String policyResourceName = AMQPFederationManagementSupport.getFederationSourcePolicyResourceName(getTestName(), getTestName(), "queue-policy");
            final String consumerResourceName = AMQPFederationManagementSupport.getFederationSourceAddressConsumerResourceName(getTestName(), getTestName(), "queue-policy", getTestName() + "::" + getTestName());

            final BrokerConnectionControl brokerConnection =
               server.getManagementService().getBrokerConnectionControl(brokerConnectionName);
            final AMQPFederationControl federationControl =
               (AMQPFederationControl) server.getManagementService().getUntypedControl(federationResourceName);

            assertNotNull(brokerConnection);
            assertTrue(brokerConnection.isConnected());
            assertNotNull(federationControl);
            assertEquals(getTestName(), federationControl.getName());
            assertEquals(0, federationControl.getMessagesReceived());
            assertEquals(0, federationControl.getMessagesSent());

            final AMQPFederationLocalPolicyControlType queuePolicyControl =
               (AMQPFederationLocalPolicyControlType) server.getManagementService().getUntypedControl(policyResourceName);

            assertNotNull(queuePolicyControl);
            assertEquals("queue-policy", queuePolicyControl.getName());
            assertEquals(0, queuePolicyControl.getMessagesReceived());

            final AMQPFederationConsumerControl consumerControl =
               (AMQPFederationConsumerControl) server.getManagementService().getUntypedControl(consumerResourceName);

            assertNotNull(consumerControl);
            assertEquals(getTestName(), consumerControl.getAddress());
            assertEquals(getTestName(), consumerControl.getQueueName());
            assertEquals(getTestName() + "::" + getTestName(), consumerControl.getFqqn());
            assertEquals(0, consumerControl.getMessagesReceived());
            assertEquals(1, consumerControl.getPriority());

            peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

            brokerConnection.stop();

            // Stopping the connection should remove the federation management objects.
            Wait.assertTrue(() -> server.getManagementService().getUntypedControl(consumerResourceName) == null, 5_000, 100);

            assertNotNull(server.getManagementService().getUntypedControl(policyResourceName));

            server.getBrokerConnections().forEach((brConnection) -> {
               try {
                  brConnection.shutdown();
               } catch (Exception e) {
                  fail("Broker connection shutdown should not have thrown an exception");
               }
            });

            Wait.assertTrue(() -> server.getManagementService().getUntypedControl(policyResourceName) == null, 5_000, 100);
            Wait.assertTrue(() -> server.getManagementService().getUntypedControl(federationResourceName) == null, 5_000, 100);
            Wait.assertTrue(() -> server.getManagementService().getBrokerConnectionControl(brokerConnectionName) == null, 5_000, 100);

            peer.close();
         }
      }
   }

   @Test
   @Timeout(20)
   public void testFederationRemovesQueueConsumerManagementWhenConnectionDrops() throws Exception {
      try (ProtonTestServer peer = new ProtonTestServer()) {
         peer.expectSASLAnonymousConnect();
         peer.expectOpen().respond();
         peer.expectBegin().respond();
         peer.expectAttach().ofSender()
                            .withDesiredCapability(FEDERATION_CONTROL_LINK.toString())
                            .respond()
                            .withOfferedCapabilities(FEDERATION_CONTROL_LINK.toString());
         peer.expectAttach().ofReceiver()
                            .withSenderSettleModeSettled()
                            .withSource().withDynamic(true)
                            .and()
                            .withDesiredCapability(FEDERATION_EVENT_LINK.toString())
                            .respondInKind()
                            .withTarget().withAddress("test-dynamic-events");
         peer.expectFlow().withLinkCredit(10);
         peer.start();

         final URI remoteURI = peer.getServerURI();
         logger.info("Test started, peer listening on: {}", remoteURI);

         final AMQPFederationQueuePolicyElement receiveFromQueue = new AMQPFederationQueuePolicyElement();
         receiveFromQueue.setName("queue-policy");
         receiveFromQueue.addToIncludes("#", getTestName());
         receiveFromQueue.setPriorityAdjustment(1);

         final AMQPFederatedBrokerConnectionElement element = new AMQPFederatedBrokerConnectionElement();
         element.setName(getTestName());
         element.addLocalQueuePolicy(receiveFromQueue);

         final AMQPBrokerConnectConfiguration amqpConnection =
            new AMQPBrokerConnectConfiguration(getTestName(), "tcp://" + remoteURI.getHost() + ":" + remoteURI.getPort());
         amqpConnection.setReconnectAttempts(0);// No reconnects
         amqpConnection.addElement(element);

         server.getConfiguration().addAMQPConnection(amqpConnection);
         server.start();

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         peer.expectAttach().ofReceiver()
                            .withDesiredCapability(FEDERATION_QUEUE_RECEIVER.toString())
                            .withName(allOf(containsString(getTestName()),
                                            containsString("queue-receiver"),
                                            containsString(server.getNodeID().toString())))
                            .respond()
                            .withOfferedCapabilities(FEDERATION_QUEUE_RECEIVER.toString());
         peer.expectFlow().withLinkCredit(1000);

         server.createQueue(QueueConfiguration.of(getTestName()).setRoutingType(RoutingType.ANYCAST)
                                                                .setAddress(getTestName())
                                                                .setAutoCreated(false));

         Wait.assertTrue(() -> server.queueQuery(SimpleString.of(getTestName())).isExists());

         final ConnectionFactory factory = CFUtil.createConnectionFactory("AMQP", "tcp://localhost:" + AMQP_PORT);

         try (Connection connection = factory.createConnection()) {
            final Session session = connection.createSession(Session.AUTO_ACKNOWLEDGE);
            session.createConsumer(session.createQueue(getTestName()));

            connection.start();

            peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

            final String federationResourceName = AMQPFederationManagementSupport.getFederationSourceResourceName(getTestName(), getTestName());
            final String policyResourceName = AMQPFederationManagementSupport.getFederationSourcePolicyResourceName(getTestName(), getTestName(), "queue-policy");
            final String consumerResourceName = AMQPFederationManagementSupport.getFederationSourceAddressConsumerResourceName(getTestName(), getTestName(), "queue-policy", getTestName() + "::" + getTestName());

            final BrokerConnectionControl brokerConnection =
               server.getManagementService().getBrokerConnectionControl(getTestName());

            assertNotNull(brokerConnection);
            assertTrue(brokerConnection.isConnected());

            final AMQPFederationControl federationControl =
               (AMQPFederationControl) server.getManagementService().getUntypedControl(federationResourceName);
            final AMQPFederationLocalPolicyControlType queuePolicyControl =
               (AMQPFederationLocalPolicyControlType) server.getManagementService().getUntypedControl(policyResourceName);
            final AMQPFederationConsumerControl consumerControl =
               (AMQPFederationConsumerControl) server.getManagementService().getUntypedControl(consumerResourceName);

            assertNotNull(federationControl);
            assertNotNull(queuePolicyControl);
            assertNotNull(consumerControl);

            peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
            peer.close();

            // Closing the connection without a detach or close frame should still cleanup the management
            // resources for the consumer but the policy views should still be in place
            Wait.assertTrue(() -> server.getManagementService().getUntypedControl(consumerResourceName) == null, 5_000, 100);
            Wait.assertTrue(() -> server.getManagementService().getUntypedControl(policyResourceName) != null, 5_000, 100);
         }
      }
   }

   @Test
   @Timeout(20)
   public void testFederationRemovesQueueConsumerManagementWhenBrokerConnectionStopped() throws Exception {
      try (ProtonTestServer peer = new ProtonTestServer()) {
         peer.expectSASLAnonymousConnect();
         peer.expectOpen().respond();
         peer.expectBegin().respond();
         peer.expectAttach().ofSender()
                            .withDesiredCapability(FEDERATION_CONTROL_LINK.toString())
                            .respond()
                            .withOfferedCapabilities(FEDERATION_CONTROL_LINK.toString());
         peer.expectAttach().ofReceiver()
                            .withSenderSettleModeSettled()
                            .withSource().withDynamic(true)
                            .and()
                            .withDesiredCapability(FEDERATION_EVENT_LINK.toString())
                            .respondInKind()
                            .withTarget().withAddress("test-dynamic-events");
         peer.expectFlow().withLinkCredit(10);
         peer.start();

         final URI remoteURI = peer.getServerURI();
         logger.info("Test started, peer listening on: {}", remoteURI);

         final AMQPFederationQueuePolicyElement receiveFromQueue = new AMQPFederationQueuePolicyElement();
         receiveFromQueue.setName("queue-policy");
         receiveFromQueue.addToIncludes("#", getTestName());
         receiveFromQueue.setPriorityAdjustment(1);

         final AMQPFederatedBrokerConnectionElement element = new AMQPFederatedBrokerConnectionElement();
         element.setName(getTestName());
         element.addLocalQueuePolicy(receiveFromQueue);

         final AMQPBrokerConnectConfiguration amqpConnection =
            new AMQPBrokerConnectConfiguration(getTestName(), "tcp://" + remoteURI.getHost() + ":" + remoteURI.getPort());
         amqpConnection.setReconnectAttempts(0);// No reconnects
         amqpConnection.addElement(element);

         server.getConfiguration().addAMQPConnection(amqpConnection);
         server.start();

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         peer.expectAttach().ofReceiver()
                            .withDesiredCapability(FEDERATION_QUEUE_RECEIVER.toString())
                            .withName(allOf(containsString(getTestName()),
                                            containsString("queue-receiver"),
                                            containsString(server.getNodeID().toString())))
                            .respond()
                            .withOfferedCapabilities(FEDERATION_QUEUE_RECEIVER.toString());
         peer.expectFlow().withLinkCredit(1000);

         server.createQueue(QueueConfiguration.of(getTestName()).setRoutingType(RoutingType.ANYCAST)
                                                                .setAddress(getTestName())
                                                                .setAutoCreated(false));

         Wait.assertTrue(() -> server.queueQuery(SimpleString.of(getTestName())).isExists());

         final ConnectionFactory factory = CFUtil.createConnectionFactory("AMQP", "tcp://localhost:" + AMQP_PORT);

         try (Connection connection = factory.createConnection()) {
            final Session session = connection.createSession(Session.AUTO_ACKNOWLEDGE);
            session.createConsumer(session.createQueue(getTestName()));

            connection.start();

            peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

            final String federationResourceName = AMQPFederationManagementSupport.getFederationSourceResourceName(getTestName(), getTestName());
            final String policyResourceName = AMQPFederationManagementSupport.getFederationSourcePolicyResourceName(getTestName(), getTestName(), "queue-policy");
            final String consumerResourceName = AMQPFederationManagementSupport.getFederationSourceAddressConsumerResourceName(getTestName(), getTestName(), "queue-policy", getTestName() + "::" + getTestName());

            final BrokerConnectionControl brokerConnection =
               server.getManagementService().getBrokerConnectionControl(getTestName());

            assertNotNull(brokerConnection);
            assertTrue(brokerConnection.isConnected());

            final AMQPFederationControl federationControl =
               (AMQPFederationControl) server.getManagementService().getUntypedControl(federationResourceName);
            final AMQPFederationLocalPolicyControlType queuePolicyControl =
               (AMQPFederationLocalPolicyControlType) server.getManagementService().getUntypedControl(policyResourceName);
            final AMQPFederationConsumerControl consumerControl =
               (AMQPFederationConsumerControl) server.getManagementService().getUntypedControl(consumerResourceName);

            assertNotNull(federationControl);
            assertNotNull(queuePolicyControl);
            assertNotNull(consumerControl);

            peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
            peer.expectConnectionToDrop();

            brokerConnection.stop();

            peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

            // Closing the connection without a detach or close frame should still cleanup the management
            // resources for the consumer but the policy views should still be in place
            Wait.assertTrue(() -> server.getManagementService().getUntypedControl(consumerResourceName) == null, 5_000, 100);

            assertNotNull(server.getManagementService().getUntypedControl(policyResourceName));

            peer.close();
         }
      }
   }

   @Test
   @Timeout(20)
   public void testAddressManagementTracksMessagesAtPolicyAndConsumerLevels() throws Exception {
      try (ProtonTestServer peer = new ProtonTestServer()) {
         peer.expectSASLAnonymousConnect();
         peer.expectOpen().respond();
         peer.expectBegin().respond();
         peer.expectAttach().ofSender()
                            .withDesiredCapability(FEDERATION_CONTROL_LINK.toString())
                            .respondInKind();
         peer.expectAttach().ofReceiver()
                            .withDesiredCapability(FEDERATION_EVENT_LINK.toString())
                            .respondInKind();
         peer.expectFlow().withLinkCredit(10);
         peer.start();

         final URI remoteURI = peer.getServerURI();
         logger.info("Test started, peer listening on: {}", remoteURI);

         final AMQPFederationAddressPolicyElement receiveFromAddress = new AMQPFederationAddressPolicyElement();
         receiveFromAddress.setName("address-policy");
         receiveFromAddress.addToIncludes(getTestName());

         final AMQPFederatedBrokerConnectionElement element = new AMQPFederatedBrokerConnectionElement();
         element.setName(getTestName());
         element.addLocalAddressPolicy(receiveFromAddress);
         element.addProperty(ADDRESS_RECEIVER_IDLE_TIMEOUT, 1);

         final AMQPBrokerConnectConfiguration amqpConnection =
            new AMQPBrokerConnectConfiguration(getTestName(), "tcp://" + remoteURI.getHost() + ":" + remoteURI.getPort());
         amqpConnection.setReconnectAttempts(0);// No reconnects
         amqpConnection.addElement(element);

         server.getConfiguration().addAMQPConnection(amqpConnection);
         server.start();
         server.addAddressInfo(new AddressInfo(SimpleString.of(getTestName()), RoutingType.MULTICAST));

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         peer.expectAttach().ofReceiver()
                            .withDesiredCapability(FEDERATION_ADDRESS_RECEIVER.toString())
                            .withName(allOf(containsString(getTestName()),
                                            containsString("address-receiver"),
                                            containsString(server.getNodeID().toString())))
                            .respondInKind();
         peer.expectFlow().withLinkCredit(1000);
         peer.remoteTransfer().withBody().withString("test-message")
                              .also()
                              .withDeliveryId(0)
                              .queue();
         peer.expectDisposition().withSettled(true).withState().accepted();

         final String federationResourceName = AMQPFederationManagementSupport.getFederationSourceResourceName(getTestName(), getTestName());
         final String policyResourceName = AMQPFederationManagementSupport.getFederationSourcePolicyResourceName(getTestName(), getTestName(), "address-policy");
         final String consumerResourceName = AMQPFederationManagementSupport.getFederationSourceAddressConsumerResourceName(getTestName(), getTestName(), "address-policy", getTestName());

         final AMQPFederationControl federationControl =
            (AMQPFederationControl) server.getManagementService().getUntypedControl(federationResourceName);

         final ConnectionFactory factory = CFUtil.createConnectionFactory("AMQP", "tcp://localhost:" + AMQP_PORT);

         try (Connection connection = factory.createConnection()) {
            final Session session = connection.createSession(Session.AUTO_ACKNOWLEDGE);
            final MessageConsumer consumer = session.createConsumer(session.createTopic(getTestName()));

            connection.start();

            final Message message = consumer.receive(5_000);
            assertNotNull(message);
            assertInstanceOf(TextMessage.class, message);
            assertEquals("test-message", ((TextMessage) message).getText());

            peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

            final AMQPFederationLocalPolicyControl addressPolicyControl = (AMQPFederationLocalPolicyControl)
               server.getManagementService().getUntypedControl(policyResourceName);
            final AMQPFederationConsumerControl consumerControl = (AMQPFederationConsumerControl)
               server.getManagementService().getUntypedControl(consumerResourceName);

            assertEquals(1, federationControl.getMessagesReceived());
            assertEquals(1, addressPolicyControl.getMessagesReceived());
            assertEquals(1, consumerControl.getMessagesReceived());

            peer.expectFlow().withLinkCredit(999).withDrain(true)
                             .respond()
                             .withLinkCredit(0).withDeliveryCount(1000).withDrain(true);
            peer.expectDetach().respond(); // demand will be gone and receiver link should close.
         }

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         // Policy bean should still be active but consumer bean should be unregistered
         {
            final AMQPFederationLocalPolicyControl addressPolicyControl = (AMQPFederationLocalPolicyControl)
               server.getManagementService().getUntypedControl(policyResourceName);
            final AMQPFederationConsumerControl consumerControl = (AMQPFederationConsumerControl)
               server.getManagementService().getUntypedControl(consumerResourceName);

            assertNotNull(addressPolicyControl);
            assertNull(consumerControl);
         }

         peer.expectAttach().ofReceiver()
                            .withDesiredCapability(FEDERATION_ADDRESS_RECEIVER.toString())
                            .withName(allOf(containsString(getTestName()),
                                            containsString("address-receiver"),
                                            containsString(server.getNodeID().toString())))
                            .respondInKind();
         peer.expectFlow().withLinkCredit(1000);
         peer.remoteTransfer().withBody().withString("test-message")
                              .also()
                              .withDeliveryId(1)
                              .queue();
         peer.expectDisposition().withSettled(true).withState().accepted();

         try (Connection connection = factory.createConnection()) {
            final Session session = connection.createSession(Session.AUTO_ACKNOWLEDGE);
            final MessageConsumer consumer = session.createConsumer(session.createTopic(getTestName()));

            connection.start();

            peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

            final Message message = consumer.receive(5_000);
            assertNotNull(message);
            assertInstanceOf(TextMessage.class, message);
            assertEquals("test-message", ((TextMessage) message).getText());

            peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

            final AMQPFederationLocalPolicyControl addressPolicyControl = (AMQPFederationLocalPolicyControl)
               server.getManagementService().getUntypedControl(policyResourceName);
            final AMQPFederationConsumerControl consumerControl = (AMQPFederationConsumerControl)
               server.getManagementService().getUntypedControl(consumerResourceName);

            assertEquals(2, federationControl.getMessagesReceived());
            assertEquals(2, addressPolicyControl.getMessagesReceived());
            assertEquals(1, consumerControl.getMessagesReceived());

            peer.expectFlow().withLinkCredit(999).withDrain(true)
                             .respond()
                             .withLinkCredit(0).withDeliveryCount(1000).withDrain(true);
            peer.expectDetach().respond(); // demand will be gone and receiver link should close.
         }

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         peer.close();
      }
   }

   @Test
   @Timeout(20)
   public void testQueueManagementTracksMessagesAtPolicyAndConsumerLevels() throws Exception {
      try (ProtonTestServer peer = new ProtonTestServer()) {
         peer.expectSASLAnonymousConnect();
         peer.expectOpen().respond();
         peer.expectBegin().respond();
         peer.expectAttach().ofSender()
                            .withDesiredCapability(FEDERATION_CONTROL_LINK.toString())
                            .respondInKind();
         peer.expectAttach().ofReceiver()
                            .withDesiredCapability(FEDERATION_EVENT_LINK.toString())
                            .respondInKind();
         peer.expectFlow().withLinkCredit(10);
         peer.start();

         final URI remoteURI = peer.getServerURI();
         logger.info("Test started, peer listening on: {}", remoteURI);

         final AMQPFederationQueuePolicyElement receiveFromQueue = new AMQPFederationQueuePolicyElement();
         receiveFromQueue.setName("queue-policy");
         receiveFromQueue.addToIncludes(getTestName(), getTestName());

         final AMQPFederatedBrokerConnectionElement element = new AMQPFederatedBrokerConnectionElement();
         element.setName(getTestName());
         element.addLocalQueuePolicy(receiveFromQueue);
         element.addProperty(QUEUE_RECEIVER_IDLE_TIMEOUT, 1);

         final AMQPBrokerConnectConfiguration amqpConnection =
            new AMQPBrokerConnectConfiguration(getTestName(), "tcp://" + remoteURI.getHost() + ":" + remoteURI.getPort());
         amqpConnection.setReconnectAttempts(0);// No reconnects
         amqpConnection.addElement(element);

         server.getConfiguration().addAMQPConnection(amqpConnection);
         server.start();

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         peer.expectAttach().ofReceiver()
                            .withDesiredCapability(FEDERATION_QUEUE_RECEIVER.toString())
                            .withName(allOf(containsString(getTestName()),
                                            containsString("queue-receiver"),
                                            containsString(server.getNodeID().toString())))
                            .respondInKind();
         peer.expectFlow().withLinkCredit(1000);
         peer.remoteTransfer().withBody().withString("test-message")
                              .also()
                              .withDeliveryId(0)
                              .queue();
         peer.expectDisposition().withSettled(true).withState().accepted();

         server.createQueue(QueueConfiguration.of(getTestName()).setRoutingType(RoutingType.ANYCAST)
                                                                .setAddress(getTestName())
                                                                .setAutoCreated(false));

         final String federationResourceName = AMQPFederationManagementSupport.getFederationSourceResourceName(getTestName(), getTestName());
         final String policyResourceName = AMQPFederationManagementSupport.getFederationSourcePolicyResourceName(getTestName(), getTestName(), "queue-policy");
         final String consumerResourceName = AMQPFederationManagementSupport.getFederationSourceAddressConsumerResourceName(getTestName(), getTestName(), "queue-policy", getTestName() + "::" + getTestName());

         final AMQPFederationControl federationControl =
            (AMQPFederationControl) server.getManagementService().getUntypedControl(federationResourceName);

         final ConnectionFactory factory = CFUtil.createConnectionFactory("AMQP", "tcp://localhost:" + AMQP_PORT);

         try (Connection connection = factory.createConnection()) {
            final Session session = connection.createSession(Session.AUTO_ACKNOWLEDGE);
            final MessageConsumer consumer = session.createConsumer(session.createQueue(getTestName()));

            connection.start();

            final Message message = consumer.receive(5_000);
            assertNotNull(message);
            assertInstanceOf(TextMessage.class, message);
            assertEquals("test-message", ((TextMessage) message).getText());

            peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

            final AMQPFederationLocalPolicyControlType queuePolicyControl = (AMQPFederationLocalPolicyControlType)
               server.getManagementService().getUntypedControl(policyResourceName);
            final AMQPFederationConsumerControl consumerControl = (AMQPFederationConsumerControl)
               server.getManagementService().getUntypedControl(consumerResourceName);

            assertEquals(1, federationControl.getMessagesReceived());
            assertEquals(1, queuePolicyControl.getMessagesReceived());
            assertEquals(1, consumerControl.getMessagesReceived());

            peer.expectFlow().withLinkCredit(999).withDrain(true)
                             .respond()
                             .withLinkCredit(0).withDeliveryCount(1000).withDrain(true);
            peer.expectDetach().respond(); // demand will be gone and receiver link should close.
         }

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         // Policy bean should still be active but consumer bean should be unregistered
         {
            final AMQPFederationLocalPolicyControlType queuePolicyControl = (AMQPFederationLocalPolicyControlType)
               server.getManagementService().getUntypedControl(policyResourceName);
            final AMQPFederationConsumerControl consumerControl = (AMQPFederationConsumerControl)
               server.getManagementService().getUntypedControl(consumerResourceName);

            assertNotNull(queuePolicyControl);
            assertNull(consumerControl);
         }

         peer.expectAttach().ofReceiver()
                            .withDesiredCapability(FEDERATION_QUEUE_RECEIVER.toString())
                            .withName(allOf(containsString(getTestName()),
                                            containsString("queue-receiver"),
                                            containsString(server.getNodeID().toString())))
                            .respondInKind();
         peer.expectFlow().withLinkCredit(1000);
         peer.remoteTransfer().withBody().withString("test-message")
                              .also()
                              .withDeliveryId(1)
                              .queue();
         peer.expectDisposition().withSettled(true).withState().accepted();

         try (Connection connection = factory.createConnection()) {
            final Session session = connection.createSession(Session.AUTO_ACKNOWLEDGE);
            final MessageConsumer consumer = session.createConsumer(session.createQueue(getTestName()));

            connection.start();

            peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

            final Message message = consumer.receive(5_000);
            assertNotNull(message);
            assertInstanceOf(TextMessage.class, message);
            assertEquals("test-message", ((TextMessage) message).getText());

            peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

            final AMQPFederationLocalPolicyControlType queuePolicyControl = (AMQPFederationLocalPolicyControlType)
               server.getManagementService().getUntypedControl(policyResourceName);
            final AMQPFederationConsumerControl consumerControl = (AMQPFederationConsumerControl)
               server.getManagementService().getUntypedControl(consumerResourceName);

            assertEquals(2, federationControl.getMessagesReceived());
            assertEquals(2, queuePolicyControl.getMessagesReceived());
            assertEquals(1, consumerControl.getMessagesReceived());

            peer.expectFlow().withLinkCredit(999).withDrain(true)
                             .respond()
                             .withLinkCredit(0).withDeliveryCount(1000).withDrain(true);
            peer.expectDetach().respond(); // demand will be gone and receiver link should close.
         }

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         peer.close();
      }
   }

   @Test
   @Timeout(20)
   public void testRemoteAddressFederationTracksMessagesAtPolicyAndProducerLevels() throws Exception {
      final MessageAnnotationsMatcher maMatcher = new MessageAnnotationsMatcher(true);
      maMatcher.withEntry(OPERATION_TYPE.toString(), Matchers.is(ADD_ADDRESS_POLICY));
      final Map<String, Object> policyMap = new LinkedHashMap<>();

      final List<String> includes = new ArrayList<>();
      includes.add(getTestName());

      policyMap.put(POLICY_NAME, "remote-address-policy");
      policyMap.put(AUTO_CREATE, true);
      policyMap.put(AUTO_DELETE, false);
      policyMap.put(AUTO_DELETE_DELAY, -1L);
      policyMap.put(AUTO_DELETE_MSG_COUNT, -1L);
      policyMap.put(MAX_HOPS, 5);
      policyMap.put(ENABLE_DIVERT_BINDINGS, false);
      policyMap.put(ALLOW_WILDCARD_GROUPINGS, false);
      policyMap.put(ADDRESS_INCLUDES, includes);

      final EncodedAmqpValueMatcher bodyMatcher = new EncodedAmqpValueMatcher(policyMap);
      final TransferPayloadCompositeMatcher payloadMatcher = new TransferPayloadCompositeMatcher();
      payloadMatcher.setMessageAnnotationsMatcher(maMatcher);
      payloadMatcher.addMessageContentMatcher(bodyMatcher);

      try (ProtonTestServer peer = new ProtonTestServer()) {
         peer.expectSASLAnonymousConnect();
         peer.expectOpen().respond();
         peer.expectBegin().respond();
         peer.expectAttach().ofSender()
                            .withHandle(0)
                            .withDesiredCapability(FEDERATION_CONTROL_LINK.toString())
                            .respond()
                            .withOfferedCapabilities(FEDERATION_CONTROL_LINK.toString());
         peer.expectAttach().ofSender()
                            .withTarget().withDynamic(true)
                            .and()
                            .withDesiredCapability(FEDERATION_EVENT_LINK.toString())
                            .respondInKind()
                            .withTarget().withAddress("test-dynamic-events-sender");
         peer.remoteFlow().withLinkCredit(10).queue();
         peer.remoteFlow().withLinkCredit(10).withHandle(0).queue(); // Give control link credit now to ensure ordering
         peer.expectTransfer().withPayload(payloadMatcher); // Remote address policy
         peer.start();

         final URI remoteURI = peer.getServerURI();
         logger.info("Test started, peer listening on: {}", remoteURI);

         final AMQPFederationAddressPolicyElement remoteReceiveFromAddress = new AMQPFederationAddressPolicyElement();
         remoteReceiveFromAddress.setName("remote-address-policy");
         remoteReceiveFromAddress.addToIncludes(getTestName());
         remoteReceiveFromAddress.setAutoDelete(false);
         remoteReceiveFromAddress.setAutoDeleteDelay(-1L);
         remoteReceiveFromAddress.setAutoDeleteMessageCount(-1L);
         remoteReceiveFromAddress.setMaxHops(5);

         final AMQPFederatedBrokerConnectionElement element = new AMQPFederatedBrokerConnectionElement();
         element.setName(getTestName());
         element.addRemoteAddressPolicy(remoteReceiveFromAddress);

         final AMQPBrokerConnectConfiguration amqpConnection =
            new AMQPBrokerConnectConfiguration(getTestName(), "tcp://" + remoteURI.getHost() + ":" + remoteURI.getPort());
         amqpConnection.setReconnectAttempts(0);// No reconnects
         amqpConnection.addElement(element);

         server.getConfiguration().addAMQPConnection(amqpConnection);
         server.start();
         server.addAddressInfo(new AddressInfo(getTestName()).addRoutingType(RoutingType.MULTICAST));

         final String federationResourceName = AMQPFederationManagementSupport.getFederationSourceResourceName(getTestName(), getTestName());
         final String policyResourceName = AMQPFederationManagementSupport.getFederationSourcePolicyResourceName(getTestName(), getTestName(), "remote-address-policy");
         final String producerResourceName = AMQPFederationManagementSupport.getFederationSourceAddressProducerResourceName(getTestName(), getTestName(), "remote-address-policy", getTestName());

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         peer.expectAttach().ofSender().withName("federation-address-receiver")
                                       .withOfferedCapabilities(FEDERATION_ADDRESS_RECEIVER.toString())
                                       .withTarget().also()
                                       .withSource().withAddress(getTestName());

         // Connect to server from remote as if queue had demand and matched our remote federation policy
         peer.remoteAttach().ofReceiver()
                            .withDesiredCapabilities(FEDERATION_ADDRESS_RECEIVER.toString())
                            .withName("federation-address-receiver")
                            .withSenderSettleModeUnsettled()
                            .withReceivervSettlesFirst()
                            .withProperty(FEDERATION_POLICY_NAME.toString(), "remote-address-policy")
                            .withSource().withDurabilityOfNone()
                                         .withExpiryPolicyOnLinkDetach()
                                         .withAddress(getTestName())
                                         .withCapabilities("topic")
                                         .and()
                            .withTarget().and()
                            .now();
         peer.remoteFlow().withLinkCredit(10).now();

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         peer.expectTransfer().accept(); // Federated message

         // Federate a message to check link is attached properly
         final ConnectionFactory factory = CFUtil.createConnectionFactory("AMQP", "tcp://localhost:" + AMQP_PORT);

         try (Connection connection = factory.createConnection()) {
            final Session session = connection.createSession(Session.AUTO_ACKNOWLEDGE);
            final MessageProducer producer = session.createProducer(session.createTopic(getTestName()));

            producer.send(session.createMessage());
         }

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         final AMQPFederationControl federationControl =
            (AMQPFederationControl) server.getManagementService().getUntypedControl(federationResourceName);
         final AMQPFederationRemotePolicyControlType remotePolicyControl = (AMQPFederationRemotePolicyControlType)
            server.getManagementService().getUntypedControl(policyResourceName);
         AMQPFederationProducerControl producerControl = (AMQPFederationProducerControl)
            server.getManagementService().getUntypedControl(producerResourceName);

         assertNotNull(remotePolicyControl);
         assertNotNull(producerControl);

         assertEquals("remote-address-policy", remotePolicyControl.getName());
         assertEquals("address-federation", remotePolicyControl.getType());
         assertEquals(getTestName(), producerControl.getAddress());

         assertEquals(1, federationControl.getMessagesSent());
         assertEquals(1, remotePolicyControl.getMessagesSent());
         assertEquals(1, producerControl.getMessagesSent());

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         peer.expectTransfer().accept(); // Federated message

         try (Connection connection = factory.createConnection()) {
            final Session session = connection.createSession(Session.AUTO_ACKNOWLEDGE);
            final MessageProducer producer = session.createProducer(session.createTopic(getTestName()));

            producer.send(session.createMessage());
         }

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         assertEquals(2, federationControl.getMessagesSent());
         assertEquals(2, remotePolicyControl.getMessagesSent());
         assertEquals(2, producerControl.getMessagesSent());

         // Disconnect the remote federation consumer.
         peer.expectDetach().respond();
         peer.remoteDetach().now();

         peer.waitForScriptToComplete(500000, TimeUnit.SECONDS);

         // Should have cleaned up the producer management resource
         assertNull(server.getManagementService().getUntypedControl(producerResourceName));

         peer.expectAttach().ofSender().withName("federation-address-receiver")
                                       .withOfferedCapabilities(FEDERATION_ADDRESS_RECEIVER.toString())
                                       .withTarget().also()
                                       .withSource().withAddress(getTestName());

         // Connect to server from remote as if queue had demand and matched our remote federation policy
         peer.remoteAttach().ofReceiver()
                            .withDesiredCapabilities(FEDERATION_ADDRESS_RECEIVER.toString())
                            .withName("federation-address-receiver")
                            .withSenderSettleModeUnsettled()
                            .withReceivervSettlesFirst()
                            .withProperty(FEDERATION_POLICY_NAME.toString(), "remote-address-policy")
                            .withSource().withDurabilityOfNone()
                                         .withExpiryPolicyOnLinkDetach()
                                         .withAddress(getTestName())
                                         .withCapabilities("topic")
                                         .and()
                            .withTarget().and()
                            .now();
         peer.remoteFlow().withLinkCredit(10).now();

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         peer.expectTransfer().accept(); // Federated message

         producerControl = (AMQPFederationProducerControl)
            server.getManagementService().getUntypedControl(producerResourceName);

         assertNotNull(producerControl);
         assertEquals(getTestName(), producerControl.getAddress());
         assertEquals(0, producerControl.getMessagesSent());

         try (Connection connection = factory.createConnection()) {
            final Session session = connection.createSession(Session.AUTO_ACKNOWLEDGE);
            final MessageProducer producer = session.createProducer(session.createTopic(getTestName()));

            producer.send(session.createMessage());
         }

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         assertEquals(3, federationControl.getMessagesSent());
         assertEquals(3, remotePolicyControl.getMessagesSent());
         assertEquals(1, producerControl.getMessagesSent());

         peer.close();

         // Connection drop should clean up producer instance from management.
         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(producerResourceName) == null, 5000, 100);
      }
   }

   @Test
   @Timeout(20)
   public void testRemoteAddressFederationTrackingCleanedUpOnBrokerConnectionStopped() throws Exception {
      final MessageAnnotationsMatcher maMatcher = new MessageAnnotationsMatcher(true);
      maMatcher.withEntry(OPERATION_TYPE.toString(), Matchers.is(ADD_ADDRESS_POLICY));
      final Map<String, Object> policyMap = new LinkedHashMap<>();

      final List<String> includes = new ArrayList<>();
      includes.add(getTestName());

      policyMap.put(POLICY_NAME, "remote-address-policy");
      policyMap.put(AUTO_CREATE, true);
      policyMap.put(AUTO_DELETE, false);
      policyMap.put(AUTO_DELETE_DELAY, -1L);
      policyMap.put(AUTO_DELETE_MSG_COUNT, -1L);
      policyMap.put(MAX_HOPS, 5);
      policyMap.put(ENABLE_DIVERT_BINDINGS, false);
      policyMap.put(ALLOW_WILDCARD_GROUPINGS, false);
      policyMap.put(ADDRESS_INCLUDES, includes);

      final EncodedAmqpValueMatcher bodyMatcher = new EncodedAmqpValueMatcher(policyMap);
      final TransferPayloadCompositeMatcher payloadMatcher = new TransferPayloadCompositeMatcher();
      payloadMatcher.setMessageAnnotationsMatcher(maMatcher);
      payloadMatcher.addMessageContentMatcher(bodyMatcher);

      try (ProtonTestServer peer = new ProtonTestServer()) {
         peer.expectSASLAnonymousConnect();
         peer.expectOpen().respond();
         peer.expectBegin().respond();
         peer.expectAttach().ofSender()
                            .withHandle(0)
                            .withDesiredCapability(FEDERATION_CONTROL_LINK.toString())
                            .respond()
                            .withOfferedCapabilities(FEDERATION_CONTROL_LINK.toString());
         peer.expectAttach().ofSender()
                            .withTarget().withDynamic(true)
                            .and()
                            .withDesiredCapability(FEDERATION_EVENT_LINK.toString())
                            .respondInKind()
                            .withTarget().withAddress("test-dynamic-events-sender");
         peer.remoteFlow().withLinkCredit(10).queue();
         peer.remoteFlow().withLinkCredit(10).withHandle(0).queue(); // Give control link credit now to ensure ordering
         peer.expectTransfer().withPayload(payloadMatcher); // Remote address policy
         peer.start();

         final URI remoteURI = peer.getServerURI();
         logger.info("Test started, peer listening on: {}", remoteURI);

         final AMQPFederationAddressPolicyElement remoteReceiveFromAddress = new AMQPFederationAddressPolicyElement();
         remoteReceiveFromAddress.setName("remote-address-policy");
         remoteReceiveFromAddress.addToIncludes(getTestName());
         remoteReceiveFromAddress.setAutoDelete(false);
         remoteReceiveFromAddress.setAutoDeleteDelay(-1L);
         remoteReceiveFromAddress.setAutoDeleteMessageCount(-1L);
         remoteReceiveFromAddress.setMaxHops(5);

         final AMQPFederatedBrokerConnectionElement element = new AMQPFederatedBrokerConnectionElement();
         element.setName(getTestName());
         element.addRemoteAddressPolicy(remoteReceiveFromAddress);

         final AMQPBrokerConnectConfiguration amqpConnection =
            new AMQPBrokerConnectConfiguration(getTestName(), "tcp://" + remoteURI.getHost() + ":" + remoteURI.getPort());
         amqpConnection.setReconnectAttempts(0);// No reconnects
         amqpConnection.addElement(element);

         server.getConfiguration().addAMQPConnection(amqpConnection);
         server.start();
         server.addAddressInfo(new AddressInfo(getTestName()).addRoutingType(RoutingType.MULTICAST));

         final String federationResourceName = AMQPFederationManagementSupport.getFederationSourceResourceName(getTestName(), getTestName());
         final String policyResourceName = AMQPFederationManagementSupport.getFederationSourcePolicyResourceName(getTestName(), getTestName(), "remote-address-policy");
         final String producerResourceName = AMQPFederationManagementSupport.getFederationSourceAddressProducerResourceName(getTestName(), getTestName(), "remote-address-policy", getTestName());

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         peer.expectAttach().ofSender().withName("federation-address-receiver")
                                       .withOfferedCapabilities(FEDERATION_ADDRESS_RECEIVER.toString())
                                       .withTarget().also()
                                       .withSource().withAddress(getTestName());

         // Connect to server from remote as if queue had demand and matched our remote federation policy
         peer.remoteAttach().ofReceiver()
                            .withDesiredCapabilities(FEDERATION_ADDRESS_RECEIVER.toString())
                            .withName("federation-address-receiver")
                            .withSenderSettleModeUnsettled()
                            .withReceivervSettlesFirst()
                            .withProperty(FEDERATION_POLICY_NAME.toString(), "remote-address-policy")
                            .withSource().withDurabilityOfNone()
                                         .withExpiryPolicyOnLinkDetach()
                                         .withAddress(getTestName())
                                         .withCapabilities("topic")
                                         .and()
                            .withTarget().and()
                            .now();
         peer.remoteFlow().withLinkCredit(10).now();

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         peer.expectConnectionToDrop();

         final BrokerConnectionControl brokerConnection =
            server.getManagementService().getBrokerConnectionControl(getTestName());
         final AMQPFederationControl federationControl =
            (AMQPFederationControl) server.getManagementService().getUntypedControl(federationResourceName);
         final AMQPFederationRemotePolicyControlType remotePolicyControl = (AMQPFederationRemotePolicyControlType)
            server.getManagementService().getUntypedControl(policyResourceName);
         final AMQPFederationProducerControl producerControl = (AMQPFederationProducerControl)
            server.getManagementService().getUntypedControl(producerResourceName);

         assertNotNull(brokerConnection);
         assertTrue(brokerConnection.isConnected());
         assertNotNull(remotePolicyControl);
         assertNotNull(producerControl);
         assertEquals(0, federationControl.getMessagesSent());
         assertEquals(0, remotePolicyControl.getMessagesSent());
         assertEquals(0, producerControl.getMessagesSent());

         brokerConnection.stop();

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         // Broker connection stop should clean up producer instance from management.
         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(producerResourceName) == null, 10_000, 100);

         assertNotNull(server.getManagementService().getUntypedControl(policyResourceName));

         peer.close();
      }
   }

   @Test
   @Timeout(20)
   public void testRemoteQueueFederationTracksMessagesAtPolicyAndProducerLevels() throws Exception {
      final MessageAnnotationsMatcher maMatcher = new MessageAnnotationsMatcher(true);
      maMatcher.withEntry(OPERATION_TYPE.toString(), Matchers.is(ADD_QUEUE_POLICY));
      final Map<String, Object> policyMap = new LinkedHashMap<>();

      final List<String> includes = new ArrayList<>();
      includes.add("*");
      includes.add(getTestName());

      policyMap.put(POLICY_NAME, "remote-queue-policy");
      policyMap.put(AUTO_CREATE, false);
      policyMap.put(AUTO_DELETE, false);
      policyMap.put(AUTO_DELETE_DELAY, 0L);
      policyMap.put(AUTO_DELETE_MSG_COUNT, 0L);
      policyMap.put(QUEUE_INCLUDE_FEDERATED, false);
      policyMap.put(QUEUE_PRIORITY_ADJUSTMENT, 64);
      policyMap.put(QUEUE_INCLUDES, includes);

      final EncodedAmqpValueMatcher bodyMatcher = new EncodedAmqpValueMatcher(policyMap);
      final TransferPayloadCompositeMatcher payloadMatcher = new TransferPayloadCompositeMatcher();
      payloadMatcher.setMessageAnnotationsMatcher(maMatcher);
      payloadMatcher.addMessageContentMatcher(bodyMatcher);

      try (ProtonTestServer peer = new ProtonTestServer()) {
         peer.expectSASLAnonymousConnect();
         peer.expectOpen().respond();
         peer.expectBegin().respond();
         peer.expectAttach().ofSender()
                            .withHandle(0)
                            .withDesiredCapability(FEDERATION_CONTROL_LINK.toString())
                            .respond()
                            .withOfferedCapabilities(FEDERATION_CONTROL_LINK.toString());
         peer.expectAttach().ofSender()
                            .withTarget().withDynamic(true)
                            .and()
                            .withDesiredCapability(FEDERATION_EVENT_LINK.toString())
                            .respondInKind()
                            .withTarget().withAddress("test-dynamic-events-sender");
         peer.remoteFlow().withLinkCredit(10).queue();
         peer.remoteFlow().withLinkCredit(10).withHandle(0).queue(); // Give control link credit now to ensure ordering
         peer.expectTransfer().withPayload(payloadMatcher); // Remote address policy
         peer.start();

         final URI remoteURI = peer.getServerURI();
         logger.info("Test started, peer listening on: {}", remoteURI);

         final AMQPFederationQueuePolicyElement remoteReceiveFromQueue = new AMQPFederationQueuePolicyElement();
         remoteReceiveFromQueue.setName("remote-queue-policy");
         remoteReceiveFromQueue.setIncludeFederated(false);
         remoteReceiveFromQueue.setPriorityAdjustment(64);
         remoteReceiveFromQueue.addToIncludes("*", getTestName());

         final AMQPFederatedBrokerConnectionElement element = new AMQPFederatedBrokerConnectionElement();
         element.setName(getTestName());
         element.addRemoteQueuePolicy(remoteReceiveFromQueue);

         final AMQPBrokerConnectConfiguration amqpConnection =
            new AMQPBrokerConnectConfiguration(getTestName(), "tcp://" + remoteURI.getHost() + ":" + remoteURI.getPort());
         amqpConnection.setReconnectAttempts(0);// No reconnects
         amqpConnection.addElement(element);

         server.getConfiguration().addAMQPConnection(amqpConnection);
         server.start();
         server.createQueue(QueueConfiguration.of(getTestName()).setRoutingType(RoutingType.ANYCAST)
                                                                .setAddress(getTestName())
                                                                .setAutoCreated(false));

         final String federationResourceName = AMQPFederationManagementSupport.getFederationSourceResourceName(getTestName(), getTestName());
         final String policyResourceName = AMQPFederationManagementSupport.getFederationSourcePolicyResourceName(getTestName(), getTestName(), "remote-queue-policy");
         final String producerResourceName = AMQPFederationManagementSupport.getFederationSourceAddressProducerResourceName(getTestName(), getTestName(), "remote-queue-policy", getTestName() + "::" + getTestName());

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         peer.expectAttach().ofSender().withName("federation-queue-receiver")
                                       .withOfferedCapabilities(FEDERATION_QUEUE_RECEIVER.toString())
                                       .withTarget().also()
                                       .withSource().withAddress(getTestName() + "::" + getTestName());

         // Connect to server from remote as if queue had demand and matched our remote federation policy
         peer.remoteAttach().ofReceiver()
                            .withDesiredCapabilities(FEDERATION_QUEUE_RECEIVER.toString())
                            .withName("federation-queue-receiver")
                            .withSenderSettleModeUnsettled()
                            .withReceivervSettlesFirst()
                            .withProperty(FEDERATION_POLICY_NAME.toString(), "remote-queue-policy")
                            .withSource().withDurabilityOfNone()
                                         .withExpiryPolicyOnLinkDetach()
                                         .withAddress(getTestName() + "::" + getTestName())
                                         .withCapabilities("queue")
                                         .and()
                            .withTarget().and()
                            .now();
         peer.remoteFlow().withLinkCredit(10).now();

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         peer.expectTransfer().accept(); // Federated message

         // Federate a message to check link is attached properly
         final ConnectionFactory factory = CFUtil.createConnectionFactory("AMQP", "tcp://localhost:" + AMQP_PORT);

         try (Connection connection = factory.createConnection()) {
            final Session session = connection.createSession(Session.AUTO_ACKNOWLEDGE);
            final MessageProducer producer = session.createProducer(session.createQueue(getTestName()));

            producer.send(session.createMessage());
         }

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         final AMQPFederationControl federationControl =
            (AMQPFederationControl) server.getManagementService().getUntypedControl(federationResourceName);
         final AMQPFederationRemotePolicyControlType remotePolicyControl = (AMQPFederationRemotePolicyControlType)
            server.getManagementService().getUntypedControl(policyResourceName);
         AMQPFederationProducerControl producerControl = (AMQPFederationProducerControl)
            server.getManagementService().getUntypedControl(producerResourceName);

         assertNotNull(remotePolicyControl);
         assertNotNull(producerControl);

         assertEquals("remote-queue-policy", remotePolicyControl.getName());
         assertEquals("queue-federation", remotePolicyControl.getType());
         assertEquals(getTestName(), producerControl.getQueueName());

         assertEquals(1, federationControl.getMessagesSent());
         assertEquals(1, remotePolicyControl.getMessagesSent());
         assertEquals(1, producerControl.getMessagesSent());

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         peer.expectTransfer().accept(); // Federated message

         try (Connection connection = factory.createConnection()) {
            final Session session = connection.createSession(Session.AUTO_ACKNOWLEDGE);
            final MessageProducer producer = session.createProducer(session.createQueue(getTestName()));

            producer.send(session.createMessage());
         }

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         assertEquals(2, federationControl.getMessagesSent());
         assertEquals(2, remotePolicyControl.getMessagesSent());
         assertEquals(2, producerControl.getMessagesSent());

         // Disconnect the remote federation consumer.
         peer.expectDetach().respond();
         peer.remoteDetach().now();

         peer.waitForScriptToComplete(500000, TimeUnit.SECONDS);

         // Should have cleaned up the producer management resource
         assertNull(server.getManagementService().getUntypedControl(producerResourceName));

         peer.expectAttach().ofSender().withName("federation-queue-receiver")
                                       .withOfferedCapabilities(FEDERATION_QUEUE_RECEIVER.toString())
                                       .withTarget().also()
                                       .withSource().withAddress(getTestName() + "::" + getTestName());

         // Connect to server from remote as if queue had demand and matched our remote federation policy
         peer.remoteAttach().ofReceiver()
                            .withDesiredCapabilities(FEDERATION_QUEUE_RECEIVER.toString())
                            .withName("federation-queue-receiver")
                            .withSenderSettleModeUnsettled()
                            .withReceivervSettlesFirst()
                            .withProperty(FEDERATION_POLICY_NAME.toString(), "remote-queue-policy")
                            .withSource().withDurabilityOfNone()
                                         .withExpiryPolicyOnLinkDetach()
                                         .withAddress(getTestName() + "::" + getTestName())
                                         .withCapabilities("queue")
                                         .and()
                            .withTarget().and()
                            .now();
         peer.remoteFlow().withLinkCredit(10).now();

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         peer.expectTransfer().accept(); // Federated message

         producerControl = (AMQPFederationProducerControl)
            server.getManagementService().getUntypedControl(producerResourceName);

         assertNotNull(producerControl);
         assertEquals(getTestName(), producerControl.getQueueName());
         assertEquals(0, producerControl.getMessagesSent());

         try (Connection connection = factory.createConnection()) {
            final Session session = connection.createSession(Session.AUTO_ACKNOWLEDGE);
            final MessageProducer producer = session.createProducer(session.createQueue(getTestName()));

            producer.send(session.createMessage());
         }

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         assertEquals(3, federationControl.getMessagesSent());
         assertEquals(3, remotePolicyControl.getMessagesSent());
         assertEquals(1, producerControl.getMessagesSent());

         peer.close();

         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(producerResourceName) == null, 5000, 100);
      }
   }

   @Test
   @Timeout(20)
   public void testRemoteQueueFederationTrackingCleanedUpOnBrokerConnectionStopped() throws Exception {
      final MessageAnnotationsMatcher maMatcher = new MessageAnnotationsMatcher(true);
      maMatcher.withEntry(OPERATION_TYPE.toString(), Matchers.is(ADD_QUEUE_POLICY));
      final Map<String, Object> policyMap = new LinkedHashMap<>();

      final List<String> includes = new ArrayList<>();
      includes.add("*");
      includes.add(getTestName());

      policyMap.put(POLICY_NAME, "remote-queue-policy");
      policyMap.put(AUTO_CREATE, false);
      policyMap.put(AUTO_DELETE, false);
      policyMap.put(AUTO_DELETE_DELAY, 0L);
      policyMap.put(AUTO_DELETE_MSG_COUNT, 0L);
      policyMap.put(QUEUE_INCLUDE_FEDERATED, false);
      policyMap.put(QUEUE_PRIORITY_ADJUSTMENT, 64);
      policyMap.put(QUEUE_INCLUDES, includes);

      final EncodedAmqpValueMatcher bodyMatcher = new EncodedAmqpValueMatcher(policyMap);
      final TransferPayloadCompositeMatcher payloadMatcher = new TransferPayloadCompositeMatcher();
      payloadMatcher.setMessageAnnotationsMatcher(maMatcher);
      payloadMatcher.addMessageContentMatcher(bodyMatcher);

      try (ProtonTestServer peer = new ProtonTestServer()) {
         peer.expectSASLAnonymousConnect();
         peer.expectOpen().respond();
         peer.expectBegin().respond();
         peer.expectAttach().ofSender()
                            .withHandle(0)
                            .withDesiredCapability(FEDERATION_CONTROL_LINK.toString())
                            .respond()
                            .withOfferedCapabilities(FEDERATION_CONTROL_LINK.toString());
         peer.expectAttach().ofSender()
                            .withTarget().withDynamic(true)
                            .and()
                            .withDesiredCapability(FEDERATION_EVENT_LINK.toString())
                            .respondInKind()
                            .withTarget().withAddress("test-dynamic-events-sender");
         peer.remoteFlow().withLinkCredit(10).queue();
         peer.remoteFlow().withLinkCredit(10).withHandle(0).queue(); // Give control link credit now to ensure ordering
         peer.expectTransfer().withPayload(payloadMatcher); // Remote address policy
         peer.start();

         final URI remoteURI = peer.getServerURI();
         logger.info("Test started, peer listening on: {}", remoteURI);

         final AMQPFederationQueuePolicyElement remoteReceiveFromQueue = new AMQPFederationQueuePolicyElement();
         remoteReceiveFromQueue.setName("remote-queue-policy");
         remoteReceiveFromQueue.setIncludeFederated(false);
         remoteReceiveFromQueue.setPriorityAdjustment(64);
         remoteReceiveFromQueue.addToIncludes("*", getTestName());

         final AMQPFederatedBrokerConnectionElement element = new AMQPFederatedBrokerConnectionElement();
         element.setName(getTestName());
         element.addRemoteQueuePolicy(remoteReceiveFromQueue);

         final AMQPBrokerConnectConfiguration amqpConnection =
            new AMQPBrokerConnectConfiguration(getTestName(), "tcp://" + remoteURI.getHost() + ":" + remoteURI.getPort());
         amqpConnection.setReconnectAttempts(0);// No reconnects
         amqpConnection.addElement(element);

         server.getConfiguration().addAMQPConnection(amqpConnection);
         server.start();
         server.createQueue(QueueConfiguration.of(getTestName()).setRoutingType(RoutingType.ANYCAST)
                                                                .setAddress(getTestName())
                                                                .setAutoCreated(false));

         final String federationResourceName = AMQPFederationManagementSupport.getFederationSourceResourceName(getTestName(), getTestName());
         final String policyResourceName = AMQPFederationManagementSupport.getFederationSourcePolicyResourceName(getTestName(), getTestName(), "remote-queue-policy");
         final String producerResourceName = AMQPFederationManagementSupport.getFederationSourceAddressProducerResourceName(getTestName(), getTestName(), "remote-queue-policy", getTestName() + "::" + getTestName());

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         peer.expectAttach().ofSender().withName("federation-queue-receiver")
                                       .withOfferedCapabilities(FEDERATION_QUEUE_RECEIVER.toString())
                                       .withTarget().also()
                                       .withSource().withAddress(getTestName() + "::" + getTestName());

         // Connect to server from remote as if queue had demand and matched our remote federation policy
         peer.remoteAttach().ofReceiver()
                            .withDesiredCapabilities(FEDERATION_QUEUE_RECEIVER.toString())
                            .withName("federation-queue-receiver")
                            .withSenderSettleModeUnsettled()
                            .withReceivervSettlesFirst()
                            .withProperty(FEDERATION_POLICY_NAME.toString(), "remote-queue-policy")
                            .withSource().withDurabilityOfNone()
                                         .withExpiryPolicyOnLinkDetach()
                                         .withAddress(getTestName() + "::" + getTestName())
                                         .withCapabilities("queue")
                                         .and()
                            .withTarget().and()
                            .now();
         peer.remoteFlow().withLinkCredit(10).now();

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         final BrokerConnectionControl brokerConnection =
            server.getManagementService().getBrokerConnectionControl(getTestName());
         final AMQPFederationControl federationControl =
            (AMQPFederationControl) server.getManagementService().getUntypedControl(federationResourceName);
         final AMQPFederationRemotePolicyControlType remotePolicyControl = (AMQPFederationRemotePolicyControlType)
            server.getManagementService().getUntypedControl(policyResourceName);
         final AMQPFederationProducerControl producerControl = (AMQPFederationProducerControl)
            server.getManagementService().getUntypedControl(producerResourceName);

         assertNotNull(brokerConnection);
         assertTrue(brokerConnection.isConnected());
         assertNotNull(remotePolicyControl);
         assertNotNull(producerControl);
         assertEquals(0, federationControl.getMessagesSent());
         assertEquals(0, remotePolicyControl.getMessagesSent());
         assertEquals(0, producerControl.getMessagesSent());

         brokerConnection.stop();

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         // Broker connection stop should clean up producer instance from management.
         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(producerResourceName) == null, 5_000, 100);

         assertNotNull(server.getManagementService().getUntypedControl(policyResourceName));

         peer.close();
      }
   }

   @Test
   @Timeout(20)
   public void testRemoteBrokerRegistersAndRemovesRemoteAddressFederationBrokerConnectionInManagement() throws Exception {
      server.start();
      server.addAddressInfo(new AddressInfo(getTestName()).addRoutingType(RoutingType.MULTICAST));

      final String serverNodeId = server.getNodeID().toString();
      final String brokerConnectionName = getTestName();
      final String remoteBrokerConnectionName = server.getNodeID() + "." + getTestName();
      final String federationResourceName =
         AMQPFederationManagementSupport.getFederationTargetResourceName(serverNodeId, brokerConnectionName, getTestName());
      final String policyResourceName = AMQPFederationManagementSupport.getFederationTargetPolicyResourceName(serverNodeId, brokerConnectionName, getTestName(), "address-policy");
      final String producerResourceName = AMQPFederationManagementSupport.getFederationTargetAddressProducerResourceName(serverNodeId, brokerConnectionName, getTestName(), "address-policy", getTestName());

      // Test registers and cleans up on connection closed by remote
      try (ProtonTestClient peer = new ProtonTestClient()) {
         scriptFederationConnectToRemote(peer, serverNodeId, brokerConnectionName, getTestName());
         peer.connect("localhost", AMQP_PORT);

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         final RemoteBrokerConnectionControl remoteBrokerConnection =
            server.getManagementService().getRemoteBrokerConnectionControl(remoteBrokerConnectionName);

         assertNotNull(remoteBrokerConnection);
         assertEquals(getTestName(), remoteBrokerConnection.getName());
         assertEquals(server.getNodeID().toString(), remoteBrokerConnection.getNodeId());

         final AMQPFederationControl federationControl =
            (AMQPFederationControl) server.getManagementService().getUntypedControl(federationResourceName);

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         peer.expectAttach().ofSender().withName(getTestName())
                                       .withOfferedCapabilities(FEDERATION_ADDRESS_RECEIVER.toString())
                                       .withSource().withAddress(getTestName());

         // Connect to remote as if an queue had demand and matched our federation policy
         peer.remoteAttach().ofReceiver()
                            .withDesiredCapabilities(FEDERATION_ADDRESS_RECEIVER.toString())
                            .withName(getTestName())
                            .withProperty(FEDERATION_POLICY_NAME.toString(), "address-policy")
                            .withSenderSettleModeUnsettled()
                            .withReceivervSettlesFirst()
                            .withSource().withDurabilityOfNone()
                                         .withExpiryPolicyOnLinkDetach()
                                         .withAddress(getTestName())
                                         .withCapabilities("topic")
                                         .and()
                            .withTarget().and()
                            .now();

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         final AMQPFederationRemotePolicyControlType remotePolicyControl = (AMQPFederationRemotePolicyControlType)
            server.getManagementService().getUntypedControl(policyResourceName);
         final AMQPFederationProducerControl producerControl = (AMQPFederationProducerControl)
            server.getManagementService().getUntypedControl(producerResourceName);

         assertNotNull(federationControl);
         assertNotNull(remotePolicyControl);
         assertNotNull(producerControl);

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         peer.expectClose();
         peer.remoteClose().now();

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         peer.close();

         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(remoteBrokerConnectionName) == null, 5_000, 50);
         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(federationResourceName) == null, 5_000, 50);
         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(policyResourceName) == null, 5_000, 50);
         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(producerResourceName) == null, 5_000, 50);
      }

      // Test registers and cleans up on connection dropped
      try (ProtonTestClient peer = new ProtonTestClient()) {
         scriptFederationConnectToRemote(peer, serverNodeId, brokerConnectionName, getTestName());
         peer.connect("localhost", AMQP_PORT);

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         final AMQPFederationControl federationControl =
            (AMQPFederationControl) server.getManagementService().getUntypedControl(federationResourceName);

         assertNotNull(federationControl);

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         peer.expectAttach().ofSender().withName(getTestName())
                                       .withOfferedCapabilities(FEDERATION_ADDRESS_RECEIVER.toString())
                                       .withSource().withAddress(getTestName());

         // Connect to remote as if an queue had demand and matched our federation policy
         peer.remoteAttach().ofReceiver()
                            .withDesiredCapabilities(FEDERATION_ADDRESS_RECEIVER.toString())
                            .withName(getTestName())
                            .withProperty(FEDERATION_POLICY_NAME.toString(), "address-policy")
                            .withSenderSettleModeUnsettled()
                            .withReceivervSettlesFirst()
                            .withSource().withDurabilityOfNone()
                                         .withExpiryPolicyOnLinkDetach()
                                         .withAddress(getTestName())
                                         .withCapabilities("topic")
                                         .and()
                            .withTarget().and()
                            .now();

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         final AMQPFederationRemotePolicyControlType remotePolicyControl = (AMQPFederationRemotePolicyControlType)
            server.getManagementService().getUntypedControl(policyResourceName);
         final AMQPFederationProducerControl producerControl = (AMQPFederationProducerControl)
            server.getManagementService().getUntypedControl(producerResourceName);

         assertNotNull(federationControl);
         assertNotNull(remotePolicyControl);
         assertNotNull(producerControl);

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         peer.close();

         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(remoteBrokerConnectionName) == null, 5_000, 50);
         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(federationResourceName) == null, 5_000, 50);
      }
   }

   @Test
   @Timeout(20)
   public void testRemoteBrokerRegistersAndRemovesRemoteQueueFederationBrokerConnectionInManagement() throws Exception {
      server.start();
      server.createQueue(QueueConfiguration.of(getTestName()).setRoutingType(RoutingType.ANYCAST)
                                                             .setAddress(getTestName())
                                                             .setAutoCreated(false));

      final String serverNodeId = server.getNodeID().toString();
      final String brokerConnectionName = getTestName();
      final String remoteBrokerConnectionName = server.getNodeID() + "." + getTestName();
      final String federationResourceName =
         AMQPFederationManagementSupport.getFederationTargetResourceName(serverNodeId, brokerConnectionName, getTestName());
      final String policyResourceName = AMQPFederationManagementSupport.getFederationTargetPolicyResourceName(serverNodeId, brokerConnectionName, getTestName(), "queue-policy");
      final String producerResourceName = AMQPFederationManagementSupport.getFederationTargetQueueProducerResourceName(serverNodeId, brokerConnectionName, getTestName(), "queue-policy", getTestName() + "::" + getTestName());

      // Test registers and cleans up on connection closed by remote
      try (ProtonTestClient peer = new ProtonTestClient()) {
         scriptFederationConnectToRemote(peer, serverNodeId, brokerConnectionName, getTestName());
         peer.connect("localhost", AMQP_PORT);

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         final RemoteBrokerConnectionControl remoteBrokerConnection =
            server.getManagementService().getRemoteBrokerConnectionControl(remoteBrokerConnectionName);

         assertNotNull(remoteBrokerConnection);
         assertEquals(getTestName(), remoteBrokerConnection.getName());
         assertEquals(server.getNodeID().toString(), remoteBrokerConnection.getNodeId());

         final AMQPFederationControl federationControl =
            (AMQPFederationControl) server.getManagementService().getUntypedControl(federationResourceName);

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         peer.expectAttach().ofSender().withName(getTestName() + "::" + getTestName())
                                       .withOfferedCapabilities(FEDERATION_QUEUE_RECEIVER.toString())
                                       .withSource().withAddress(getTestName() + "::" + getTestName());

         // Connect to remote as if an queue had demand and matched our federation policy
         peer.remoteAttach().ofReceiver()
                            .withDesiredCapabilities(FEDERATION_QUEUE_RECEIVER.toString())
                            .withName(getTestName() + "::" + getTestName())
                            .withProperty(FEDERATION_RECEIVER_PRIORITY.toString(), DEFAULT_QUEUE_RECEIVER_PRIORITY_ADJUSTMENT)
                            .withProperty(FEDERATION_POLICY_NAME.toString(), "queue-policy")
                            .withSenderSettleModeUnsettled()
                            .withReceivervSettlesFirst()
                            .withSource().withDurabilityOfNone()
                                         .withExpiryPolicyOnLinkDetach()
                                         .withAddress(getTestName() + "::" + getTestName())
                                         .withCapabilities("queue")
                                         .and()
                            .withTarget().and()
                            .now();

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         final AMQPFederationRemotePolicyControlType remotePolicyControl = (AMQPFederationRemotePolicyControlType)
            server.getManagementService().getUntypedControl(policyResourceName);
         final AMQPFederationProducerControl producerControl = (AMQPFederationProducerControl)
            server.getManagementService().getUntypedControl(producerResourceName);

         assertNotNull(federationControl);
         assertNotNull(remotePolicyControl);
         assertNotNull(producerControl);

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         peer.expectClose();
         peer.remoteClose().now();

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         peer.close();

         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(remoteBrokerConnectionName) == null, 5_000, 50);
         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(federationResourceName) == null, 5_000, 50);
         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(policyResourceName) == null, 5_000, 50);
         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(producerResourceName) == null, 5_000, 50);
      }

      // Test registers and cleans up on connection dropped
      try (ProtonTestClient peer = new ProtonTestClient()) {
         scriptFederationConnectToRemote(peer, serverNodeId, brokerConnectionName, getTestName());
         peer.connect("localhost", AMQP_PORT);

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         final AMQPFederationControl federationControl =
            (AMQPFederationControl) server.getManagementService().getUntypedControl(federationResourceName);

         assertNotNull(federationControl);

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         peer.expectAttach().ofSender().withName(getTestName() + "::" + getTestName())
                                       .withOfferedCapabilities(FEDERATION_QUEUE_RECEIVER.toString())
                                       .withSource().withAddress(getTestName() + "::" + getTestName());

         // Connect to remote as if an queue had demand and matched our federation policy
         peer.remoteAttach().ofReceiver()
                            .withDesiredCapabilities(FEDERATION_QUEUE_RECEIVER.toString())
                            .withName(getTestName() + "::" + getTestName())
                            .withProperty(FEDERATION_RECEIVER_PRIORITY.toString(), DEFAULT_QUEUE_RECEIVER_PRIORITY_ADJUSTMENT)
                            .withProperty(FEDERATION_POLICY_NAME.toString(), "queue-policy")
                            .withSenderSettleModeUnsettled()
                            .withReceivervSettlesFirst()
                            .withSource().withDurabilityOfNone()
                                         .withExpiryPolicyOnLinkDetach()
                                         .withAddress(getTestName() + "::" + getTestName())
                                         .withCapabilities("queue")
                                         .and()
                            .withTarget().and()
                            .now();

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         final AMQPFederationRemotePolicyControlType remotePolicyControl = (AMQPFederationRemotePolicyControlType)
            server.getManagementService().getUntypedControl(policyResourceName);
         final AMQPFederationProducerControl producerControl = (AMQPFederationProducerControl)
            server.getManagementService().getUntypedControl(producerResourceName);

         assertNotNull(federationControl);
         assertNotNull(remotePolicyControl);
         assertNotNull(producerControl);

         peer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         peer.close();

         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(remoteBrokerConnectionName) == null, 5_000, 50);
         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(federationResourceName) == null, 5_000, 50);
      }
   }

   @Test
   @Timeout(20)
   public void testRemoteBrokerQueueFederationProducersFromDifferentNodesDoNotCollideInManagement() throws Exception {
      server.start();
      server.createQueue(QueueConfiguration.of(getTestName()).setRoutingType(RoutingType.ANYCAST)
                                                             .setAddress(getTestName())
                                                             .setAutoCreated(false));

      // Two remote brokers can federate with this broker using the same broker connection name and the
      // same federation and policy names, the management resources created for each of them must remain
      // scoped to the remote node or one peer can displace or remove the other from management.
      final String firstNodeId = UUID.randomUUID().toString();
      final String secondNodeId = UUID.randomUUID().toString();
      final String brokerConnectionName = getTestName();
      final String federationName = getTestName();
      final String policyName = "queue-policy";
      final String fqqn = getTestName() + "::" + getTestName();

      final String firstPolicyResourceName = AMQPFederationManagementSupport.getFederationTargetPolicyResourceName(firstNodeId, brokerConnectionName, federationName, policyName);
      final String secondPolicyResourceName = AMQPFederationManagementSupport.getFederationTargetPolicyResourceName(secondNodeId, brokerConnectionName, federationName, policyName);
      final String firstProducerResourceName = AMQPFederationManagementSupport.getFederationTargetQueueProducerResourceName(firstNodeId, brokerConnectionName, federationName, policyName, fqqn);
      final String secondProducerResourceName = AMQPFederationManagementSupport.getFederationTargetQueueProducerResourceName(secondNodeId, brokerConnectionName, federationName, policyName, fqqn);

      // Same broker connection, federation, policy and queue but a different remote node so the
      // resource names used to track each federation producer must not be the same.
      assertNotEquals(firstProducerResourceName, secondProducerResourceName);

      try (ProtonTestClient firstPeer = new ProtonTestClient();
           ProtonTestClient secondPeer = new ProtonTestClient()) {

         scriptFederationConnectToRemote(firstPeer, firstNodeId, brokerConnectionName, federationName);
         scriptFederationConnectToRemote(secondPeer, secondNodeId, brokerConnectionName, federationName);

         firstPeer.connect("localhost", AMQP_PORT);
         secondPeer.connect("localhost", AMQP_PORT);

         firstPeer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         firstPeer.expectAttach().ofSender().withName(fqqn)
                  .withOfferedCapabilities(FEDERATION_QUEUE_RECEIVER.toString())
                  .withSource().withAddress(fqqn);

         // Connect to remote as if the queue had demand and matched our federation policy
         firstPeer.remoteAttach().ofReceiver()
                  .withDesiredCapabilities(FEDERATION_QUEUE_RECEIVER.toString())
                  .withName(fqqn)
                  .withProperty(FEDERATION_RECEIVER_PRIORITY.toString(), DEFAULT_QUEUE_RECEIVER_PRIORITY_ADJUSTMENT)
                  .withProperty(FEDERATION_POLICY_NAME.toString(), policyName)
                  .withSenderSettleModeUnsettled()
                  .withReceivervSettlesFirst()
                  .withSource().withDurabilityOfNone()
                               .withExpiryPolicyOnLinkDetach()
                               .withAddress(fqqn)
                               .withCapabilities("queue")
                               .and()
                  .withTarget().and()
                  .now();
         firstPeer.remoteFlow().withLinkCredit(10).now();

         firstPeer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         secondPeer.expectAttach().ofSender().withName(fqqn)
                   .withOfferedCapabilities(FEDERATION_QUEUE_RECEIVER.toString())
                   .withSource().withAddress(fqqn);

         // Connect to remote as if the same queue had demand on the second remote broker as well
         secondPeer.remoteAttach().ofReceiver()
                   .withDesiredCapabilities(FEDERATION_QUEUE_RECEIVER.toString())
                   .withName(fqqn)
                   .withProperty(FEDERATION_RECEIVER_PRIORITY.toString(), DEFAULT_QUEUE_RECEIVER_PRIORITY_ADJUSTMENT)
                   .withProperty(FEDERATION_POLICY_NAME.toString(), policyName)
                   .withSenderSettleModeUnsettled()
                   .withReceivervSettlesFirst()
                   .withSource().withDurabilityOfNone()
                                .withExpiryPolicyOnLinkDetach()
                                .withAddress(fqqn)
                                .withCapabilities("queue")
                                .and()
                   .withTarget().and()
                   .now();
         secondPeer.remoteFlow().withLinkCredit(10).now();

         secondPeer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         // Each remote node should have its own policy and federation producer management resources.
         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(firstPolicyResourceName) != null, 5_000, 50);
         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(secondPolicyResourceName) != null, 5_000, 50);
         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(firstProducerResourceName) != null, 5_000, 50);
         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(secondProducerResourceName) != null, 5_000, 50);

         final AMQPFederationProducerControl firstProducerControl = (AMQPFederationProducerControl)
            server.getManagementService().getUntypedControl(firstProducerResourceName);
         final AMQPFederationProducerControl secondProducerControl = (AMQPFederationProducerControl)
            server.getManagementService().getUntypedControl(secondProducerResourceName);

         assertNotNull(firstProducerControl);
         assertNotNull(secondProducerControl);
         assertNotSame(firstProducerControl, secondProducerControl);

         // Drop the first peer, its producer should be removed from management while the remaining
         // peer's producer must stay visible as it is still actively federating from this broker.
         firstPeer.expectClose();
         firstPeer.remoteClose().now();
         firstPeer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         firstPeer.close();

         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(firstProducerResourceName) == null, 5_000, 50);

         assertNotNull(server.getManagementService().getUntypedControl(secondProducerResourceName));
         assertSame(secondProducerControl, server.getManagementService().getUntypedControl(secondProducerResourceName));

         secondPeer.expectClose();
         secondPeer.remoteClose().now();
         secondPeer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(secondProducerResourceName) == null, 5_000, 50);
      }
   }

   @Test
   @Timeout(20)
   public void testRemoteBrokerQueueFederationConsumersFromDifferentNodesDoNotCollideInManagement() throws Exception {
      server.start();

      // Each remote broker announces the same named queue policy over its own federation control link which
      // causes this broker to create a federation consumer for the local queue once it has demand, one for
      // each remote. The management resources they create should never overlap and clobber each other since
      // the should be scoped to the remote node ID of each broker.
      final String firstNodeId = UUID.randomUUID().toString();
      final String secondNodeId = UUID.randomUUID().toString();
      final String brokerConnectionName = getTestName();
      final String federationName = getTestName();
      final String policyName = "queue-policy";
      final String fqqn = getTestName() + "::" + getTestName();

      final String firstPolicyResourceName = AMQPFederationManagementSupport.getFederationTargetPolicyResourceName(firstNodeId, brokerConnectionName, federationName, policyName);
      final String secondPolicyResourceName = AMQPFederationManagementSupport.getFederationTargetPolicyResourceName(secondNodeId, brokerConnectionName, federationName, policyName);
      final String firstConsumerResourceName = AMQPFederationManagementSupport.getFederationTargetQueueConsumerResourceName(firstNodeId, brokerConnectionName, federationName, policyName, fqqn);
      final String secondConsumerResourceName = AMQPFederationManagementSupport.getFederationTargetQueueConsumerResourceName(secondNodeId, brokerConnectionName, federationName, policyName, fqqn);

      // Same broker connection, federation and policy names and the same local queue so the resource names
      // used to track each federation consumer must still be distinct.
      assertNotEquals(firstConsumerResourceName, secondConsumerResourceName);

      try (ProtonTestClient firstPeer = new ProtonTestClient();
           ProtonTestClient secondPeer = new ProtonTestClient()) {

         scriptFederationConnectToRemote(firstPeer, firstNodeId, brokerConnectionName, federationName);
         scriptFederationConnectToRemote(secondPeer, secondNodeId, brokerConnectionName, federationName);

         firstPeer.connect("localhost", AMQP_PORT);
         secondPeer.connect("localhost", AMQP_PORT);

         firstPeer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         firstPeer.expectDisposition().withSettled(true).withState().accepted();

         sendQueuePolicyToRemote(firstPeer, policyName, getTestName());

         firstPeer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         secondPeer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         secondPeer.expectDisposition().withSettled(true).withState().accepted();

         sendQueuePolicyToRemote(secondPeer, policyName, getTestName());

         secondPeer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         // Each remote should now have its own federation policy management resource.
         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(firstPolicyResourceName) != null, 5_000, 50);
         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(secondPolicyResourceName) != null, 5_000, 50);

         firstPeer.expectAttach().ofReceiver()
                                 .withDesiredCapability(FEDERATION_QUEUE_RECEIVER.toString())
                                 .withSource().withAddress(fqqn)
                                 .and()
                                 .respondInKind(); // This broker detected demand and created a federation consumer
         firstPeer.expectFlow().withLinkCredit(AmqpSupport.AMQP_CREDITS_DEFAULT);

         secondPeer.expectAttach().ofReceiver()
                                  .withDesiredCapability(FEDERATION_QUEUE_RECEIVER.toString())
                                  .withSource().withAddress(fqqn)
                                  .and()
                                  .respondInKind(); // This broker detected demand and created a federation consumer
         secondPeer.expectFlow().withLinkCredit(AmqpSupport.AMQP_CREDITS_DEFAULT);

         final ConnectionFactory factory = CFUtil.createConnectionFactory("AMQP", "tcp://localhost:" + AMQP_PORT);

         try (Connection connection = factory.createConnection()) {
            final Session session = connection.createSession(Session.AUTO_ACKNOWLEDGE);
            session.createConsumer(session.createQueue(getTestName()));

            connection.start();

            // Each remote node should now have its own federation consumer management resource.
            Wait.assertTrue(() -> server.getManagementService().getUntypedControl(firstConsumerResourceName) != null, 5_000, 50);
            Wait.assertTrue(() -> server.getManagementService().getUntypedControl(secondConsumerResourceName) != null, 5_000, 50);

            final AMQPFederationConsumerControl firstConsumerControl = (AMQPFederationConsumerControl)
               server.getManagementService().getUntypedControl(firstConsumerResourceName);
            final AMQPFederationConsumerControl secondConsumerControl = (AMQPFederationConsumerControl)
               server.getManagementService().getUntypedControl(secondConsumerResourceName);

            assertNotNull(firstConsumerControl);
            assertNotNull(secondConsumerControl);
            assertNotSame(firstConsumerControl, secondConsumerControl);

            // Drop the first peers connection, its consumer should be removed from management while the
            // remaining peer's consumer must stay visible as it is still actively federating here.
            firstPeer.waitForScriptToComplete(5, TimeUnit.SECONDS);
            firstPeer.close();

            Wait.assertTrue(() -> server.getManagementService().getUntypedControl(firstConsumerResourceName) == null, 5_000, 50);

            assertNotNull(server.getManagementService().getUntypedControl(secondConsumerResourceName));
            assertSame(secondConsumerControl, server.getManagementService().getUntypedControl(secondConsumerResourceName));

            secondPeer.waitForScriptToComplete(5, TimeUnit.SECONDS);
            secondPeer.close();

            Wait.assertTrue(() -> server.getManagementService().getUntypedControl(secondConsumerResourceName) == null, 5_000, 50);
         }
      }
   }

   @Test
   @Timeout(20)
   public void testRemoteBrokerAddressFederationProducersFromDifferentNodesDoNotCollideInManagement() throws Exception {
      server.start();
      server.addAddressInfo(new AddressInfo(getTestName()).addRoutingType(RoutingType.MULTICAST));

      // Two remote brokers can demand the same federated address using the same broker connection name and the
      // same federation and policy names. The management resources they create should never overlap and clobber
      // each other since the should be scoped to the remote node ID of each broker.
      final String firstNodeId = UUID.randomUUID().toString();
      final String secondNodeId = UUID.randomUUID().toString();
      final String brokerConnectionName = getTestName();
      final String federationName = getTestName();
      final String policyName = "address-policy";
      final String address = getTestName();

      final String firstProducerResourceName = AMQPFederationManagementSupport.getFederationTargetAddressProducerResourceName(firstNodeId, brokerConnectionName, federationName, policyName, address);
      final String secondProducerResourceName = AMQPFederationManagementSupport.getFederationTargetAddressProducerResourceName(secondNodeId, brokerConnectionName, federationName, policyName, address);

      // Same broker connection, federation, policy and federated address so the resource names used to track
      // each federation producer must still be distinct.
      assertNotEquals(firstProducerResourceName, secondProducerResourceName);

      try (ProtonTestClient firstPeer = new ProtonTestClient();
           ProtonTestClient secondPeer = new ProtonTestClient()) {

         scriptFederationConnectToRemote(firstPeer, firstNodeId, brokerConnectionName, federationName);
         scriptFederationConnectToRemote(secondPeer, secondNodeId, brokerConnectionName, federationName);

         firstPeer.connect("localhost", AMQP_PORT);
         secondPeer.connect("localhost", AMQP_PORT);

         firstPeer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         firstPeer.expectAttach().ofSender().withName("firstPeer-address-receiver")
                                            .withOfferedCapabilities(FEDERATION_ADDRESS_RECEIVER.toString())
                                            .withSource().withAddress(address);

         // Connect to remote as if the address had demand and matched our federation policy
         firstPeer.remoteAttach().ofReceiver()
                                 .withDesiredCapabilities(FEDERATION_ADDRESS_RECEIVER.toString())
                                 .withName("firstPeer-address-receiver")
                                 .withProperty(FEDERATION_POLICY_NAME.toString(), policyName)
                                 .withSenderSettleModeUnsettled()
                                 .withReceivervSettlesFirst()
                                 .withSource().withDurabilityOfNone()
                                              .withExpiryPolicyOnLinkDetach()
                                              .withAddress(address)
                                              .withCapabilities("topic")
                                              .and()
                                 .withTarget().and()
                                 .now();

         firstPeer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         secondPeer.expectAttach().ofSender().withName("secondPeer-address-receiver")
                                             .withOfferedCapabilities(FEDERATION_ADDRESS_RECEIVER.toString())
                                             .withSource().withAddress(address);

         // Connect to remote as if the address had demand and matched our federation policy
         secondPeer.remoteAttach().ofReceiver()
                                  .withDesiredCapabilities(FEDERATION_ADDRESS_RECEIVER.toString())
                                  .withName("secondPeer-address-receiver")
                                  .withProperty(FEDERATION_POLICY_NAME.toString(), policyName)
                                  .withSenderSettleModeUnsettled()
                                  .withReceivervSettlesFirst()
                                  .withSource().withDurabilityOfNone()
                                               .withExpiryPolicyOnLinkDetach()
                                               .withAddress(address)
                                               .withCapabilities("topic")
                                               .and()
                                  .withTarget().and()
                                  .now();

         secondPeer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         // Each remote node should now have its own federation producer management resource.
         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(firstProducerResourceName) != null, 5_000, 50);
         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(secondProducerResourceName) != null, 5_000, 50);

         final AMQPFederationProducerControl firstProducerControl = (AMQPFederationProducerControl)
            server.getManagementService().getUntypedControl(firstProducerResourceName);
         final AMQPFederationProducerControl secondProducerControl = (AMQPFederationProducerControl)
            server.getManagementService().getUntypedControl(secondProducerResourceName);

         assertNotNull(firstProducerControl);
         assertNotNull(secondProducerControl);
         assertNotSame(firstProducerControl, secondProducerControl);

         // Drop the first peers connection, its producer should be removed from management while the
         // remaining peer's producer must stay visible as it is still actively federating here.
         firstPeer.close();

         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(firstProducerResourceName) == null, 5_000, 50);

         assertNotNull(server.getManagementService().getUntypedControl(secondProducerResourceName));
         assertSame(secondProducerControl, server.getManagementService().getUntypedControl(secondProducerResourceName));

         secondPeer.close();

         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(secondProducerResourceName) == null, 5_000, 50);
      }
   }

   @Test
   @Timeout(20)
   public void testRemoteBrokerAddressFederationConsumersFromDifferentNodesDoNotCollideInManagement() throws Exception {
      server.start();

      // Each remote broker announces the same named address policy over its own federation control link which
      // causes this broker to create a federation consumer for the local address once it has demand, one for
      // each remote. The management resources they create should never overlap and clobber each other since
      // the should be scoped to the remote node ID of each broker.
      final String firstNodeId = UUID.randomUUID().toString();
      final String secondNodeId = UUID.randomUUID().toString();
      final String brokerConnectionName = getTestName();
      final String federationName = getTestName();
      final String policyName = "address-policy";
      final String address = getTestName();

      final String firstPolicyResourceName = AMQPFederationManagementSupport.getFederationTargetPolicyResourceName(firstNodeId, brokerConnectionName, federationName, policyName);
      final String secondPolicyResourceName = AMQPFederationManagementSupport.getFederationTargetPolicyResourceName(secondNodeId, brokerConnectionName, federationName, policyName);
      final String firstConsumerResourceName = AMQPFederationManagementSupport.getFederationTargetAddressConsumerResourceName(firstNodeId, brokerConnectionName, federationName, policyName, address);
      final String secondConsumerResourceName = AMQPFederationManagementSupport.getFederationTargetAddressConsumerResourceName(secondNodeId, brokerConnectionName, federationName, policyName, address);

      // Same broker connection, federation and policy names and the same federated address so the resource names
      // used to track each federation consumer must still be distinct.
      assertNotEquals(firstConsumerResourceName, secondConsumerResourceName);

      try (ProtonTestClient firstPeer = new ProtonTestClient();
           ProtonTestClient secondPeer = new ProtonTestClient()) {

         scriptFederationConnectToRemote(firstPeer, firstNodeId, brokerConnectionName, federationName);
         scriptFederationConnectToRemote(secondPeer, secondNodeId, brokerConnectionName, federationName);

         firstPeer.connect("localhost", AMQP_PORT);
         secondPeer.connect("localhost", AMQP_PORT);

         firstPeer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         firstPeer.expectDisposition().withSettled(true).withState().accepted();

         sendAddressPolicyToRemote(firstPeer, policyName, address);

         firstPeer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         secondPeer.waitForScriptToComplete(5, TimeUnit.SECONDS);
         secondPeer.expectDisposition().withSettled(true).withState().accepted();

         sendAddressPolicyToRemote(secondPeer, policyName, address);

         secondPeer.waitForScriptToComplete(5, TimeUnit.SECONDS);

         // Each remote should now have its own federation policy management resource.
         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(firstPolicyResourceName) != null, 5_000, 50);
         Wait.assertTrue(() -> server.getManagementService().getUntypedControl(secondPolicyResourceName) != null, 5_000, 50);

         firstPeer.expectAttach().ofReceiver()
                                 .withDesiredCapability(FEDERATION_ADDRESS_RECEIVER.toString())
                                 .withSource().withAddress(address)
                                 .and()
                                 .respondInKind(); // This broker detected demand and created a federation consumer
         firstPeer.expectFlow().withLinkCredit(AmqpSupport.AMQP_CREDITS_DEFAULT);

         secondPeer.expectAttach().ofReceiver()
                                  .withDesiredCapability(FEDERATION_ADDRESS_RECEIVER.toString())
                                  .withSource().withAddress(address)
                                  .and()
                                  .respondInKind(); // This broker detected demand and created a federation consumer
         secondPeer.expectFlow().withLinkCredit(AmqpSupport.AMQP_CREDITS_DEFAULT);

         final ConnectionFactory factory = CFUtil.createConnectionFactory("AMQP", "tcp://localhost:" + AMQP_PORT);

         try (Connection connection = factory.createConnection()) {
            final Session session = connection.createSession(Session.AUTO_ACKNOWLEDGE);
            session.createConsumer(session.createTopic(address));

            connection.start();

            // Each remote node should now have its own federation consumer management resource.
            Wait.assertTrue(() -> server.getManagementService().getUntypedControl(firstConsumerResourceName) != null, 5_000, 50);
            Wait.assertTrue(() -> server.getManagementService().getUntypedControl(secondConsumerResourceName) != null, 5_000, 50);

            final AMQPFederationConsumerControl firstConsumerControl = (AMQPFederationConsumerControl)
               server.getManagementService().getUntypedControl(firstConsumerResourceName);
            final AMQPFederationConsumerControl secondConsumerControl = (AMQPFederationConsumerControl)
               server.getManagementService().getUntypedControl(secondConsumerResourceName);

            assertNotNull(firstConsumerControl);
            assertNotNull(secondConsumerControl);
            assertNotSame(firstConsumerControl, secondConsumerControl);

            // Drop the first peers connection, its consumer should be removed from management while the
            // remaining peer's consumer must stay visible as it is still actively federating here.
            firstPeer.waitForScriptToComplete(5, TimeUnit.SECONDS);
            firstPeer.close();

            Wait.assertTrue(() -> server.getManagementService().getUntypedControl(firstConsumerResourceName) == null, 5_000, 50);

            assertNotNull(server.getManagementService().getUntypedControl(secondConsumerResourceName));
            assertSame(secondConsumerControl, server.getManagementService().getUntypedControl(secondConsumerResourceName));

            secondPeer.waitForScriptToComplete(5, TimeUnit.SECONDS);
            secondPeer.close();

            Wait.assertTrue(() -> server.getManagementService().getUntypedControl(secondConsumerResourceName) == null, 5_000, 50);
         }
      }
   }

   // Use this method to script the initial handshake that a broker that is establishing
   // a federation connection with a remote broker instance would perform.
   private void scriptFederationConnectToRemote(ProtonTestClient peer, String nodeId, String brokerConnectionName, String federationName) {
      final String federationControlLinkName = "Federation:control:" + UUID.randomUUID().toString();

      final Map<String, Object> brokerConnectionInfo = new HashMap<>();
      brokerConnectionInfo.put(NODE_ID, nodeId);
      brokerConnectionInfo.put(CONNECTION_NAME, brokerConnectionName);

      final Map<String, Object> federationConfiguration = new HashMap<>();
      federationConfiguration.put(RECEIVER_CREDITS, AmqpSupport.AMQP_CREDITS_DEFAULT);
      federationConfiguration.put(RECEIVER_CREDITS_LOW, AmqpSupport.AMQP_LOW_CREDITS_DEFAULT);

      final Map<String, Object> controlLinkProperties = new HashMap<>();
      controlLinkProperties.put(FEDERATION_CONFIGURATION.toString(), federationConfiguration);
      controlLinkProperties.put(FEDERATION_NAME.toString(), federationName);

      peer.queueClientSaslAnonymousConnect();
      peer.remoteOpen().withProperty(BROKER_CONNECTION_INFO.toString(), brokerConnectionInfo).queue();
      peer.expectOpen();
      peer.remoteBegin().queue();
      peer.expectBegin();
      peer.remoteAttach().ofSender()
                         .withInitialDeliveryCount(0)
                         .withName(federationControlLinkName)
                         .withPropertiesMap(controlLinkProperties)
                         .withDesiredCapabilities(FEDERATION_CONTROL_LINK.toString())
                         .withSenderSettleModeUnsettled()
                         .withReceivervSettlesFirst()
                         .withSource().also()
                         .withTarget().withDynamic(true)
                                      .withDurabilityOfNone()
                                      .withExpiryPolicyOnLinkDetach()
                                      .withLifetimePolicyOfDeleteOnClose()
                                      .withCapabilities("temporary-topic")
                                      .also()
                         .queue();
      peer.expectAttach().ofReceiver()
                         .withTarget()
                            .withAddress(notNullValue())
                         .also()
                         .withOfferedCapability(FEDERATION_CONTROL_LINK.toString());
      peer.expectFlow();
   }

   // Use this method to script the addition of an address policy by a remote broker that has
   // established a federation connection with this broker instance.
   private void sendAddressPolicyToRemote(ProtonTestClient peer, String policyName, String addressMatch) {
      final Map<String, Object> policyMap = new LinkedHashMap<>();

      policyMap.put(POLICY_NAME, policyName);
      policyMap.put(MAX_HOPS, 1);

      final List<String> includes = new ArrayList<>();
      includes.add(addressMatch);
      policyMap.put(ADDRESS_INCLUDES, includes);

      peer.remoteTransfer().withDeliveryId(0)
                           .withMessageAnnotations().withAnnotation(OPERATION_TYPE.toString(), ADD_ADDRESS_POLICY)
                           .also()
                           .withBody().withValue(policyMap)
                           .also()
                           .now();
   }

   // Use this method to script the addition of a queue policy by a remote broker that has
   // established a federation connection with this broker instance.
   private void sendQueuePolicyToRemote(ProtonTestClient peer, String policyName, String queueName) {
      final Map<String, Object> policyMap = new LinkedHashMap<>();

      policyMap.put(POLICY_NAME, policyName);
      policyMap.put(QUEUE_INCLUDE_FEDERATED, true);
      policyMap.put(QUEUE_PRIORITY_ADJUSTMENT, DEFAULT_QUEUE_RECEIVER_PRIORITY_ADJUSTMENT);
      policyMap.put(AUTO_CREATE, false);
      policyMap.put(AUTO_DELETE, false);
      policyMap.put(AUTO_DELETE_DELAY, 0L);
      policyMap.put(AUTO_DELETE_MSG_COUNT, 0L);

      // Queue policy filters are encoded as a flattened list of address and queue match pairs.
      final List<String> flattenedIncludes = new ArrayList<>();
      flattenedIncludes.add("#");
      flattenedIncludes.add(queueName);
      policyMap.put(QUEUE_INCLUDES, flattenedIncludes);

      peer.remoteTransfer().withDeliveryId(0)
                           .withMessageAnnotations().withAnnotation(OPERATION_TYPE.toString(), ADD_QUEUE_POLICY)
                           .also()
                           .withBody().withValue(policyMap)
                           .also()
                           .now();
   }
}
