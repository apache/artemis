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

import org.apache.activemq.artemis.core.protocol.stomp.v10.StompFrameHandlerV10;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class StompDecoderBasicsV10Test extends StompDecoderBasicsTestBase {

   @Override
   protected VersionedStompFrameHandler createFrameHandler(StompConnection connection) {
      return new StompFrameHandlerV10(connection, null, null);
   }

   @Test
   @Override
   public void testDecodeHeaderValueValidEscapeSequences() throws Exception {
      // V1.0 does not support escape sequences, so any escapes are treated as literal text
      StompFrame frame = decodeFrame("SEND\nheader:value\\\\\\n\\c\n\nbody\u0000");
      assertNotNull(frame);
      assertEquals(Stomp.Commands.SEND, frame.getCommand());
      assertEquals("value\\\\\\n\\c", frame.getHeader("header"));
      assertEquals("body", frame.getBody());
   }

   @Test
   @Override
   public void testDecodeHeaderValueInvalidEscapeSequences() throws Exception {
      // V1.0 does not support escape sequences, so any escapes are treated as literal text
      StompFrame frame = decodeFrame("SEND\nheader:value\\t\n\nbody\u0000");
      assertNotNull(frame);
      assertEquals(Stomp.Commands.SEND, frame.getCommand());
      assertEquals("value\\t", frame.getHeader("header"));
      assertEquals("body", frame.getBody());
   }

   @Test
   @Override
   public void testDecodeCRLFLineEndings() throws Exception {
      // STOMP 1.0 only allows LF line endings, not CRLF
      // https://stomp.github.io/stomp-specification-1.0.html
      assertThrows(ActiveMQStompException.class, () -> decodeFrame("SEND\r\ndestination:/queue/test\r\n\r\nbody\u0000"));
   }

   @Test
   @Override
   public void testDecodeNackCommand() throws Exception {
      // NACK command was introduced in STOMP 1.1, not available in 1.0
      assertThrows(ActiveMQStompException.class, () -> decodeFrame("NACK\nid:msg-123\n\n\u0000"));
   }

   @Test
   @Override
   public void testDecodeDuplicateHeaders() throws Exception {
      // STOMP 1.0 does not specify duplicate header behavior; Artemis uses "last wins"
      StompFrame frame = decodeFrame("SEND\ndestination:/queue/first\ndestination:/queue/second\n\nbody\u0000");
      assertNotNull(frame);
      assertEquals(Stomp.Commands.SEND, frame.getCommand());
      assertEquals("/queue/second", frame.getHeader("destination"));
   }
}
