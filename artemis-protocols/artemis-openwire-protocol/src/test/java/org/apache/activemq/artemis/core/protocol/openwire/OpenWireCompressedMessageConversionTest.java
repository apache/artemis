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

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.util.Random;

import org.apache.activemq.ActiveMQConnection;
import org.apache.activemq.artemis.api.core.Message;
import org.apache.activemq.artemis.core.persistence.CoreMessageObjectPools;
import org.apache.activemq.command.ActiveMQBytesMessage;
import org.apache.activemq.command.ActiveMQMapMessage;
import org.apache.activemq.command.ActiveMQObjectMessage;
import org.apache.activemq.command.ActiveMQStreamMessage;
import org.apache.activemq.command.ActiveMQTextMessage;
import org.apache.activemq.openwire.OpenWireFormat;
import org.apache.activemq.util.MarshallingSupport.ActiveMQUnmarshalEOFException;
import org.apache.activemq.util.MarshallingSupport.MaxInflatedDataSizeExceededException;
import org.apache.activemq.wireformat.WireFormat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import io.netty.handler.codec.DecoderException;

/**
 * Tests for handling of compressed Openwire messages
 */
public class OpenWireCompressedMessageConversionTest {

   private final CoreMessageObjectPools TEST_POOL = new CoreMessageObjectPools();
   private final WireFormat TEST_WIRE_FORMAT = new OpenWireFormat();

   private final Random random = new Random();

   @BeforeEach
   public void beforeEach() {
      random.setSeed(System.currentTimeMillis());
   }

   // Generate random data not likely to compress very well.
   private byte[] generateRandomBytes(int size) {
      final byte[] result = new byte[size];

      random.nextBytes(result);

      return result;
   }

   // Generate random data not likely to compress very well.
   private String generateRandomText(int size) {
      final String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
      final StringBuilder sb = new StringBuilder();

      for (int i = 0; i < size; i++) {
         sb.append(alphabet.charAt(random.nextInt(alphabet.length())));
      }

      return sb.toString();
   }

   @Test
   public void testBytesMessageCompressedUnmarshalExceptionWhenLimited() throws Exception {
      doTestBytesMessageCompressedUnmarshalException(true);
   }

   @Test
   public void testBytesMessageCompressedUnmarshalNoExceptionIfUnlimited() throws Exception {
      doTestBytesMessageCompressedUnmarshalException(false);
   }

   private void doTestBytesMessageCompressedUnmarshalException(boolean limitDataSize) throws Exception {
      ActiveMQConnection connection = Mockito.mock(ActiveMQConnection.class);
      Mockito.when(connection.isUseCompression()).thenReturn(true);

      ActiveMQBytesMessage bytesMessage = new ActiveMQBytesMessage();

      bytesMessage.setConnection(connection);
      bytesMessage.writeBytes(generateRandomBytes(1024));
      bytesMessage.storeContent();

      assertTrue(bytesMessage.isCompressed());

      try {
         final int limit = limitDataSize ? 100 : Integer.MAX_VALUE;

         final Message converted = OpenWireMessageConverter.inbound(bytesMessage, TEST_WIRE_FORMAT, TEST_POOL, limit);

         if (limitDataSize) {
            fail("Should not decode message with compressed body larger than the limit");
         } else {
            assertNotNull(converted);
         }
      } catch (IOException ex) {
         if (limitDataSize) {
            assertTrue(ex.getCause() instanceof MaxInflatedDataSizeExceededException);
         } else {
            fail("Should not throw when body data size limit not imposed.", ex);
         }
      }
   }

   @Test
   public void testTextMessageCompressedUnmarshalExceptionWhenLimited() throws Exception {
      doTestTextMessageCompressedUnmarshalException(true);
   }

   @Test
   public void testTextMessageCompressedUnmarshalNoExceptionIfUnlimited() throws Exception {
      doTestTextMessageCompressedUnmarshalException(false);
   }

   private void doTestTextMessageCompressedUnmarshalException(boolean limitDataSize) throws Exception {
      ActiveMQConnection connection = Mockito.mock(ActiveMQConnection.class);
      Mockito.when(connection.isUseCompression()).thenReturn(true);

      ActiveMQTextMessage textMessage = new ActiveMQTextMessage();

      textMessage.setConnection(connection);
      textMessage.setText(generateRandomText(1024));
      textMessage.storeContent();

      assertTrue(textMessage.isCompressed());

      try {
         final int limit = limitDataSize ? 100 : Integer.MAX_VALUE;

         final Message converted = OpenWireMessageConverter.inbound(textMessage, TEST_WIRE_FORMAT, TEST_POOL, limit);

         if (limitDataSize) {
            fail("Should not decode message with compressed body larger than the limit");
         } else {
            assertNotNull(converted);
         }
      } catch (ActiveMQUnmarshalEOFException ex) {
         if (!limitDataSize) {
            fail("Should not throw when body data size limit not imposed.", ex);
         }
      }
   }

