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
package org.apache.activemq.artemis.tests.integration.amqp.connect;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * A {@link ScheduledThreadPoolExecutor} that records scheduled tasks whose class name matches a given substring,
 * so that tests can observe and wait on tasks scheduled by broker internals.
 */
final class RecordingScheduledPool extends ScheduledThreadPoolExecutor {

   private static final long serialVersionUID = 1L;

   private record RecordedTask(String taskClassName, CountDownLatch completion) {
   }

   private final String taskClassNameMatch;
   private final BlockingQueue<RecordedTask> recordedTasks = new LinkedBlockingQueue<>();

   RecordingScheduledPool(String taskClassNameMatch) {
      super(4, runnable -> {
         final Thread thread = new Thread(runnable, "recording-scheduled-pool");
         thread.setDaemon(true);
         return thread;
      });
      this.taskClassNameMatch = taskClassNameMatch;
      setRemoveOnCancelPolicy(true);
   }

   @Override
   public ScheduledFuture<?> schedule(Runnable command, long delay, TimeUnit unit) {
      final String taskClassName = command.getClass().getName();
      if (taskClassName.contains(taskClassNameMatch)) {
         final CountDownLatch taskCompleted = new CountDownLatch(1);
         recordedTasks.offer(new RecordedTask(taskClassName, taskCompleted));

         return super.schedule(() -> {
            try {
               command.run();
            } finally {
               taskCompleted.countDown();
            }
         }, delay, unit);
      }

      return super.schedule(command, delay, unit);
   }

   /**
    * Waits for the next matching task to be recorded.
    *
    * @return the recorded task class name, or null if none was scheduled in the timeout.
    */
   String nextRecordedTaskName(long timeout, TimeUnit unit) throws InterruptedException {
      final RecordedTask task = recordedTasks.poll(timeout, unit);
      return task != null ? task.taskClassName() : null;
   }

   /**
    * Waits for the next matching task to be recorded and returns the {@link CountDownLatch} that is
    * tripped once that scheduled task has run.
    *
    * @return the completion latch of the recorded task, or null if none was scheduled in the timeout.
    */
   CountDownLatch nextRecordedTaskCompletion(long timeout, TimeUnit unit) throws InterruptedException {
      final RecordedTask task = recordedTasks.poll(timeout, unit);
      return task != null ? task.completion() : null;
   }

   void drainRecordedTasks() {
      recordedTasks.clear();
   }
}
