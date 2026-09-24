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

import org.apache.activemq.artemis.core.protocol.stomp.v12.StompFrameHandlerV12;
import org.junit.jupiter.api.Test;

import static org.apache.activemq.artemis.core.protocol.stomp.Stomp.Commands;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class StompDecoderBasicsV12Test extends StompDecoderBasicsV11Test {

   @Override
   protected VersionedStompFrameHandler createFrameHandler(StompConnection connection) {
      return new StompFrameHandlerV12(connection, null, null);
   }

   @Test
   @Override
   public void testDecodeHeaderValueValidEscapeSequences() throws Exception {
      // STOMP 1.2 added \r to the allowed escape sequences from 1.1: \n, \c, \\
      // https://stomp.github.io/stomp-specification-1.2.html#Value_Encoding
      StompFrame frame = decodeFrame("SEND\nheader:value\\r\\\\\\n\\c\n\nbody\u0000");
      assertNotNull(frame);
      assertEquals(Commands.SEND, frame.getCommand());
      assertEquals("value\r\\\n:", frame.getHeader("header"));
      assertEquals("body", frame.getBody());
   }

   @Test
   @Override
   public void testDecodeHeaderValueInvalidEscapeSequences() throws Exception {
      // STOMP 1.2 does not allow escape sequences like \t
      // https://stomp.github.io/stomp-specification-1.2.html#Value_Encoding
      assertThrows(ActiveMQStompException.class, () -> decodeFrame("SEND\nheader:value\\x\n\nbody\u0000"));
      assertThrows(ActiveMQStompException.class, () -> decodeFrame("SEND\nheader:value\\t\n\nbody\u0000"));
   }

   @Test
   @Override
   public void testDecodeCRLFLineEndings() throws Exception {
      // STOMP 1.2 allows both LF and CRLF line endings: EOL = [CR] LF
      // https://stomp.github.io/stomp-specification-1.2.html#Augmented_BNF
      StompFrame frame = decodeFrame("SEND\r\ndestination:/queue/test\r\n\r\nbody\u0000");
      assertNotNull(frame);
      assertEquals(Commands.SEND, frame.getCommand());
      assertEquals("/queue/test", frame.getHeader("destination"));
   }

   @Test
   @Override
   public void testDecodeDuplicateHeaders() throws Exception {
      // STOMP 1.2 specifies that the first occurrence of a header is used for duplicates
      // https://stomp.github.io/stomp-specification-1.2.html#Repeated_Header_Entries
      StompFrame frame = decodeFrame("SEND\ndestination:/queue/first\ndestination:/queue/second\n\nbody\u0000");
      assertNotNull(frame);
      assertEquals(Commands.SEND, frame.getCommand());
      assertEquals("/queue/first", frame.getHeader("destination"));
   }
}
