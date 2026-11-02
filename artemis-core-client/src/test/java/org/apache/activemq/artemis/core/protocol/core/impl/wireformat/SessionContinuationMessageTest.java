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
package org.apache.activemq.artemis.core.protocol.core.impl.wireformat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.apache.activemq.artemis.api.core.ActiveMQBuffer;
import org.apache.activemq.artemis.api.core.ActiveMQBuffers;
import org.apache.activemq.artemis.utils.DataConstants;
import org.junit.jupiter.api.Test;

public class SessionContinuationMessageTest {

   private static final long CHANNEL_ID = 1L;

   private static final long CONSUMER_ID = 7L;

   /**
    * The body read would run off the end of the buffer and throw anyway, so assert on the message to confirm it was
    * the up-front length check that rejected the input and therefore that no allocation was sized from the bogus
    * value.
    */
   private static void assertRejectedByLengthCheck(IndexOutOfBoundsException e) {
      assertNotNull(e.getMessage(), "expected a message identifying the rejected length");
      assertTrue(e.getMessage().contains("AMQ209005"), "unexpected message: " + e.getMessage());
   }

   /**
    * A well formed packet must still decode, so that the length check cannot start rejecting legitimate messages.
    */
   @Test
   public void testDecodeAcceptsWellFormedBody() {
      byte[] body = new byte[] {1, 2, 3};

      ActiveMQBuffer buffer = ActiveMQBuffers.dynamicBuffer(32);
      buffer.writeLong(CHANNEL_ID);
      buffer.writeInt(body.length);
      buffer.writeBytes(body);
      buffer.writeBoolean(true);
      buffer.writeLong(CONSUMER_ID);

      SessionReceiveContinuationMessage decoded = new SessionReceiveContinuationMessage();
      decoded.decode(buffer);

      assertArrayEquals(body, decoded.getBody());
      assertTrue(decoded.isContinues());
   }

   /**
    * A body length just one byte beyond what the buffer holds must be rejected before the allocation is attempted.
    */
   @Test
   public void testDecodeRejectsBodyLengthOneGreaterThanReadableBytes() {
      byte[] body = new byte[] {1, 2, 3};

      ActiveMQBuffer buffer = ActiveMQBuffers.dynamicBuffer(32);
      buffer.writeLong(CHANNEL_ID);
      final int lengthIndex = buffer.writerIndex();
      // placeholder, overwritten below once the size of the payload that follows is known
      buffer.writeInt(0);
      buffer.writeBytes(body);
      buffer.writeBoolean(true);
      buffer.writeLong(CONSUMER_ID);

      // what the decoder sees as readable once it has consumed the length prefix itself
      final int readableAfterLengthPrefix = buffer.writerIndex() - (lengthIndex + DataConstants.SIZE_INT);
      buffer.setInt(lengthIndex, readableAfterLengthPrefix + 1);

      SessionReceiveContinuationMessage decoded = new SessionReceiveContinuationMessage();
      assertRejectedByLengthCheck(assertThrows(IndexOutOfBoundsException.class, () -> decoded.decode(buffer)));
   }

   /**
    * A corrupt length (e.g. {@link Integer#MAX_VALUE}) must be rejected before the allocation is attempted.
    */
   @Test
   public void testDecodeRejectsBodyLengthLargerThanReadableBytes() {
      ActiveMQBuffer buffer = ActiveMQBuffers.dynamicBuffer(16);
      buffer.writeLong(CHANNEL_ID);
      // bogus body length; no body bytes follow
      buffer.writeInt(Integer.MAX_VALUE);

      SessionReceiveContinuationMessage decoded = new SessionReceiveContinuationMessage();
      assertRejectedByLengthCheck(assertThrows(IndexOutOfBoundsException.class, () -> decoded.decode(buffer)));
   }

   /**
    * A negative length must be rejected rather than reaching the allocation.
    */
   @Test
   public void testDecodeRejectsNegativeBodyLength() {
      ActiveMQBuffer buffer = ActiveMQBuffers.dynamicBuffer(16);
      buffer.writeLong(CHANNEL_ID);
      buffer.writeInt(-1);

      SessionReceiveContinuationMessage decoded = new SessionReceiveContinuationMessage();
      assertRejectedByLengthCheck(assertThrows(IndexOutOfBoundsException.class, () -> decoded.decode(buffer)));
   }
}
