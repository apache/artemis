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

import org.apache.activemq.artemis.core.protocol.stomp.v11.StompFrameHandlerV11;
import org.junit.jupiter.api.Test;

import static org.apache.activemq.artemis.core.protocol.stomp.Stomp.Commands;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class StompDecoderBasicsV11Test extends StompDecoderBasicsV10Test {

   @Override
   protected VersionedStompFrameHandler createFrameHandler(StompConnection connection) {
      return new StompFrameHandlerV11(connection, null, null);
   }

   @Test
   @Override
   public void testDecodeHeaderValueValidEscapeSequences() throws Exception {
      // STOMP 1.1 allow escape sequences: \n, \c, \\
      // https://stomp.github.io/stomp-specification-1.1.html#Value_Encoding
      StompFrame frame = decodeFrame("SEND\nheader:value\\\\\\n\\c\n\nbody\u0000");
      assertNotNull(frame);
      assertEquals(Commands.SEND, frame.getCommand());
      assertEquals("value\\\n:", frame.getHeader("header"));
      assertEquals("body", frame.getBody());
   }

   @Test
   @Override
   public void testDecodeHeaderValueInvalidEscapeSequences() throws Exception {
      assertThrows(ActiveMQStompException.class, () -> decodeFrame("SEND\nheader:value\\x\n\nbody\u0000"));
      assertThrows(ActiveMQStompException.class, () -> decodeFrame("SEND\nheader:value\\t\n\nbody\u0000"));
      assertThrows(ActiveMQStompException.class, () -> decodeFrame("SEND\nheader:value\\r\n\nbody\u0000"));
   }

   @Test
   @Override
   public void testDecodeNackCommand() throws Exception {
      // NACK command was introduced in STOMP 1.1
      // https://stomp.github.io/stomp-specification-1.1.html#NACK
      StompFrame frame = decodeFrame("NACK\nid:msg-123\n\n\u0000");
      assertNotNull(frame);
      assertEquals(Commands.NACK, frame.getCommand());
      assertEquals("msg-123", frame.getHeader("id"));
   }

   @Test
   public void testDecodeLeadingEOLsAreDiscardedAsConsumed() throws Exception {
      // EOLs are legal between frames and 1.1+ clients send them as heart-beats. They have to be dropped as they
      // are consumed; retaining them makes parseCommand() rescan the whole accumulated run on every read, which is
      // quadratic, and they count against the frame size limit even though they belong to no frame.
      for (int i = 0; i < 10_000; i++) {
         assertNull(decoder.decode(getBuffer("\n")));
      }
      assertEquals(0, decoder.writerIndex, "consumed EOLs should not accumulate");

      StompFrame frame = decodeFrame("ABORT\n\n\u0000");
      assertNotNull(frame);
      assertEquals(Commands.ABORT, frame.getCommand());
   }
}
