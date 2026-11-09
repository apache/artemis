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
package org.apache.activemq.artemis.tests.integration.openwire;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.DataInputStream;
import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import javax.resource.spi.IllegalStateException;

import org.apache.activemq.command.Command;
import org.apache.activemq.command.ExceptionResponse;
import org.apache.activemq.command.Response;
import org.apache.activemq.command.WireFormatInfo;
import org.apache.activemq.openwire.OpenWireFormat;
import org.apache.activemq.openwire.OpenWireFormatFactory;
import org.apache.activemq.transport.netty.NettyTransport;
import org.apache.activemq.transport.netty.NettyTransportFactory;
import org.apache.activemq.transport.netty.NettyTransportListener;
import org.apache.activemq.util.ByteSequence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufInputStream;
import io.netty.buffer.Unpooled;

/**
 * Simple test client for sending intentional Openwire commands into the broker
 * to test responses
 */
public final class OpenwireTestClient implements AutoCloseable {

   private static final Logger LOG = LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

   private final NettyTransportListener listener = new InternalNettyTransportListener();
   private final CountDownLatch remoteClosed = new CountDownLatch(1);
   private final OpenWireFormatFactory wfFactory = new OpenWireFormatFactory();
   {
      wfFactory.setVersion(OpenWireFormat.DEFAULT_WIRE_VERSION);
      wfFactory.setMaxInactivityDuration(30);
      wfFactory.setTightEncodingEnabled(false);
      wfFactory.setCacheEnabled(false);
      wfFactory.setMaxFrameSize(8192);
   }
   private final List<Command> received = new CopyOnWriteArrayList<>();
   private final Map<Integer, CompletableFuture<Response>> requests = new ConcurrentHashMap<>();
   private final OpenWireFormat wf;
   private final CompletableFuture<Response> wireFormatInfoResponse = new CompletableFuture<>();

   private final String host;
   private final int port;

   private NettyTransport tcpClient;
   private Throwable lastError;
   private int commandId = 0;
   private boolean skipWFIOnConnect;

   public OpenwireTestClient(String host, int port) {
      Objects.requireNonNull(host);

      if (port <= 0) {
         throw new IllegalArgumentException("Port value given is out of range.");
      }

      this.host = host;
      this.port = port;
      this.wf = (OpenWireFormat) wfFactory.createWireFormat();
   }

   public Future<Response> connect() throws Exception {
      if (tcpClient != null) {
         throw new IllegalStateException("This client can only be connected once");
      }

      final URI openwireURI = new URI("tcp://" + host + ":" + port);

      tcpClient = NettyTransportFactory.createTransport(openwireURI);
      tcpClient.setTransportListener(listener);
      tcpClient.connect();

      if (!skipWFIOnConnect) {
         send(wf.getPreferedWireFormatInfo());
      }

      return wireFormatInfoResponse;
   }

   public Future<Response> send(Command command) throws Exception {
      command.setCommandId(commandId++);

      final CompletableFuture<Response> pending;

      if (command.isWireFormatInfo()) {
         pending = wireFormatInfoResponse;
      } else if (command.isResponseRequired()) {
         pending = new CompletableFuture<Response>();
         requests.put(command.getCommandId(), pending);
      } else {
         pending = CompletableFuture.completedFuture(null);
      }

      final ByteSequence commandBytes = wf.marshal(command);
      final ByteBuf wrapper = Unpooled.wrappedBuffer(commandBytes.getData(), commandBytes.getOffset(), commandBytes.getLength());

      wrapper.writerIndex(commandBytes.getLength());

      tcpClient.send(wrapper).await();

      return pending;
   }

   public boolean isSkipWireFormatInfoOnConnect() {
      return skipWFIOnConnect;
   }

   public void setSkipWireFormatInfoOnConnect(boolean skipWFIOnConnect) {
      this.skipWFIOnConnect = skipWFIOnConnect;
   }

   public boolean isConnected() {
      return tcpClient.isConnected();
   }

   public void awaitRemoteClose(int timeout, TimeUnit units) throws Exception {
      assertTrue(remoteClosed.await(timeout, units));
   }

   public Throwable getLastError() {
      return lastError;
   }

   public int receivedCount() {
      return received.size();
   }

   public void foreach(Consumer<? super Command> commandConsumer) {
      received.forEach(commandConsumer);
   }

   @Override
   public void close() throws Exception {
      if (tcpClient != null) {
         tcpClient.close();
      }
   }

   private class InternalNettyTransportListener implements NettyTransportListener {

      private final FrameSizeParsingStage frameSizeParser = new FrameSizeParsingStage();
      private final FrameBufferingStage frameBufferingStage = new FrameBufferingStage();
      private final FrameBodyParsingStage frameBodyParsingStage = new FrameBodyParsingStage();

      private FrameParserStage stage = new FrameSizeParsingStage();

