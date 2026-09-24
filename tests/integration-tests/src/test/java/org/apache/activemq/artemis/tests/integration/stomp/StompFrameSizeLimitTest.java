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
package org.apache.activemq.artemis.tests.integration.stomp;

import java.lang.invoke.MethodHandles;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

import org.apache.activemq.artemis.core.protocol.stomp.Stomp;
import org.apache.activemq.artemis.core.remoting.impl.netty.TransportConstants;
import org.apache.activemq.artemis.logs.AssertionLoggerHandler;
import org.apache.activemq.artemis.tests.extensions.parameterized.Parameter;
import org.apache.activemq.artemis.tests.extensions.parameterized.ParameterizedTestExtension;
import org.apache.activemq.artemis.tests.extensions.parameterized.Parameters;
import org.apache.activemq.artemis.tests.integration.stomp.util.ClientStompFrame;
import org.apache.activemq.artemis.tests.integration.stomp.util.StompClientConnection;
import org.apache.activemq.artemis.tests.integration.stomp.util.StompClientConnectionFactory;
import org.apache.activemq.artemis.tests.util.Wait;
import org.apache.activemq.artemis.utils.RandomUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(ParameterizedTestExtension.class)
public class StompFrameSizeLimitTest extends StompTestBase {

   private static final Logger logger = LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

   private static final String ACCEPTOR_NAME = "stomp";

   private static final int INITIAL_LIMIT = 4 * 1024; // 64KB
   private static final int DATA_LIMIT = 1024 * 1024; // 1MB
   private static final int VERY_LARGE = 2097152; // 2MB

   enum StompVersion {
      V10("tcp+v10.stomp"),
      V11("tcp+v11.stomp"),
      V12("tcp+v12.stomp");

      private final String scheme;

      StompVersion(String scheme) {
         this.scheme = scheme;
      }

      public String getScheme() {
         return scheme;
      }
   }

   @Parameters(name = "version={0}")
   public static Collection<Object[]> parameters() {
      return Arrays.asList(new Object[][] {
         {StompVersion.V10}, {StompVersion.V11}, {StompVersion.V12}
      });
   }

   @Parameter
   public StompVersion stompVersion;

   public StompFrameSizeLimitTest() {
      super(null); // Will be overridden by parameter
   }

   @BeforeEach
   public void setupScheme() {
      scheme = stompVersion.getScheme();
   }

   @TestTemplate
   public void testConnectUnderInitialLimit() throws Exception {
      setupAcceptor(null, null);
      StompClientConnection conn = createStompConnection();
      conn.connect();
      conn.disconnect();
   }

   @TestTemplate
   public void testConnectExceedsInitialLimit() throws Exception {
      setupAcceptor(INITIAL_LIMIT, null);
      StompClientConnection conn = createStompConnection();
      try {
         conn.connect(RandomUtil.randomAlphaNumericString(INITIAL_LIMIT + 1), "pass");
         Wait.assertTrue("Server should close connection when frame exceeds initial limit", () -> !conn.getTransport().isConnected(), 5000, 20);
      } finally {
         safelyDisconnect(conn);
      }
   }

   @TestTemplate
   public void testSendUnderDataLimit() throws Exception {
      setupAcceptor(null, DATA_LIMIT);
      StompClientConnection conn = createStompConnection();
      conn.connect();
      // Send a message with body just under the data limit
      String body = RandomUtil.randomAlphaNumericString(DATA_LIMIT - (stompVersion == StompVersion.V12 ? 103 : 98));
      ClientStompFrame result = send(conn, getQueuePrefix() + getQueueName(), "text/plain", body, true);
      assertEquals(Stomp.Responses.RECEIPT, result.getCommand());
      Wait.assertEquals(1L, () -> server.locateQueue(getQueuePrefix() + getQueueName()).getMessageCount(), 2000, 10);
      assertTrue(conn.isConnected(), "Connection should still be open after valid SEND");
      conn.disconnect();
   }

