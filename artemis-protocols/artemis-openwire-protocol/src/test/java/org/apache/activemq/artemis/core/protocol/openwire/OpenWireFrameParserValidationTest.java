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
package org.apache.activemq.artemis.core.protocol.openwire;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Random;

import org.junit.jupiter.api.BeforeEach;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.DecoderException;
import org.junit.jupiter.api.Test;

public class OpenWireFrameParserValidationTest {

   private static final int FRAME_HEAP_BUFFER_DISABLED = -1;
   private static final int FRAME_HEAP_BUFFER_LIMIT = 1024;
   private static final int MAX_FRAME_SIZE = 1024 * 1024;

   private final Random random = new Random();

   @BeforeEach
   public void beforeEach() {
      random.setSeed(System.currentTimeMillis());
   }

   @Test
   public void testCreateHandler() {
      OpenWireFrameParser parser = new OpenWireFrameParser(FRAME_HEAP_BUFFER_LIMIT, MAX_FRAME_SIZE);

      assertEquals(MAX_FRAME_SIZE, parser.getMaxFrameSize());
      assertEquals(FRAME_HEAP_BUFFER_LIMIT, parser.getHeapOffloadFrameSizeLimit());
   }

   @Test
   public void testFrameWithinLimitPasses() {
      EmbeddedChannel channel = new EmbeddedChannel(new OpenWireFrameParser(FRAME_HEAP_BUFFER_LIMIT, MAX_FRAME_SIZE));

      ByteBuf frame = Unpooled.buffer();
      frame.writeInt(8);
      frame.writeLong(random.nextLong());

      channel.writeInbound(frame.duplicate());

      // Should get all the bytes from the original "frame"
      ByteBuf out = channel.readInbound();
      assertNotNull(out);
      assertEquals(12, out.readableBytes());

      assertEquals(frame, out);

      out.release();

      channel.close();
   }

   @Test
   public void testFrameIsProceesedAfterEnoughDataArrives() {
      EmbeddedChannel channel = new EmbeddedChannel(new OpenWireFrameParser(FRAME_HEAP_BUFFER_LIMIT, MAX_FRAME_SIZE));

      ByteBuf frame = Unpooled.buffer();
      frame.writeInt(8);
      frame.writeLong(random.nextLong());

      ByteBuf frame1 = Unpooled.buffer(3, 3);
      ByteBuf frame2 = Unpooled.buffer(5, 5);
      ByteBuf frame3 = Unpooled.buffer(4, 4);

      ByteBuf duplicate = frame.duplicate();

      frame1.writeBytes(duplicate, frame1.writableBytes()); // Full frame size
      frame2.writeBytes(duplicate, frame2.writableBytes());
      frame3.writeBytes(duplicate, frame3.writableBytes());

      channel.writeInbound(frame1);

      assertNull(channel.readInbound());

      channel.writeInbound(frame2);

      assertNull(channel.readInbound());

      channel.writeInbound(frame3);

      // Should get all the bytes from the original "frame"
      ByteBuf out = channel.readInbound();
      assertNotNull(out);
      assertEquals(12, out.readableBytes());

      assertEquals(frame, out);

      out.release();

      channel.close();
   }

   @Test
   public void testFrameIsProceesedAfterMoreThanEnoughDataArrives() {
      EmbeddedChannel channel = new EmbeddedChannel(new OpenWireFrameParser(FRAME_HEAP_BUFFER_LIMIT, MAX_FRAME_SIZE));

      ByteBuf frame = Unpooled.buffer();
      frame.writeInt(8);
      frame.writeLong(random.nextLong());

      ByteBuf frame1 = Unpooled.buffer(3, 3);
      ByteBuf frame2 = Unpooled.buffer(9, 9);

      ByteBuf duplicate = frame.duplicate();

      frame1.writeBytes(duplicate, frame1.writableBytes()); // Full frame size
      frame2.writeBytes(duplicate, frame2.writableBytes());

      channel.writeInbound(frame1);

      assertNull(channel.readInbound());

      channel.writeInbound(frame2);
      channel.writeInbound(frame.duplicate()); // Add a second pending frame

      // Should get all the bytes from the original "frame"
      ByteBuf out = channel.readInbound();
      assertNotNull(out);
      assertEquals(12, out.readableBytes());

      assertEquals(frame, out);

      out.release();

      channel.close();
   }