      @Override
      public void onData(ByteBuf incoming) {
         LOG.debug("Incoming data packet from server: {}", incoming);

         while (incoming.isReadable()) {
            try {
               stage.parse(incoming);
            } catch (Exception e) {
               LOG.error("Caught error while decoding incoming frame:", e);
               lastError = e;
            }
         }
      }

      @Override
      public void onTransportClosed() {
         LOG.debug("Transport reports connection closed");

         final ExceptionResponse error = new ExceptionResponse(new IOException("Transport closed without response"));

         requests.forEach((k, v) -> {
            v.complete(error);
         });

         remoteClosed.countDown();
      }

      @Override
      public void onTransportError(Throwable cause) {
         LOG.debug("Transport reports error: ", cause);

         lastError = cause;

         final ExceptionResponse error = new ExceptionResponse(cause);

         requests.forEach((k, v) -> {
            v.complete(error);
         });

         remoteClosed.countDown();
      }

      protected void onCommand(Command command) throws IOException {
         if (command.getDataStructureType() == WireFormatInfo.DATA_STRUCTURE_TYPE) {
            wf.renegotiateWireFormat((WireFormatInfo) command);
            wireFormatInfoResponse.complete(null);
         }

         if (command instanceof Response response) {
            final int correlationId = response.getCorrelationId();
            final CompletableFuture<Response> pending = requests.remove(correlationId);

            if (pending != null) {
               pending.complete(response);
            }
         }

         received.add(command);
      }

      private FrameParserStage transitionToFrameSizeParsingStage() {
         return stage = frameSizeParser.reset(0);
      }

      private FrameParserStage transitionToFrameBufferingStage(int length) {
         return stage = frameBufferingStage.reset(length);
      }

      private FrameParserStage initializeFrameUnmarshalStage(int length) {
         return stage = frameBodyParsingStage.reset(length);
      }

      private interface FrameParserStage {

         void parse(ByteBuf input) throws IOException;

         FrameParserStage reset(int length);

      }

      private final class FrameSizeParsingStage implements FrameParserStage {

         private int frameSize;
         private int multiplier = Integer.BYTES;

         @Override
         public void parse(ByteBuf input) throws IOException {
            if (multiplier == Integer.BYTES && input.readableBytes() >= Integer.BYTES) {
               frameSize = input.getInt(input.readerIndex());
               multiplier = 0;
            } else {
               readFrameSizeInChunks(input);
            }

            if (multiplier == 0) {
               int length = frameSize + Integer.BYTES; // Ensure the size prefix is included

               if (input.readableBytes() < length) {
                  transitionToFrameBufferingStage(length);
               } else {
                  initializeFrameUnmarshalStage(length);
               }

               stage.parse(input);
            }
         }

         private void readFrameSizeInChunks(ByteBuf input) {
            while (input.isReadable()) {
               frameSize |= ((input.getByte(input.readerIndex() + (Integer.MAX_VALUE - multiplier--)) & 0xFF) << multiplier * Byte.SIZE);
               if (multiplier == 0) {
                  break;
               }
            }
         }

         @Override
         public FrameSizeParsingStage reset(int frameSize) {
            multiplier = Integer.BYTES;
            this.frameSize = frameSize;
            return this;
         }
      }

      private final class FrameBufferingStage implements FrameParserStage {

         private ByteBuf buffer;
         private int frameBytesRemaining;
         private int frameSize;

         @Override
         public void parse(ByteBuf input) throws IOException {
            if (input.readableBytes() > frameBytesRemaining) {
               buffer.writeBytes(input, frameBytesRemaining);
            } else {
               buffer.writeBytes(input);
            }

            frameBytesRemaining = frameSize - buffer.readableBytes();

            if (frameBytesRemaining == 0) {
               // Now we can consume the buffer frame body.
               initializeFrameUnmarshalStage(buffer.readableBytes());
               try {
                  stage.parse(buffer);
               } finally {
                  buffer = null;
               }
            }
         }

         @Override
         public FrameBufferingStage reset(int length) {
            buffer = Unpooled.buffer(length);
            frameBytesRemaining = length;
            frameSize = length;

            return this;
         }
      }

      private final class FrameBodyParsingStage implements FrameParserStage {

         private int length;

         @Override
         public void parse(ByteBuf input) throws IOException {
            try (ByteBufInputStream bbis = new ByteBufInputStream(input, length);
                 DataInputStream dais = new DataInputStream(bbis)) {

               final Object result = wf.unmarshal(dais);

               if (result instanceof Command command) {
                  onCommand(command);
               } else {
                  throw new IOException("Unknown type returned from Openwire frame parser");
               }
            } catch (Exception e) {
               LOG.error("Failed while decoding command: ", e);
            } finally {
               transitionToFrameSizeParsingStage();
            }
         }

         @Override
         public FrameBodyParsingStage reset(int length) {
            this.length = length;
            return this;
         }
      }
   }
}
