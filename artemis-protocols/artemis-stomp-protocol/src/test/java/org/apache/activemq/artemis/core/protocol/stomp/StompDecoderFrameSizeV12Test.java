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
import org.mockito.Mockito;

public class StompDecoderFrameSizeV12Test extends StompDecoderFrameSizeTestBase {

   @Override
   protected StompDecoder createDecoder(int maxFrameSize) {
      StompConnection connection = Mockito.mock(StompConnection.class);
      Mockito.when(connection.getMaxFrameSize()).thenReturn(maxFrameSize);
      Mockito.when(connection.getInitialMaxFrameSize()).thenReturn(maxFrameSize);
      Mockito.when(connection.isConnectProcessed()).thenReturn(false);
      StompFrameHandlerV12 handler = new StompFrameHandlerV12(connection, null, null);
      return handler.getDecoder();
   }
}