   @TestTemplate
   public void testSendExceedsDataLimit() throws Exception {
      setupAcceptor(null, DATA_LIMIT);
      StompClientConnection conn = createStompConnection();
      conn.connect();
      // Try to send a message body far exceeding the data limit
      String hugeBody = RandomUtil.randomAlphaNumericString(VERY_LARGE);
      String queueName = RandomUtil.randomUUIDString();
      send(conn, queueName, "text/plain", hugeBody, false);

      assertTrue(Wait.waitFor(() -> !conn.getTransport().isConnected(), 5000), "Server should close connection when SEND frame exceeds data limit");
      assertNull(server.locateQueue(queueName), "Queue for failed send should not exist");
   }

   @TestTemplate
   public void testContentLengthValidationOnSend() throws Exception {
      setupAcceptor(null, DATA_LIMIT);
      StompClientConnection conn = createStompConnection();
      conn.connect();
      String body = RandomUtil.randomAlphaNumericString(DATA_LIMIT / 2);
      ClientStompFrame result = send(conn, getQueuePrefix() + getQueueName(), "text/plain", body, true);
      assertEquals(Stomp.Responses.RECEIPT, result.getCommand());
      Wait.assertEquals(1L, () -> server.locateQueue(getQueuePrefix() + getQueueName()).getMessageCount(), 2000, 10);
      assertTrue(conn.isConnected());
      conn.disconnect();
   }

   @TestTemplate
   public void testContentLengthExceedsMaxThrowsError() throws Exception {
      setupAcceptor(null, DATA_LIMIT);
      StompClientConnection conn = createStompConnection();
      conn.connect();
      // Send a SEND frame with content-length declaring more than the limit
      try {
         String body = RandomUtil.randomAlphaNumericString(DATA_LIMIT / 2);
         ClientStompFrame frame = conn.sendFrame(conn.createFrame(Stomp.Commands.SEND)
                                                    .addHeader(Stomp.Headers.Send.DESTINATION, getQueuePrefix() + getQueueName())
                                                    .addHeader(Stomp.Headers.CONTENT_TYPE, "text/plain")
                                                    .addHeader(Stomp.Headers.CONTENT_LENGTH, String.valueOf(body.length() * 4))
                                                    .addHeader(Stomp.Headers.RECEIPT_REQUESTED, RandomUtil.randomUUIDString())
                                                    .setBody(body));
         assertEquals(Stomp.Responses.ERROR, frame.getCommand());
         assertTrue(frame.getHeader(Stomp.Headers.Error.MESSAGE).contains("AMQ339042"));
         Wait.assertTrue("Server should close connection when content-length header exceeds max", () -> !conn.getTransport().isConnected(), 5000, 20);
      } finally {
         safelyDisconnect(conn);
      }
   }

   @TestTemplate
   public void testMalformedContentLengthThrowsError() throws Exception {
      setupAcceptor(null, DATA_LIMIT);
      StompClientConnection conn = createStompConnection();
      conn.connect();
      // Send a SEND frame whose content-length isn't a number at all
      try {
         ClientStompFrame frame = conn.sendFrame(conn.createFrame(Stomp.Commands.SEND)
                                                    .addHeader(Stomp.Headers.Send.DESTINATION, getQueuePrefix() + getQueueName())
                                                    .addHeader(Stomp.Headers.CONTENT_TYPE, "text/plain")
                                                    .addHeader(Stomp.Headers.CONTENT_LENGTH, "abc")
                                                    .addHeader(Stomp.Headers.RECEIPT_REQUESTED, RandomUtil.randomUUIDString())
                                                    .setBody("hello"));
         assertNotNull(frame, "Server should respond rather than silently ignoring the frame");
         assertEquals(Stomp.Responses.ERROR, frame.getCommand());
         Wait.assertTrue("Server should close connection when content-length header is malformed", () -> !conn.getTransport().isConnected(), 5000, 20);
      } finally {
         safelyDisconnect(conn);
      }
   }

