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
package org.apache.activemq.artemis.core.protocol.stomp;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.apache.activemq.artemis.api.core.ActiveMQBuffer;
import org.apache.activemq.artemis.api.core.ActiveMQBuffers;
import org.apache.activemq.artemis.core.remoting.impl.netty.TransportConstants;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.apache.activemq.artemis.core.protocol.stomp.Stomp.Commands;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

abstract class StompDecoderBasicsTestBase {

   protected StompDecoder decoder;

   @BeforeEach
   public void setUp() {
      decoder = createDecoder();
      decoder.init();
   }

   protected StompDecoder createDecoder() {
      StompConnection connection = Mockito.mock(StompConnection.class);
      Mockito.when(connection.getMaxFrameSize()).thenReturn(TransportConstants.DEFAULT_STOMP_MAX_FRAME_SIZE);
      Mockito.when(connection.getInitialMaxFrameSize()).thenReturn(TransportConstants.DEFAULT_STOMP_INITIAL_MAX_FRAME_SIZE);
      Mockito.when(connection.isConnectProcessed()).thenReturn(false);
      VersionedStompFrameHandler handler = createFrameHandler(connection);
      return handler.getDecoder();
   }

   protected abstract VersionedStompFrameHandler createFrameHandler(StompConnection connection);

   @Test
   public abstract void testDecodeHeaderValueValidEscapeSequences() throws Exception;

   @Test
   public abstract void testDecodeHeaderValueInvalidEscapeSequences() throws Exception;

   @Test
   public abstract void testDecodeCRLFLineEndings() throws Exception;

   @Test
   public abstract void testDecodeNackCommand() throws Exception;

   @Test
   public abstract void testDecodeDuplicateHeaders() throws Exception;

   @Test
   public void testDecodeSimpleCommand() throws Exception {
      StompFrame frame = decodeFrame("ABORT\n\n\u0000");
      assertNotNull(frame);
      assertEquals(Commands.ABORT, frame.getCommand());
   }

   @Test
   public void testDecodeCommandSplitAcrossReads() throws Exception {
      assertNull(decoder.decode(getBuffer("ABORT")));
      StompFrame frame = decoder.decode(getBuffer("\n\n\u0000"));
      assertNotNull(frame);
      assertEquals(Commands.ABORT, frame.getCommand());
   }

   @Test
   public void testDecodeSingleHeader() throws Exception {
      StompFrame frame = decodeFrame("SEND\ndestination:/queue/test\n\n\u0000");
      assertNotNull(frame);
      assertEquals(Commands.SEND, frame.getCommand());
      assertEquals("/queue/test", frame.getHeader("destination"));
   }

   @Test
   public void testDecodeMultipleHeaders() throws Exception {
      StompFrame frame = decodeFrame("SEND\ndestination:/queue/test\ncontent-type:text/plain\n\nhello\u0000");
      assertNotNull(frame);
      assertEquals(Commands.SEND, frame.getCommand());
      assertEquals("/queue/test", frame.getHeader("destination"));
      assertEquals("text/plain", frame.getHeader("content-type"));
      assertEquals("hello", frame.getBody());
   }

   @Test
   public void testDecodeBodyWithContentLength() throws Exception {
      StompFrame frame = decodeFrame("SEND\ndestination:/queue/test\ncontent-length:5\n\nhello\u0000");
      assertNotNull(frame);
      assertEquals(Commands.SEND, frame.getCommand());
      assertEquals(5, frame.getBodyAsBytes().length);
      assertEquals("hello", frame.getBody());
   }

   @Test
   public void testDecodeBodyWithoutContentLength() throws Exception {
      StompFrame frame = decodeFrame("SEND\ndestination:/queue/test\n\nhello\u0000");
      assertNotNull(frame);
      assertEquals(Commands.SEND, frame.getCommand());
      assertEquals(5, frame.getBodyAsBytes().length);
      assertEquals("hello", frame.getBody());
   }

