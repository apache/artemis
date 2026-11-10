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
package org.apache.activemq.artemis.tests.integration.transports.netty;

import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpRequest;
import io.netty.handler.codec.http.HttpRequestDecoder;
import io.netty.handler.codec.http.HttpResponseEncoder;
import org.apache.activemq.artemis.api.core.TransportConfiguration;
import org.apache.activemq.artemis.core.config.Configuration;
import org.apache.activemq.artemis.core.remoting.impl.netty.NettyAcceptor;
import org.apache.activemq.artemis.core.remoting.impl.netty.TransportConstants;
import org.apache.activemq.artemis.core.server.ActiveMQServer;
import org.apache.activemq.artemis.core.server.ActiveMQServers;
import org.apache.activemq.artemis.tests.util.ActiveMQTestBase;
import org.apache.activemq.artemis.utils.Wait;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static io.netty.handler.codec.http.HttpHeaderNames.UPGRADE;
import static io.netty.handler.codec.http.HttpResponseStatus.SWITCHING_PROTOCOLS;
import static io.netty.handler.codec.http.HttpVersion.HTTP_1_1;
import static org.apache.activemq.artemis.utils.RandomUtil.randomUUIDString;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * An acceptor with {@code httpUpgradeEnabled} never binds a port of its own. The web container owns the socket and
 * hands the already-connected channel over via {@link NettyAcceptor#transfer(Channel)}, which means the handshake
 * handlers are added to a channel that is active already. Netty does not fire {@code channelActive} for handlers added
 * at that point, so the handshake-timeout has to arm itself when it is added instead. Without that, a client that
 * completes the HTTP upgrade and then never speaks a protocol holds the connection open indefinitely.
 */
public class NettyAcceptorTransferHandshakeTimeoutTest extends ActiveMQTestBase {

   private static final Logger logger = LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

   private static final int HANDSHAKE_TIMEOUT = 2;

   private ActiveMQServer server;
   private String acceptorName;

   private NioEventLoopGroup bossGroup;
   private NioEventLoopGroup workerGroup;
   private int webPort;

   @Override
   @BeforeEach
   public void setUp() throws Exception {
      super.setUp();

      // the web container owns the port, so it has to be up before the acceptor that will adopt its connections
      startWebServer();

      Map<String, Object> acceptorParams = new HashMap<>();
      acceptorParams.put(TransportConstants.HTTP_UPGRADE_ENABLED_PROP_NAME, true);
      acceptorParams.put(TransportConstants.HANDSHAKE_TIMEOUT, HANDSHAKE_TIMEOUT);
      acceptorParams.put(TransportConstants.PORT_PROP_NAME, webPort);
      acceptorName = randomUUIDString();

      Configuration conf = createDefaultInVMConfig().addAcceptorConfiguration(new TransportConfiguration(NETTY_ACCEPTOR_FACTORY, acceptorParams, acceptorName));
      server = addServer(ActiveMQServers.newActiveMQServer(conf, false));
      server.start();
   }

   @Override
   @AfterEach
   public void tearDown() throws Exception {
      bossGroup.shutdownGracefully();
      workerGroup.shutdownGracefully();
      super.tearDown();
   }

   @Test
   public void testTransferredConnectionTimesOutWhenHandshakeNeverCompletes() throws Exception {
      try (Socket socket = new Socket("127.0.0.1", webPort)) {
         // a short read timeout keeps the close check below from blocking; it is not a wait in its own right
         socket.setSoTimeout(100);

         socket.getOutputStream().write("GET / HTTP/1.1\r\nHost: localhost\r\nUpgrade: activemq-remoting\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
         socket.getOutputStream().flush();

         // the upgrade response arrives and the channel is transferred to the acceptor, but no protocol handshake
         // ever follows, so the connection must be closed once the deadline expires and not before
         assertFalse(Wait.waitFor(() -> isClosed(socket), 1000, 100), "connection closed before the handshake-timeout could have elapsed");

         Wait.assertTrue("transferred connection was never closed despite completing no protocol handshake", () -> isClosed(socket), 10000, 100);
      }
   }

   private boolean isClosed(Socket socket) {
      try {
         // drains the upgrade response along the way; only end-of-stream means the broker closed the connection
         return socket.getInputStream().read() == -1;
      } catch (SocketTimeoutException e) {
         return false;
      } catch (IOException e) {
         return true;
      }
   }

   private void startWebServer() throws Exception {
      bossGroup = new NioEventLoopGroup();
      workerGroup = new NioEventLoopGroup();

      ServerBootstrap bootstrap = new ServerBootstrap();
      bootstrap.group(bossGroup, workerGroup).channel(NioServerSocketChannel.class).childHandler(new ChannelInitializer<SocketChannel>() {
         @Override
         protected void initChannel(SocketChannel ch) {
            ChannelPipeline p = ch.pipeline();
            p.addLast("decoder", new HttpRequestDecoder());
            p.addLast("encoder", new HttpResponseEncoder());
            p.addLast("http-upgrade-handler", new SimpleChannelInboundHandler<>() {
               @Override
               protected void channelRead0(ChannelHandlerContext ctx, Object msg) {
                  if (msg instanceof HttpRequest request) {
                     FullHttpResponse response = new DefaultFullHttpResponse(HTTP_1_1, SWITCHING_PROTOCOLS);
                     response.headers().set(UPGRADE, request.headers().get(UPGRADE));
                     ctx.writeAndFlush(response);

                     ctx.pipeline().remove("decoder");
                     ctx.pipeline().remove("encoder");
                     ctx.pipeline().remove(this);

                     logger.debug("upgrade response sent, transferring channel to acceptor {}", acceptorName);
                     NettyAcceptor acceptor = (NettyAcceptor) server.getRemotingService().getAcceptor(acceptorName);
                     acceptor.transfer(ctx.channel());
                  }
               }
            });
         }
      });

      Channel channel = bootstrap.bind(0).sync().channel();
      webPort = ((InetSocketAddress) channel.localAddress()).getPort();
   }
}
