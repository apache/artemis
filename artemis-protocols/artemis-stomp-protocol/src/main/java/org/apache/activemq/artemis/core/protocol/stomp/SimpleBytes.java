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

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import io.netty.buffer.ByteBufAllocator;

public class SimpleBytes {

   /**
    * Multiple of the initial capacity past which {@link #reset()} releases the backing array instead of retaining it.
    * Retaining moderate growth avoids reallocating for every header, while a single outsized header does not pin
    * memory for the life of the connection.
    */
   private static final int SHRINK_THRESHOLD_MULTIPLE = 16;

   private static final int INITIAL_CAPACITY = 1024;

   private final int maxCapacity;
   private final int shrinkThreshold;

   private byte[] contents;
   private int index;

   /**
    * @param maxCapacity the largest value that can legitimately be accumulated, used to stop growth overshooting
    */
   public SimpleBytes(int maxCapacity) {
      this.maxCapacity = maxCapacity;
      this.shrinkThreshold = INITIAL_CAPACITY * SHRINK_THRESHOLD_MULTIPLE;
      this.contents = new byte[INITIAL_CAPACITY];
      this.index = 0;
   }

   int getCapacity() {
      return contents.length;
   }

   public String getString() {
      if (index == 0) {
         return "";
      }

      return new String(contents, 0, index, StandardCharsets.UTF_8);
   }

   public void reset() {
      index = 0;
      if (contents.length > shrinkThreshold) {
         contents = new byte[INITIAL_CAPACITY];
      }
   }

   public void append(byte b) {
      if (index >= contents.length) {
         int requiredCapacity = Math.addExact(contents.length, 1);
         int maxCapacity = Math.max(requiredCapacity, this.maxCapacity);
         contents = Arrays.copyOf(contents, ByteBufAllocator.DEFAULT.calculateNewCapacity(requiredCapacity, maxCapacity));
      }
      contents[index++] = b;
   }
}