   @Test
   public void testMaxFrameSizeAppliedAfterUpdated() {
      OpenWireFrameParser parser = new OpenWireFrameParser(FRAME_HEAP_BUFFER_LIMIT, 100);
      EmbeddedChannel channel = new EmbeddedChannel(parser);

      assertEquals(100, parser.getMaxFrameSize());

      ByteBuf frame = Unpooled.buffer();
      frame.writeInt(1);
      frame.writeByte(3); // Connection Info

      channel.writeInbound(frame);

      ByteBuf out = channel.readInbound();
      assertNotNull(out);
      assertEquals(5, out.readableBytes());

      parser.setMaxFrameSize(200);

      assertEquals(200, parser.getMaxFrameSize());

      final byte[] remainder = new byte[201];
      random.nextBytes(remainder);

      ByteBuf largeFrame = Unpooled.buffer();
      largeFrame.writeInt(201);
      largeFrame.writeBytes(remainder);

      assertThrows(DecoderException.class, () -> channel.writeInbound(largeFrame));

      channel.close();
   }

   @Test
   public void testDeclaredSizeBeyondMaxFrameSizeIsRejectedBeforeAllocation() {
      EmbeddedChannel channel = new EmbeddedChannel(new OpenWireFrameParser(FRAME_HEAP_BUFFER_DISABLED, MAX_FRAME_SIZE));

      ByteBuf frame = Unpooled.buffer();
      frame.writeInt(Integer.MAX_VALUE / 2);
      frame.writeByte(1);

      assertThrows(DecoderException.class, () -> channel.writeInbound(frame));

      channel.close();
   }

   @Test
   public void testNegativeDeclaredSizeIsRejected() {
      EmbeddedChannel channel = new EmbeddedChannel(new OpenWireFrameParser(FRAME_HEAP_BUFFER_DISABLED, MAX_FRAME_SIZE));

      ByteBuf frame = Unpooled.buffer();
      frame.writeInt(-1);
      frame.writeByte(1);

      assertThrows(DecoderException.class, () -> channel.writeInbound(frame));

      channel.close();
   }

   @Test
   public void testZeroDeclaredSizeIsRejected() {
      EmbeddedChannel channel = new EmbeddedChannel(new OpenWireFrameParser(FRAME_HEAP_BUFFER_DISABLED, MAX_FRAME_SIZE));

      ByteBuf frame = Unpooled.buffer();
      frame.writeInt(0); // Minimum size is one byte
      frame.writeByte(1);

      assertThrows(DecoderException.class, () -> channel.writeInbound(frame));

      channel.close();
   }

   @Test
   public void testFrameExceedsMaximumSizeThatHeapBufferChunkCanContain() {
      EmbeddedChannel channel = new EmbeddedChannel(new OpenWireFrameParser(FRAME_HEAP_BUFFER_DISABLED, Integer.MAX_VALUE));

      // Integer.MAX_VALUE + SIZE_INT overflows to a negative bufferSize
      ByteBuf frame = Unpooled.buffer();
      frame.writeInt(Integer.MAX_VALUE);
      frame.writeInt(0);

      assertThrows(DecoderException.class, () -> channel.writeInbound(frame));

      channel.close();
   }

   @Test
   public void testFrameBufferedOffHeapAwaitsFullFrame() {
      final int FRAME_BUFFERING_LIMIT = 12;

      EmbeddedChannel channel = new EmbeddedChannel(new OpenWireFrameParser(FRAME_BUFFERING_LIMIT, MAX_FRAME_SIZE));

      final byte[] remainder = new byte[56];
      random.nextBytes(remainder);

      ByteBuf frame = Unpooled.buffer();
      frame.writeInt(64);
      frame.writeLong(random.nextLong());
      frame.writeBytes(remainder);

      ByteBuf frame1 = Unpooled.buffer(12, 12);
      ByteBuf frame2 = Unpooled.buffer(56, 56);

      ByteBuf duplicate = frame.duplicate();

      frame1.writeBytes(duplicate, frame1.writableBytes()); // Full frame size
      frame2.writeBytes(duplicate, frame2.writableBytes());

      channel.writeInbound(frame1);

      assertNull(channel.readInbound());

      channel.writeInbound(frame2);

      // Should get all the bytes from the original "frame"
      ByteBuf out = channel.readInbound();
      assertNotNull(out);
      assertEquals(68, out.readableBytes());

      assertEquals(frame, out);

      out.release();

      channel.close();
   }

}