   @Test
   public void testMapMessageCompressedUnmarshalExceptionWhenLimited() throws Exception {
      doTestMapMessageCompressedUnmarshalException(true);
   }

   @Test
   public void testMapMessageCompressedUnmarshalNoExceptionIfUnlimited() throws Exception {
      doTestMapMessageCompressedUnmarshalException(false);
   }

   private void doTestMapMessageCompressedUnmarshalException(boolean limitDataSize) throws Exception {
      ActiveMQConnection connection = Mockito.mock(ActiveMQConnection.class);
      Mockito.when(connection.isUseCompression()).thenReturn(true);

      ActiveMQMapMessage mapyMessage = new ActiveMQMapMessage();

      mapyMessage.setConnection(connection);
      mapyMessage.setString("test", generateRandomText(1024));
      mapyMessage.storeContent();

      assertTrue(mapyMessage.isCompressed());

      try {
         final int limit = limitDataSize ? 100 : Integer.MAX_VALUE;

         final Message converted = OpenWireMessageConverter.inbound(mapyMessage, TEST_WIRE_FORMAT, TEST_POOL, limit);

         if (limitDataSize) {
            fail("Should not decode message with compressed body larger than the limit");
         } else {
            assertNotNull(converted);
         }
      } catch (ActiveMQUnmarshalEOFException ex) {
         if (!limitDataSize) {
            fail("Should not throw when body data size limit not imposed.", ex);
         }
      }
   }

   @Test
   public void testStreamMessageCompressedUnmarshalExceptionWhenLimited() throws Exception {
      doTestStreamMessageCompressedUnmarshalException(true);
   }

   @Test
   public void testStreamMessageCompressedUnmarshalNoExceptionIfUnlimited() throws Exception {
      doTestStreamMessageCompressedUnmarshalException(false);
   }

   private void doTestStreamMessageCompressedUnmarshalException(boolean limitDataSize) throws Exception {
      ActiveMQConnection connection = Mockito.mock(ActiveMQConnection.class);
      Mockito.when(connection.isUseCompression()).thenReturn(true);

      ActiveMQStreamMessage streamMessage = new ActiveMQStreamMessage();

      streamMessage.setConnection(connection);
      streamMessage.writeBytes(generateRandomBytes(1024));
      streamMessage.storeContent();

      assertTrue(streamMessage.isCompressed());

      try {
         final int limit = limitDataSize ? 100 : Integer.MAX_VALUE;


         if (limitDataSize) {
            assertThrows(DecoderException.class, () -> OpenWireMessageConverter.inbound(streamMessage, TEST_WIRE_FORMAT, TEST_POOL, limit));
         } else {
            final Message converted = OpenWireMessageConverter.inbound(streamMessage, TEST_WIRE_FORMAT, TEST_POOL, limit);
            assertNotNull(converted);
         }
      } catch (ActiveMQUnmarshalEOFException ex) {
         if (!limitDataSize) {
            fail("Should not throw when body data size limit not imposed.", ex);
         }
      }
   }

   @Test
   public void testObjectMessageCompressedUnmarshalExceptionWhenLimited() throws Exception {
      doTestObjectMessageCompressedUnmarshalException(true);
   }

   @Test
   public void testObjectMessageCompressedUnmarshalNoExceptionIfUnlimited() throws Exception {
      doTestObjectMessageCompressedUnmarshalException(false);
   }

   private void doTestObjectMessageCompressedUnmarshalException(boolean limitDataSize) throws Exception {
      ActiveMQConnection connection = Mockito.mock(ActiveMQConnection.class);
      Mockito.when(connection.isUseCompression()).thenReturn(true);

      ActiveMQObjectMessage objectMessage = new ActiveMQObjectMessage();

      objectMessage.setConnection(connection);
      objectMessage.setObject(generateRandomText(1024));
      objectMessage.storeContent();

      assertTrue(objectMessage.isCompressed());

      try {
         final int limit = limitDataSize ? 100 : Integer.MAX_VALUE;

         final Message converted = OpenWireMessageConverter.inbound(objectMessage, TEST_WIRE_FORMAT, TEST_POOL, limit);

         if (limitDataSize) {
            fail("Should not decode message with compressed body larger than the limit");
         } else {
            assertNotNull(converted);
         }
      } catch (ActiveMQUnmarshalEOFException ex) {
         if (!limitDataSize) {
            fail("Should not throw when body data size limit not imposed.", ex);
         }
      }
   }
}
