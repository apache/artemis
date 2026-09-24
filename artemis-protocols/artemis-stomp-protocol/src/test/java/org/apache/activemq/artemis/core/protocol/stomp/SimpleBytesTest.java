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

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class SimpleBytesTest {

   private static final int INITIAL_CAPACITY = 1024;

   @Test
   public void testAppendGrowthIsGeometric() throws Exception {
      final int size = 1024 * 1024;
      final SimpleBytes bytes = new SimpleBytes(size);

      long bytesCopied = 0;
      int capacity = bytes.getCapacity();
      for (int i = 0; i < size; i++) {
         bytes.append((byte) 'x');
         int newCapacity = bytes.getCapacity();
         if (newCapacity != capacity) {
            // each growth step copies everything accumulated so far
            bytesCopied += capacity;
            capacity = newCapacity;
         }
      }

      assertEquals(size, bytes.getString().length());
      assertTrue(bytesCopied <= 4L * size, "growth must be geometric; copied " + bytesCopied + " bytes to accumulate " + size);
   }

   @Test
   public void testAppendDoesNotGrowBeyondMaxCapacity() {
      // deliberately not a power of two, which doubling alone would overshoot
      final int max = 5000;
      final SimpleBytes bytes = new SimpleBytes(max);

      for (int i = 0; i < max; i++) {
         bytes.append((byte) 'x');
      }

      assertEquals(max, bytes.getCapacity());
      assertEquals(max, bytes.getString().length());
   }

   @Test
   public void testResetReleasesOversizedBuffer() {
      final SimpleBytes bytes = new SimpleBytes(1024 * 1024);

      for (int i = 0; i < 64 * 1024; i++) {
         bytes.append((byte) 'x');
      }
      assertTrue(bytes.getCapacity() > INITIAL_CAPACITY);

      bytes.reset();

      assertEquals(INITIAL_CAPACITY, bytes.getCapacity());
      assertEquals("", bytes.getString());
   }

   @Test
   public void testResetRetainsModestlyGrownBuffer() {
      final SimpleBytes bytes = new SimpleBytes(1024 * 1024);

      for (int i = 0; i < INITIAL_CAPACITY + 1; i++) {
         bytes.append((byte) 'x');
      }
      int grown = bytes.getCapacity();
      assertTrue(grown > INITIAL_CAPACITY);

      bytes.reset();

      assertEquals(grown, bytes.getCapacity(), "a buffer this size should be reused rather than reallocated");
   }
}
