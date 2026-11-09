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
package org.apache.activemq.artemis.core.protocol.openwire;

import java.lang.invoke.MethodHandles;
import java.util.List;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.UnpooledByteBufAllocator;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.ByteToMessageDecoder;
import io.netty.handler.codec.DecoderException;
import org.apache.activemq.artemis.utils.DataConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * This MessageDecoder is based on LengthFieldBasedFrameDecoder.
 *
 * When OpenWire clients send a Large Message (large in the context of size only as openwire does not support message
 * chunk streaming). In that context the server will transfer the huge frame to a Heap Buffer instead of keeping a
 * really large native buffer.
 *
 * There's a test showing this situation under soak-tests named OWLeakTest. The test will send 200MB messages. For
 * every message sent we would have 200MB native buffers not leaving much space for the broker to handle its IO as most
 * of the IO needs to be done with Native Memory.
 */
public class OpenWireFrameParser extends ByteToMessageDecoder {

   public static final String PARSER_NAME = "OpenWireFrameParser";

   private static final Logger logger = LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

   private static final int NOT_SET = -1;

   // We need to be able to allocate a buffer to carry the frame size along with the rest
   // of the frame so we reserved four bytes for that purpose
   static final int MAX_SUPPORTED_OPENWIRE_FRAME_SIZE = Integer.MAX_VALUE - DataConstants.SIZE_INT;

   // All Openwire frames must carry the command type in the byte following the frame size
   static final int MIN_OPENWIRE_COMMAND_SIZE = 1;

   private final int heapOffloadFrameSizeLimit;

   private int maxFrameSize;
   private ByteBuf outBuffer;
   private int bufferSize = NOT_SET;

   public OpenWireFrameParser(int heapOffloadFrameSizeLimit, int maxFrameSize) {
      this.heapOffloadFrameSizeLimit = heapOffloadFrameSizeLimit;
      this.maxFrameSize = Math.min(maxFrameSize, MAX_SUPPORTED_OPENWIRE_FRAME_SIZE);
   }

   /**
    * {@return the active max frame size being applied to incoming Openwire commands}
    */
   public int getMaxFrameSize() {
      return maxFrameSize;
   }

   /**
    * Sets the maximum frame size to use when processing the next incoming openwire frame.
    *
    * @param maxFrameSize
    *    The max frame size to use for handling the next incoming frame
    */
   public void setMaxFrameSize(int maxFrameSize) {
      this.maxFrameSize = maxFrameSize;
   }

   /**
    * {@return the limit on the size of a frame before it is off-loaded to a heap backed buffer}
    */
   public int getHeapOffloadFrameSizeLimit() {
      return heapOffloadFrameSizeLimit;
   }

   @Override
   protected void decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) throws Exception {
      if (ctx.isRemoved()) {
         return;
      }

      if (bufferSize == NOT_SET) {
         if (in.readableBytes() < DataConstants.SIZE_INT) {
            return;
         }

         try {
            bufferSize = validateFrameSize(in.getInt(in.readerIndex()), maxFrameSize);
         } catch (Exception ex) {
            // Consume invalid data to prevent repeated processing before close and prevent any further reads
            // from the bytes to message decoder and also disable channel auto reads to prevent processing any
            // new bytes from the wire.
            in.skipBytes(in.readableBytes());
            ctx.channel().config().setAutoRead(false);
            throw ex;
         }

         if (heapOffloadFrameSizeLimit > 0 && bufferSize > heapOffloadFrameSizeLimit) {
            logger.trace("Creating a heapBuffer sized as {} as it is beyond {} chunk limit", bufferSize, heapOffloadFrameSizeLimit);
            // we will use a heap buffer for large frames.
            // to avoid competing for resources with the broker on native buffers.
            // to save the broker in case users send huge messages in openwire.
            outBuffer = UnpooledByteBufAllocator.DEFAULT.heapBuffer(bufferSize);
         }
      }

      if (outBuffer != null) {
         int missingBytes = bufferSize - outBuffer.writerIndex();
         int bytesToRead = Math.min(missingBytes, in.readableBytes());

         outBuffer.writeBytes(in, bytesToRead);

         if (outBuffer.writerIndex() == bufferSize) {
            out.add(outBuffer);
            outBuffer = null;
            bufferSize = NOT_SET;
         }
      } else if (in.readableBytes() >= bufferSize) {
         out.add(in.retainedSlice(in.readerIndex(), bufferSize));
         in.skipBytes(bufferSize);
         outBuffer = null;
         bufferSize = NOT_SET;
      }
   }

   private static int validateFrameSize(int encodedSize, int frameSizeLimit) {
      if (encodedSize < MIN_OPENWIRE_COMMAND_SIZE) {
         logger.debug("Fail: Openwire frame of size: {} is below the minimum frame size limit: {}", encodedSize, MIN_OPENWIRE_COMMAND_SIZE);
         throw new DecoderException(String.format(
            "Openwire frame size: %d is lower than the minimum allowed value: %d", encodedSize, MIN_OPENWIRE_COMMAND_SIZE));
      }

      if (Integer.compareUnsigned(encodedSize, frameSizeLimit) > 0) {
         logger.debug("Fail: Openwire frame of size: {} is above the maximum frame size limit: {}", encodedSize, frameSizeLimit);
         throw new DecoderException(String.format(
            "Openwire frame size: %d exceeds maximum allowed value: %d", encodedSize, frameSizeLimit));
      }

      return Math.addExact(encodedSize, DataConstants.SIZE_INT);
   }
}
