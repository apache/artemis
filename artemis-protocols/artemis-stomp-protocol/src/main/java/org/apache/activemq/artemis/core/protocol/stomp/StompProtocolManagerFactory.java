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

import java.util.List;
import java.util.Map;

import org.apache.activemq.artemis.api.core.BaseInterceptor;
import org.apache.activemq.artemis.core.remoting.impl.netty.TransportConstants;
import org.apache.activemq.artemis.core.server.ActiveMQServer;
import org.apache.activemq.artemis.spi.core.protocol.AbstractProtocolManagerFactory;
import org.apache.activemq.artemis.spi.core.protocol.ProtocolManager;
import org.apache.activemq.artemis.spi.core.protocol.ProtocolManagerFactory;
import org.apache.activemq.artemis.utils.ConfigurationHelper;
import org.apache.activemq.artemis.utils.uri.BeanSupport;
import org.osgi.service.component.annotations.Component;

import static org.apache.activemq.artemis.core.protocol.stomp.ActiveMQStompProtocolMessageBundle.BUNDLE;

@Component(service = ProtocolManagerFactory.class)
public class StompProtocolManagerFactory extends AbstractProtocolManagerFactory<StompFrameInterceptor> {

   public static final String STOMP_PROTOCOL_NAME = "STOMP";

   private static final String MODULE_NAME = "artemis-stomp-protocol";

   private static final String[] SUPPORTED_PROTOCOLS = {STOMP_PROTOCOL_NAME};

   @Override
   public ProtocolManager createProtocolManager(final ActiveMQServer server,
                                                final Map<String, Object> parameters,
                                                final List<BaseInterceptor> incomingInterceptors,
                                                List<BaseInterceptor> outgoingInterceptors) throws Exception {
      // validated here rather than per-connection so a bad value fails the acceptor at startup
      validateFrameSize(TransportConstants.STOMP_INITIAL_MAX_FRAME_SIZE, TransportConstants.DEFAULT_STOMP_INITIAL_MAX_FRAME_SIZE, parameters);
      validateFrameSize(TransportConstants.STOMP_MAX_FRAME_SIZE, TransportConstants.DEFAULT_STOMP_MAX_FRAME_SIZE, parameters);
      BeanSupport.stripPasswords(parameters);
      return BeanSupport.setData(new StompProtocolManager(this, server, filterInterceptors(incomingInterceptors), filterInterceptors(outgoingInterceptors)), parameters);
   }

   private static void validateFrameSize(String name, int defaultValue, Map<String, Object> parameters) {
      int value = ConfigurationHelper.getIntProperty(name, defaultValue, parameters);
      if (value <= 0 || value > TransportConstants.MAX_CONFIGURABLE_STOMP_FRAME_SIZE) {
         throw BUNDLE.invalidFrameSize(value, name, TransportConstants.MAX_CONFIGURABLE_STOMP_FRAME_SIZE);
      }
   }

   @Override
   public List<StompFrameInterceptor> filterInterceptors(List<BaseInterceptor> interceptors) {
      return internalFilterInterceptors(StompFrameInterceptor.class, interceptors);
   }

   @Override
   public String[] getProtocols() {
      return SUPPORTED_PROTOCOLS;
   }

   @Override
   public String getModuleName() {
      return MODULE_NAME;
   }

}