   @Test
   public void testDecodeBodyWithEmbeddedNUL() throws Exception {
      StompFrame frame = decodeFrame("SEND\ndestination:/queue/test\ncontent-length:6\n\nhel\u0000lo\u0000");
      assertNotNull(frame);
      assertEquals(Commands.SEND, frame.getCommand());
      assertEquals(6, frame.getBodyAsBytes().length);
      assertEquals("hel\u0000lo", frame.getBody());
   }

   @Test
   public void testDecodeBodyArrivesInSplitPackets() throws Exception {
      assertNull(decoder.decode(getBuffer("SEND\ndestination:/queue/test\ncontent-length:9\n\nhel")));
      StompFrame frame = decodeFrame("lo wor\u0000");
      assertNotNull(frame);
      assertEquals(Commands.SEND, frame.getCommand());
      assertEquals("hello wor", frame.getBody());
   }

   @Test
   public void testDecodePipelinedFrames() throws Exception {
      String frame1 = "ABORT\n\n\u0000";
      String frame2 = "DISCONNECT\n\n\u0000";
      List<StompFrame> frames = decodeFrames(frame1 + frame2);

      assertEquals(2, frames.size());
      assertEquals(Commands.ABORT, frames.get(0).getCommand());
      assertEquals(Commands.DISCONNECT, frames.get(1).getCommand());
   }

   @Test
   public void testDecodeIncompleteFrame() throws Exception {
      String frameStr = "SEND\ndestination:/queue/test\n";
      ActiveMQBuffer buffer = getBuffer(frameStr);
      StompFrame frame = decoder.decode(buffer);
      assertEquals(null, frame);
   }

   @Test
   public void testDecodeEmptyBody() throws Exception {
      StompFrame frame = decodeFrame("ABORT\n\n\u0000");
      assertNotNull(frame);
      assertEquals(Commands.ABORT, frame.getCommand());
      assertTrue(frame.getBodyAsBytes() == null || frame.getBodyAsBytes().length == 0);
   }

   @Test
   public void testDecodeSequentialFrames() throws Exception {
      StompFrame decoded1 = decodeFrame("ABORT\n\n\u0000");
      assertNotNull(decoded1);
      assertEquals(Commands.ABORT, decoded1.getCommand());

      decoder = createDecoder();
      decoder.init();

      StompFrame decoded2 = decodeFrame("DISCONNECT\n\n\u0000");
      assertNotNull(decoded2);
      assertEquals(Commands.DISCONNECT, decoded2.getCommand());
   }

   @Test
   public void testDecodeHeadersWithTrailingWhitespace() throws Exception {
      StompFrame frame = decodeFrame("SEND\ndestination:/queue/test \n\n\u0000");
      assertNotNull(frame);
      assertEquals(Commands.SEND, frame.getCommand());
      assertEquals("/queue/test ", frame.getHeader("destination"));
   }

   @Test
   public void testDecodeCommandCaseSensitivityRejected() throws ActiveMQStompException {
      assertThrows(ActiveMQStompException.class, () -> decodeFrame("abort\n\n\u0000"));
   }

   @Test
   public void testDecodeContentLengthWithTrailingData() throws Exception {
      String frame1 = "SEND\ndestination:/queue/test\ncontent-length:5\n\nhello\u0000";
      String frame2 = "ABORT\n\n\u0000";

      List<StompFrame> frames = decodeFrames(frame1 + frame2);
      assertEquals(2, frames.size());
      assertEquals(Commands.SEND, frames.get(0).getCommand());
      assertEquals(5, frames.get(0).getBodyAsBytes().length);
      assertEquals(Commands.ABORT, frames.get(1).getCommand());
   }

   @Test
   public void testDecodeInvalidCommandName() throws ActiveMQStompException {
      assertThrows(ActiveMQStompException.class, () -> decodeFrame("BADCOMMAND\n\n\u0000"));
   }

   @Test
   public void testDecodeConnectCommand() throws Exception {
      StompFrame frame = decodeFrame("CONNECT\naccept-version:1.0,1.1,1.2\nhost:localhost\n\n\u0000");
      assertNotNull(frame);
      assertEquals(Commands.CONNECT, frame.getCommand());
      assertEquals("localhost", frame.getHeader("host"));
   }

