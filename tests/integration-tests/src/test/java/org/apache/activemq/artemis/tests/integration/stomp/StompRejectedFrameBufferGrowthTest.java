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
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import io.netty.buffer.Unpooled;
import org.apache.activemq.artemis.core.protocol.stomp.Stomp;
import org.apache.activemq.artemis.core.protocol.stomp.StompConnection;
import org.apache.activemq.artemis.core.protocol.stomp.StompDecoder;
import org.apache.activemq.artemis.core.protocol.stomp.StompFrame;
import org.apache.activemq.artemis.core.protocol.stomp.StompFrameInterceptor;
import org.apache.activemq.artemis.spi.core.protocol.RemotingConnection;
import org.apache.activemq.artemis.tests.integration.stomp.util.StompClientConnection;
import org.apache.activemq.artemis.tests.integration.stomp.util.StompClientConnectionFactory;
import org.apache.activemq.artemis.tests.util.Wait;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * When an incoming interceptor rejects a frame, {@code StompProtocolManager.handleBuffer()} returns immediately,
 * leaving any further frames that arrived in the same read sitting in the decoder's accumulation buffer. A client that
 * keeps pipelining therefore adds a whole read's worth of bytes per read while only one frame is consumed, so the
 * accumulation buffer can grow without bound.
 */
public class StompRejectedFrameBufferGrowthTest extends StompTestBase {

   private static final Logger logger = LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

   // a single read is bounded by Netty's AdaptiveRecvByteBufAllocator (64KiB by default), so the
   // accumulation buffer should settle at roughly the frame size limit plus one read
   private static final int ONE_READ = 64 * 1024;

   public StompRejectedFrameBufferGrowthTest() {
      super("tcp+v10.stomp");
   }

   @Override
   public List<String> getIncomingInterceptors() {
      List<String> interceptors = new ArrayList<>();
      interceptors.add(RejectSendInterceptor.class.getName());
      return interceptors;
   }

   @Test
   public void testRejectedPipelinedFramesDoNotGrowDecoderBufferUnbounded() throws Exception {
      StompClientConnection conn = StompClientConnectionFactory.createClientConnection(uri);
      conn.connect(defUser, defPass);

      StompDecoder decoder = getServerSideDecoder();
      int maxFrameSize = getServerSideConnection().getMaxFrameSize();
      // the allocator rounds its growth up to a power of two, so allow for that overshoot - this is
      // still far below the runaway growth being guarded against, which tracks bytes sent 1:1
      int allowed = 2 * (maxFrameSize + ONE_READ);

      // one SEND frame the interceptor will reject; small, so a read holds many of them
      byte[] batch = (Stomp.Commands.SEND + "\ndestination:" + getQueuePrefix() + getQueueName() +
                      "\n\nhello" + '\u0000').repeat(512).getBytes(StandardCharsets.US_ASCII);

      long sent = 0;
      // send comfortably more than the frame size limit in total, so unbounded growth is obvious
      long target = (long) maxFrameSize * 4;
      while (sent < target) {
         conn.getTransport().send(Unpooled.copiedBuffer(batch));
         sent += batch.length;

         // let the broker drain the socket before piling on more
         final long soFar = sent;
         Wait.waitFor(() -> !conn.getTransport().isConnected() ||
                            decoder.accumulationBuffer.length > allowed ||
                            RejectSendInterceptor.rejected.get() > soFar / batch.length, 2000, 10);

         logger.debug("sent={} accumulationBuffer={}", sent, decoder.accumulationBuffer.length);

         // the connection being torn down is an acceptable way to bound the growth
         if (!conn.getTransport().isConnected() || decoder.accumulationBuffer.length > allowed) {
            break;
         }
      }

      logger.debug("sent={} rejected={} accumulationBuffer={} allowed={}",
                   sent, RejectSendInterceptor.rejected.get(), decoder.accumulationBuffer.length, allowed);

      assertTrue(decoder.accumulationBuffer.length <= allowed,
                 "decoder accumulation buffer grew to " + decoder.accumulationBuffer.length +
                 " bytes after " + sent + " bytes of rejected frames (limit " + maxFrameSize +
                 ", allowing " + allowed + ")");
   }

   private StompConnection getServerSideConnection() {
      for (RemotingConnection remotingConnection : server.getRemotingService().getConnections()) {
         if (remotingConnection instanceof StompConnection stompConnection) {
            return stompConnection;
         }
      }
      return null;
   }

   private StompDecoder getServerSideDecoder() throws Exception {
      Wait.assertTrue(() -> getServerSideConnection() != null, 5000, 10);
      StompConnection stompConnection = getServerSideConnection();
      assertNotNull(stompConnection);
      return stompConnection.getStompVersionHandler().getDecoder();
   }

   public static class RejectSendInterceptor implements StompFrameInterceptor {

      static final java.util.concurrent.atomic.AtomicLong rejected = new java.util.concurrent.atomic.AtomicLong();

      @Override
      public boolean intercept(StompFrame stompFrame, RemotingConnection connection) {
         if (Stomp.Commands.SEND.equals(stompFrame.getCommand())) {
            rejected.incrementAndGet();
            return false;
         }
         return true;
      }
   }
}