   @TestTemplate
   public void testFrameTypeRestriction() throws Exception {
      // how long to wait for a response the server isn't supposed to send
      final long NO_REPLY_TIMEOUT = 1000;

      setupAcceptor(null, null);
      // Reduce connection TTL for this test since the client doesn't authenticate
      server.getConfiguration().setConnectionTTLOverride(1000);
      StompClientConnection conn = StompClientConnectionFactory.createClientConnection(createStompClientUri(scheme, hostname, port), false);
      conn.getTransport().connect();
      assertTrue(Wait.waitFor(conn.getTransport()::isConnected, 3000));

      // Don't call conn.connect() yet. Try to send a SEND frame without the preceeding CONNECT.
      try {
         String queueName = RandomUtil.randomUUIDString();
         ClientStompFrame frame = conn.sendFrame(conn.createFrame(Stomp.Commands.SEND)
                                                    .addHeader(Stomp.Headers.Send.DESTINATION, queueName)
                                                    .addHeader(Stomp.Headers.RECEIPT_REQUESTED, RandomUtil.randomUUIDString())
                                                    .setBody(RandomUtil.randomAlphaNumericString(5)), NO_REPLY_TIMEOUT);
         assertNull(frame, "Server should not respond to a frame sent before CONNECT");
         assertNull(server.locateQueue(queueName), "Server should not process a frame sent before CONNECT");
      } finally {
         // the connection was never established at the STOMP level so there's nothing to disconnect
         conn.closeTransport();
      }
   }

   @TestTemplate
   public void testInitialLimitDoesNotApplyPostAuth() throws Exception {
      setupAcceptor(INITIAL_LIMIT, DATA_LIMIT);
      StompClientConnection conn = createStompConnection();
      conn.connect();
      // sending a message with a body between initial and data limits should succeed because we connected already
      ClientStompFrame result = send(conn,
                                     getQueuePrefix() + getQueueName(),
                                     "text/plain",
                                     RandomUtil.randomAlphaNumericString((INITIAL_LIMIT + DATA_LIMIT) / 2),
                                     true);
      assertNotNull(result);
      assertEquals(Stomp.Responses.RECEIPT, result.getCommand());
      Wait.assertEquals(1L, () -> server.locateQueue(getQueuePrefix() + getQueueName()).getMessageCount(), 2000, 10);
      assertTrue(conn.isConnected());
      conn.disconnect();
   }

   @TestTemplate
   public void testInvalidFrameSizeConfigIsRejected() throws Exception {
      // zero, negative and anything above the documented ceiling are all invalid for either setting
      int tooBig = TransportConstants.MAX_CONFIGURABLE_STOMP_FRAME_SIZE + 1;
      for (Integer invalid : List.of(0, -1, tooBig)) {
         assertFrameSizeConfigRejected(invalid, null);
         assertFrameSizeConfigRejected(null, invalid);
      }

      // the ceiling itself is valid, and the acceptor still serves connections
      setupAcceptor(null, TransportConstants.MAX_CONFIGURABLE_STOMP_FRAME_SIZE);
      StompClientConnection conn = createStompConnection();
      conn.connect();
      conn.disconnect();
   }

   private void assertFrameSizeConfigRejected(Integer initialLimit, Integer limit) throws Exception {
      // RemotingServiceImpl logs and swallows a failure to create an acceptor rather than letting it
      // propagate, so assert the acceptor doesn't come up and that the reason was reported
      try (AssertionLoggerHandler loggerHandler = new AssertionLoggerHandler(true)) {
         server.getRemotingService().destroyAcceptor(ACCEPTOR_NAME);
         assertNull(server.getRemotingService().createAcceptor(ACCEPTOR_NAME, acceptorUri(initialLimit, limit)),
                    "acceptor should not be created for initial=" + initialLimit + " max=" + limit);
         assertTrue(loggerHandler.findTrace("AMQ339044"), "expected the invalid frame size to be reported");
      }
   }

   private void safelyDisconnect(StompClientConnection conn) {
      try {
         conn.disconnect();
      } catch (Exception ignore) {
      }
   }

   private StompClientConnection createStompConnection() throws Exception {
      return StompClientConnectionFactory.createClientConnection(createStompClientUri(scheme, hostname, port));
   }

   private String acceptorUri(Integer initialLimit, Integer limit) {
      String url = "tcp://127.0.0.1:" + port + "?protocols=STOMP";
      if (initialLimit != null) {
         url += ";stompInitialMaxFrameSize=" + initialLimit;
      }
      if (limit != null) {
         url += ";stompMaxFrameSize=" + limit;
      }
      return url;
   }

   private void setupAcceptor(Integer initialLimit, Integer limit) throws Exception {
      server.getRemotingService().destroyAcceptor(ACCEPTOR_NAME);
      server.getRemotingService().createAcceptor(ACCEPTOR_NAME, acceptorUri(initialLimit, limit)).start();
   }
}