   @Test
   public void testDecodeSubscribeCommand() throws Exception {
      StompFrame frame = decodeFrame("SUBSCRIBE\nid:123\ndestination:/queue/test\nack:auto\n\n\u0000");
      assertNotNull(frame);
      assertEquals(Commands.SUBSCRIBE, frame.getCommand());
      assertEquals("123", frame.getHeader("id"));
      assertEquals("/queue/test", frame.getHeader("destination"));
   }

   @Test
   public void testDecodeAckCommand() throws Exception {
      StompFrame frame = decodeFrame("ACK\nid:msg-123\n\n\u0000");
      assertNotNull(frame);
      assertEquals(Commands.ACK, frame.getCommand());
      assertEquals("msg-123", frame.getHeader("id"));
   }

   @Test
   public void testDecodeUnsubscribeCommand() throws Exception {
      StompFrame frame = decodeFrame("UNSUBSCRIBE\nid:sub-123\n\n\u0000");
      assertNotNull(frame);
      assertEquals(Commands.UNSUBSCRIBE, frame.getCommand());
      assertEquals("sub-123", frame.getHeader("id"));
   }

   @Test
   public void testDecodeBeginCommand() throws Exception {
      StompFrame frame = decodeFrame("BEGIN\ntransaction:tx-123\n\n\u0000");
      assertNotNull(frame);
      assertEquals(Commands.BEGIN, frame.getCommand());
      assertEquals("tx-123", frame.getHeader("transaction"));
   }

   @Test
   public void testDecodeCommitCommand() throws Exception {
      StompFrame frame = decodeFrame("COMMIT\ntransaction:tx-123\n\n\u0000");
      assertNotNull(frame);
      assertEquals(Commands.COMMIT, frame.getCommand());
      assertEquals("tx-123", frame.getHeader("transaction"));
   }

   @Test
   public void testDecodeAbortCommand() throws Exception {
      StompFrame frame = decodeFrame("ABORT\ntransaction:tx-123\n\n\u0000");
      assertNotNull(frame);
      assertEquals(Commands.ABORT, frame.getCommand());
      assertEquals("tx-123", frame.getHeader("transaction"));
   }

   @Test
   public void testDecodeStompCommand() throws Exception {
      StompFrame frame = decodeFrame("STOMP\naccept-version:1.0,1.1,1.2\nhost:localhost\n\n\u0000");
      assertNotNull(frame);
      assertEquals(Commands.STOMP, frame.getCommand());
      assertEquals("localhost", frame.getHeader("host"));
   }

   @Test
   public void testDecodeDisconnectCommand() throws Exception {
      StompFrame frame = decodeFrame("DISCONNECT\n\n\u0000");
      assertNotNull(frame);
      assertEquals(Commands.DISCONNECT, frame.getCommand());
      assertNull(frame.getHeader("receipt"));
   }

   @Test
   public void testDecodeDisconnectCommandWithReceipt() throws Exception {
      StompFrame frame = decodeFrame("DISCONNECT\nreceipt:123\n\n\u0000");
      assertNotNull(frame);
      assertEquals(Commands.DISCONNECT, frame.getCommand());
      assertEquals("123", frame.getHeader("receipt"));
   }

   protected ActiveMQBuffer getBuffer(String frame) {
      return ActiveMQBuffers.wrappedBuffer(frame.getBytes(StandardCharsets.US_ASCII));
   }

   protected List<StompFrame> decodeFrames(String frame) throws Exception {
      ActiveMQBuffer buffer = getBuffer(frame);
      List<StompFrame> frames = new ArrayList<>();
      do {
         StompFrame decodedFrame = decoder.decode(buffer);
         if (decodedFrame == null) {
            break;
         }
         frames.add(decodedFrame);
      }
      while (decoder.hasBytes());
      return frames;
   }

   protected StompFrame decodeFrame(String frame) throws Exception {
      List<StompFrame> frames = decodeFrames(frame);
      return frames.isEmpty() ? null : frames.get(0);
   }
}
