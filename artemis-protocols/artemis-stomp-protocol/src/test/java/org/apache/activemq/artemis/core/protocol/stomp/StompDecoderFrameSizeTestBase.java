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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

abstract class StompDecoderFrameSizeTestBase {

   private static final int MAX_FRAME_SIZE = 1000;
   protected StompDecoder decoder;

   @BeforeEach
   public void setUp() {
      decoder = createDecoder(MAX_FRAME_SIZE);
      decoder.init();
   }

   protected abstract StompDecoder createDecoder(int maxFrameSize);

   @Test
   public void testPipelinedSmallFramesDoNotTriggerFrameTooLarge() throws Exception {
      final int frameCount = 200;
      StringBuilder sb = new StringBuilder();
      for (int i = 0; i < frameCount; i++) {
         sb.append("ABORT\n\n\u0000");
      }
      byte[] bytes = sb.toString().getBytes(StandardCharsets.US_ASCII);
      assertEquals(frameCount * 8, bytes.length);

      ActiveMQBuffer buffer = ActiveMQBuffers.wrappedBuffer(bytes);
      List<StompFrame> frames = new ArrayList<>();
      do {
         StompFrame frame = decoder.decode(buffer);
         if (frame == null) {
            break;
         }
         frames.add(frame);
      }
      while (decoder.hasBytes());

      assertEquals(frameCount, frames.size());
   }

   @Test
   public void testWorkingBufferDoesNotRetainWholePipelinedBatchIndefinitely() throws Exception {
      final int maxFrameSize = 8192;
      final int frameCount = 100_000;
      StringBuilder sb = new StringBuilder();
      for (int i = 0; i < frameCount; i++) {
         sb.append("ABORT\n\n\u0000");
      }
      byte[] bytes = sb.toString().getBytes(StandardCharsets.US_ASCII);
      assertTrue(bytes.length > maxFrameSize * 10);

      decoder = createDecoder(maxFrameSize);
      decoder.init();

      ActiveMQBuffer buffer = ActiveMQBuffers.wrappedBuffer(bytes);
      int decoded = 0;
      do {
         StompFrame frame = decoder.decode(buffer);
         if (frame == null) {
            break;
         }
         decoded++;
      }
      while (decoder.hasBytes());

      assertEquals(frameCount, decoded);
      assertFalse(decoder.hasBytes(), "no leftover bytes should remain after a clean batch");
   }

   @Test
   public void testSingleOversizedFrameWithoutTerminatorStillThrowsFrameTooLarge() {
      StringBuilder sb = new StringBuilder("SEND\n");
      while (sb.length() < MAX_FRAME_SIZE + 500) {
         sb.append('x');
      }
      byte[] bytes = sb.toString().getBytes(StandardCharsets.US_ASCII);

      ActiveMQBuffer buffer = ActiveMQBuffers.wrappedBuffer(bytes);
      try {
         decoder.decode(buffer);
         fail("expected FRAME_TOO_LARGE");
      } catch (ActiveMQStompException e) {
         assertEquals(ActiveMQStompException.FRAME_TOO_LARGE, e.getCode());
      }
   }

   @Test
   public void testHeadersPlusContentLengthTogetherExceedingLimitThrowsFrameTooLarge() {
      String headers = "SEND\ndestination:/queue/someDestination\ncontent-length:950\n\n";
      assertTrue(headers.length() < 100);

      byte[] headerBytes = headers.getBytes(StandardCharsets.US_ASCII);
      byte[] bytes = new byte[headerBytes.length + 950 + 1];
      System.arraycopy(headerBytes, 0, bytes, 0, headerBytes.length);
      java.util.Arrays.fill(bytes, headerBytes.length, bytes.length - 1, (byte) 'x');
      bytes[bytes.length - 1] = 0;
      assertTrue(bytes.length > MAX_FRAME_SIZE);

      ActiveMQBuffer buffer = ActiveMQBuffers.wrappedBuffer(bytes);
      try {
         decoder.decode(buffer);
         fail("expected FRAME_TOO_LARGE");
      } catch (ActiveMQStompException e) {
         assertEquals(ActiveMQStompException.FRAME_TOO_LARGE, e.getCode());
      }
   }

   @Test
   @Timeout(30)
   public void testManyRealisticSendFramesSplitMidFrameAreAllDecoded() throws Exception {
      final int frameCount = 1000;
      final int maxFrameSize = 1024 * 1024;

      StringBuilder sb = new StringBuilder();
      for (int i = 0; i < frameCount; i++) {
         sb.append("SEND\ndestination:/queue/someQueue\n\nHello World!\u0000");
      }
      byte[] all = sb.toString().getBytes(StandardCharsets.US_ASCII);

      decoder = createDecoder(maxFrameSize);
      decoder.init();

      List<StompFrame> frames = new ArrayList<>();
      java.util.Random random = new java.util.Random(42);
      int offset = 0;
      while (offset < all.length) {
         int chunk = Math.min(1 + random.nextInt(137), all.length - offset);
         byte[] bytes = java.util.Arrays.copyOfRange(all, offset, offset + chunk);
         offset += chunk;

         ActiveMQBuffer buffer = ActiveMQBuffers.wrappedBuffer(bytes);
         do {
            StompFrame frame = decoder.decode(buffer);
            if (frame == null) {
               break;
            }
            frames.add(frame);
         }
         while (decoder.hasBytes());

         assertEquals(0, buffer.readableBytes(), "decode() must fully drain the buffer");
      }

      assertEquals(frameCount, frames.size());
   }
}
