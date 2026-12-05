/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.activemq.artemis.core.io.aio;

import org.apache.activemq.artemis.core.io.SequentialFile;
import org.apache.activemq.artemis.tests.extensions.TargetTempDirFactory;
import org.apache.activemq.artemis.utils.Wait;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

public class AIOSequentialFileFactoryTest {

   // Temp folder at ./target/tmp/<TestClassName>/<generated>
   @TempDir(factory = TargetTempDirFactory.class)
   public File temporaryFolder;

   // The factory's buffer size; buffers of exactly this size are eligible for the reuse pool.
   static final int BUF = 4096;

   @Test
   public void testReuse() throws Exception {
      assumeTrue(AIOSequentialFileFactory.isSupported(temporaryFolder), "libaio not supported on " + temporaryFolder);

      // One factory instance for the whole test, as the broker keeps one per journal.
      AIOSequentialFileFactory factory = new AIOSequentialFileFactory(temporaryFolder, BUF, 1_000_000, 10, false);
      boolean failed = false;

      // cycle 1 = first start (e.g. broker boot)
      // cycle 2 = restart of the same factory (e.g. ReplicationEndpoint after initial sync)
      // cycle 3 = another restart, showing the state never recovers without a new JVM
      for (int cycle = 1; cycle <= 3; cycle++) {
         factory.start();
         boolean reused = writeAndCheckReuse(factory, "cycle" + cycle + ".amq");
         failed |= !reused;
         factory.stop();
      }

      assertFalse(failed, "buffer reuse disabled after factory restart");
   }

   /**
    * One journal-style write, then a check that its buffer went back to the pool.
    * Healthy: the next newBuffer() returns the same pooled buffer object.
    * Buggy (stopped=true): bufferDone() frees the buffer, and newBuffer() allocates a new aligned native buffer. In a
    * broker, that is an extra native allocate+free per write.
    */
   static boolean writeAndCheckReuse(AIOSequentialFileFactory factory, String name) throws Exception {
      SequentialFile file = factory.createSequentialFile(name);
      file.open();
      file.fill(1024 * 1024);

      ByteBuffer written = factory.newBuffer(BUF);
      file.writeDirect(written, true);

      // The write's completion callback runs before the buffer is handed back to the pool, so wait briefly for it.
      // With the bug, the pool stays empty and this times out after 2 s.
      Wait.waitFor(() -> factory.getBuffersControl().getReuseBuffersQueue().size() > 0, 2000, 5);

      // Same object => reused from the pool. Different object => freed and re-allocated.
      ByteBuffer next = factory.newBuffer(BUF);
      boolean reused = next == written;
      factory.releaseBuffer(next);
      file.close();
      return reused;
   }
}
