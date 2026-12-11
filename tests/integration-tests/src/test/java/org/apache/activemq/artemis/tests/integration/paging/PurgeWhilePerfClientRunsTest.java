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
package org.apache.activemq.artemis.tests.integration.paging;

import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.lang.invoke.MethodHandles;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Collectors;

import org.apache.activemq.artemis.api.core.QueueConfiguration;
import org.apache.activemq.artemis.api.core.RoutingType;
import org.apache.activemq.artemis.api.core.SimpleString;
import org.apache.activemq.artemis.api.core.TransportConfiguration;
import org.apache.activemq.artemis.api.core.client.ActiveMQClient;
import org.apache.activemq.artemis.api.core.client.ClientConsumer;
import org.apache.activemq.artemis.api.core.client.ClientMessage;
import org.apache.activemq.artemis.api.core.client.ClientSession;
import org.apache.activemq.artemis.api.core.client.ClientSessionFactory;
import org.apache.activemq.artemis.api.core.client.ServerLocator;
import org.apache.activemq.artemis.api.core.management.QueueControl;
import org.apache.activemq.artemis.api.core.management.ResourceNames;
import org.apache.activemq.artemis.cli.commands.ActionContext;
import org.apache.activemq.artemis.cli.commands.messages.perf.PerfClientCommand;
import org.apache.activemq.artemis.cli.commands.messages.perf.PerfCommand;
import org.apache.activemq.artemis.cli.commands.messages.perf.PerfProducerCommand;
import org.apache.activemq.artemis.core.config.Configuration;
import org.apache.activemq.artemis.core.paging.PagingStore;
import org.apache.activemq.artemis.core.paging.cursor.PageSubscriptionCounter;
import org.apache.activemq.artemis.core.server.ActiveMQServer;
import org.apache.activemq.artemis.core.server.NodeManager;
import org.apache.activemq.artemis.core.server.Queue;
import org.apache.activemq.artemis.core.server.ServerProducer;
import org.apache.activemq.artemis.core.server.ServerSession;
import org.apache.activemq.artemis.core.server.impl.AddressInfo;
import org.apache.activemq.artemis.core.settings.impl.AddressFullMessagePolicy;
import org.apache.activemq.artemis.core.settings.impl.AddressSettings;
import org.apache.activemq.artemis.tests.integration.cluster.failover.FailoverTestBase;
import org.apache.activemq.artemis.utils.Wait;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import picocli.CommandLine;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Purges a paged queue through management while the CLI perf client produces to it and consumes from it. The queue
 * counters must never go negative.
 * <p>
 * The purge walks the page subscription with its own iterator, so it can reach paged messages that were already
 * depaged and delivered to a consumer. If both the purge and the consumer acknowledge such a message, the page
 * counter is decremented twice.
 */
public class PurgeWhilePerfClientRunsTest extends FailoverTestBase {

   private static final Logger logger = LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

   private static final int REPETITIONS = 5;

   private static final String QUEUE_NAME = "PURGE_QUEUE";

   private static final SimpleString QUEUE = SimpleString.of(QUEUE_NAME);

   private static final String URL = "tcp://localhost:61616";

   private static final int PREFILL = 10_000;

   private static final int CLIENTS = 4;

   private static final int MAX_SIZE_BYTES = 1024 * 1024;

   private static final int PAGE_SIZE_BYTES = 256 * 1024;

   private static final long SETTLE_QUIET_MILLIS = 1_000;

   private static final long SETTLE_MAX_MILLIS = 60_000;

   /**
    * Surefire only shows the output when the class is done: the counters are also appended here while the test runs.
    */
   private static final Path PROGRESS = Path.of(System.getProperty("purgeTest.progressFile", "target/purge-while-perf-client-progress.log"));

   private static final AtomicInteger RUNS = new AtomicInteger();

   @Override
   @BeforeEach
   public void setUp() throws Exception {
      // each test decides whether a backup replicates the primary
      startBackupServer = false;
      super.setUp();
   }

   @Override
   protected void createConfigs() throws Exception {
      createReplicatedConfigs();
   }

   @Override
   protected TransportConfiguration getAcceptorTransportConfiguration(final boolean primary) {
      return getNettyAcceptorTransportConfiguration(primary);
   }

   @Override
   protected TransportConfiguration getConnectorTransportConfiguration(final boolean primary) {
      return getNettyConnectorTransportConfiguration(primary);
   }

   @Override
   protected ActiveMQServer createInVMFailoverServer(final boolean realFiles,
                                                     final Configuration configuration,
                                                     final NodeManager nodeManager,
                                                     int id) {
      Map<String, AddressSettings> settings = new HashMap<>();
      settings.put(QUEUE_NAME, new AddressSettings().setMaxSizeBytes(MAX_SIZE_BYTES).setPageSizeBytes(PAGE_SIZE_BYTES).setAddressFullMessagePolicy(AddressFullMessagePolicy.PAGE));
      return createInVMFailoverServer(realFiles, configuration, PAGE_SIZE_BYTES, MAX_SIZE_BYTES, settings, nodeManager, id);
   }

   @RepeatedTest(REPETITIONS)
   public void testPurgeWithoutBackup() throws Exception {
      purgeUnderLoad("no-backup");
   }

   @RepeatedTest(REPETITIONS)
   public void testPurgeWithReplicatingBackup() throws Exception {
      backupServer.start();
      waitForBackup();
      Wait.assertTrue(primaryServer.getServer()::isReplicaSync, 10_000, 50);
      purgeUnderLoad("replicated");
      assertTrue(primaryServer.getServer().isReplicaSync(), "the backup should still be in sync");
   }

   private void purgeUnderLoad(String variant) throws Exception {
      String run = variant + "#" + RUNS.incrementAndGet();
      AtomicReference<String> stage = new AtomicReference<>("prefill");
      ActiveMQServer primary = primaryServer.getServer();
      primary.addAddressInfo(new AddressInfo(QUEUE).addRoutingType(RoutingType.ANYCAST));
      Queue queue = primary.createQueue(QueueConfiguration.of(QUEUE).setRoutingType(RoutingType.ANYCAST).setDurable(true));
      PagingStore store = queue.getPagingStore();

      // artemis perf producer --message-count 10000 --persistent
      PerfProducerCommand prefill = new PerfProducerCommand();
      new CommandLine(prefill).parseArgs("--url", URL, "--silent", "--persistent", "--message-count", String.valueOf(PREFILL), "--max-pending", "100", "queue://" + QUEUE_NAME);
      prefill.execute(quietContext());

      Wait.assertEquals((long) PREFILL, queue::getMessageCount, 10_000, 100);
      assertTrue(store.isPaging(), "the address should be paging after the prefill");

      StringBuilder report = new StringBuilder("after prefill: ").append(describe(queue, store));
      AtomicReference<String> negative = new AtomicReference<>();
      AtomicLong lowestPageCounter = new AtomicLong(Long.MAX_VALUE);
      AtomicLong lowestMessageCount = new AtomicLong(Long.MAX_VALUE);
      AtomicBoolean sampling = new AtomicBoolean(true);
      Thread sampler = new Thread(() -> {
         long lastProgress = 0;
         boolean negativeReported = false;
         while (sampling.get()) {
            lowestPageCounter.accumulateAndGet(queue.getPageSubscription().getCounter().getValue(), Math::min);
            lowestMessageCount.accumulateAndGet(queue.getMessageCount(), Math::min);
            checkNegative(queue, store, negative);
            if (!negativeReported && negative.get() != null) {
               negativeReported = true;
               progress(run + " NEGATIVE during " + stage.get() + ": " + negative.get());
            }
            if (System.nanoTime() - lastProgress > TimeUnit.SECONDS.toNanos(1)) {
               lastProgress = System.nanoTime();
               progress(run + " " + stage.get() + ": " + describe(queue, store) + ", lowestPageCounter=" + lowestPageCounter.get() + ", lowestMessageCount=" + lowestMessageCount.get());
            }
            LockSupport.parkNanos(TimeUnit.MICROSECONDS.toNanos(200));
         }
      }, "counter-sampler");
      QueueControl queueControl = (QueueControl) primary.getManagementService().getResource(ResourceNames.QUEUE + QUEUE_NAME);

      // artemis perf client --consumers 4 --producers 4 --threads 4 --persistent
      PerfClientCommand client = new PerfClientCommand();
      new CommandLine(client).parseArgs("--url", URL, "--silent", "--persistent", "--consumers", String.valueOf(CLIENTS), "--producers", String.valueOf(CLIENTS), "--threads", String.valueOf(CLIENTS), "--max-pending", "100", "queue://" + QUEUE_NAME);
      AtomicReference<Throwable> clientFailure = new AtomicReference<>();
      Thread clientThread = new Thread(() -> runCommand(client, clientFailure), "perf-client");

      stage.set("clients starting");
      sampler.start();
      clientThread.start();
      try {
         Wait.assertEquals(CLIENTS, queue::getConsumerCount, 10_000, 10);
         Wait.assertEquals(CLIENTS, () -> producerCount(primary), 10_000, 10);
         // the producers are sending, not only connected
         long added = queue.getMessagesAdded();
         Wait.assertTrue(() -> queue.getMessagesAdded() > added + 100, 10_000, 10);

         stage.set("purge under load");
         report.append("\n before purge: ").append(describe(queue, store));
         int removed = queueControl.removeAllMessages();
         report.append("\n purge removed ").append(removed).append(", right after: ").append(describe(queue, store));
         checkNegative(queue, store, negative);
      } finally {
         stage.set("stopping client");
         stopClient(clientThread);
      }

      List<String> problems = new ArrayList<>();

      boolean clientStopped = !clientThread.isAlive();
      if (!clientStopped) {
         problems.add("the perf client did not stop:\n\tat " + Arrays.stream(clientThread.getStackTrace()).map(String::valueOf).collect(Collectors.joining("\n\tat ")));
      }
      if (clientFailure.get() != null) {
         problems.add("the perf client failed: " + clientFailure.get());
      }
      if (!Wait.waitFor(() -> queue.getConsumerCount() == 0 && producerCount(primary) == 0, 5_000, 10)) {
         problems.add("clients still attached: consumers=" + queue.getConsumerCount() + ", producers=" + producerCount(primary));
      }
      report.append("\n client closed: ").append(describe(queue, store));
      checkNegative(queue, store, negative);

      stage.set("final purge");
      // nothing is connected now: a second purge removes whatever the producers sent after the first one
      int removedAtEnd = queueControl.removeAllMessages();
      report.append("\n final purge removed ").append(removedAtEnd).append(", right after: ").append(describe(queue, store));

      // acks wait for the journal, so the counters keep moving for a while after the purge returns
      stage.set("settling");
      long settleStart = System.nanoTime();
      boolean settled = waitForStableCounters(queue, store);
      long settleMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - settleStart);
      checkNegative(queue, store, negative);
      sampling.set(false);
      sampler.join(TimeUnit.SECONDS.toMillis(10));
      report.append("\n settled=").append(settled).append(" after ").append(settleMillis).append(" ms: ").append(describe(queue, store));
      if (!settled) {
         problems.add("the counters were still changing after " + SETTLE_MAX_MILLIS + " ms");
      }

      if (negative.get() != null) {
         problems.add("a counter went negative, first sample: " + negative.get());
      }
      if (!allZero(queue, store)) {
         problems.add("the counters are not 0 after the final purge: " + describe(queue, store));
      }

      // management reads the same queue through QueueControl
      String management = "messageCount=" + queueControl.getMessageCount() + ", durableMessageCount=" + queueControl.getDurableMessageCount() + ", deliveringCount=" + queueControl.getDeliveringCount() + ", persistentSize=" + queueControl.getPersistentSize();
      report.append("\n management: ").append(management);
      if (queueControl.getMessageCount() != 0 || queueControl.getDurableMessageCount() != 0 || queueControl.getDeliveringCount() != 0 || queueControl.getPersistentSize() != 0) {
         problems.add("management does not report an empty queue: " + management);
      }

      // the counters must agree with what is really left in the queue
      String received = receiveAny();
      report.append("\n receive after the final purge: ").append(received);
      if (received != null) {
         problems.add("the queue is not empty, a consumer received " + received);
      }

      // a counter rebuilt from the page files must agree with the live one
      long liveCounter = queue.getPageSubscription().getCounter().getValue();
      primary.getPagingManager().rebuildCounters(null).get(10, TimeUnit.SECONDS);
      boolean rebuilt = Wait.waitFor(() -> !queue.getPageSubscription().getCounter().isRebuilding(), 10_000, 50);
      long rebuiltCounter = queue.getPageSubscription().getCounter().getValue();
      report.append("\n counter rebuild: live=").append(liveCounter).append(", rebuilt=").append(rebuiltCounter).append(", finished=").append(rebuilt).append(", now: ").append(describe(queue, store));
      if (!rebuilt || rebuiltCounter != liveCounter) {
         problems.add("the rebuilt page counter (" + rebuiltCounter + ", finished=" + rebuilt + ") does not match the live one (" + liveCounter + ")");
      }

      report.append("\n lowest pageCounter=").append(lowestPageCounter.get()).append(", lowest messageCount=").append(lowestMessageCount.get());
      report.append("\n first negative sample: ").append(negative.get());
      logger.debug("{}", report);
      progress(run + " RESULT " + (problems.isEmpty() ? "PASS" : "FAIL: " + String.join(" | ", problems)) + "\n" + report);

      assertTrue(problems.isEmpty(), () -> "problems:\n - " + String.join("\n - ", problems) + "\nreport:\n" + report);
   }

   /**
    * Waits until no counter has changed for {@link #SETTLE_QUIET_MILLIS}, at most {@link #SETTLE_MAX_MILLIS}.
    */
   private static boolean waitForStableCounters(Queue queue, PagingStore store) throws Exception {
      AtomicReference<String> last = new AtomicReference<>(describe(queue, store));
      AtomicLong unchangedSince = new AtomicLong(System.nanoTime());
      return Wait.waitFor(() -> {
         String now = describe(queue, store);
         if (!now.equals(last.get())) {
            last.set(now);
            unchangedSince.set(System.nanoTime());
            return false;
         }
         return System.nanoTime() - unchangedSince.get() >= TimeUnit.MILLISECONDS.toNanos(SETTLE_QUIET_MILLIS);
      }, SETTLE_MAX_MILLIS, 50);
   }

   /**
    * @return the first message a consumer receives from the queue, or {@code null} when it is empty
    */
   private String receiveAny() throws Exception {
      ServerLocator locator = addServerLocator(ActiveMQClient.createServerLocator(URL));
      ClientSessionFactory factory = createSessionFactory(locator);
      try (ClientSession session = addClientSession(factory.createSession())) {
         ClientConsumer consumer = session.createConsumer(QUEUE);
         session.start();
         ClientMessage message = consumer.receive(500);
         return message == null ? null : message.toString();
      }
   }

   private static void progress(String line) {
      try {
         Files.writeString(PROGRESS, LocalTime.now() + " " + line + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
      } catch (IOException e) {
         logger.debug("Could not write to {}", PROGRESS, e);
      }
   }

   private static void checkNegative(Queue queue, PagingStore store, AtomicReference<String> negative) {
      String found = negativeMetrics(queue, store);
      if (found != null) {
         negative.compareAndSet(null, found);
      }
   }

   private static boolean allZero(Queue queue, PagingStore store) {
      PageSubscriptionCounter counter = queue.getPageSubscription().getCounter();
      return queue.getMessageCount() == 0 && queue.getDurableMessageCount() == 0 && queue.getDeliveringCount() == 0 && queue.getPersistentSize() == 0 && counter.getValue() == 0 && counter.getPersistentSize() == 0 && store.getAddressSize() == 0 && store.getAddressElements() == 0;
   }

   /**
    * The client waits for every message it sent, and the purge removed some of them, so it has to be interrupted. Code
    * it runs while it closes may clear the interrupt flag, so keep interrupting until it is gone. A client that is still
    * running after 5 seconds is hanging.
    */
   private static void stopClient(Thread clientThread) throws InterruptedException {
      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
      while (clientThread.isAlive() && System.nanoTime() - deadline < 0) {
         clientThread.interrupt();
         clientThread.join(100);
      }
   }

   private static void runCommand(PerfCommand command, AtomicReference<Throwable> failure) {
      try {
         command.execute(quietContext());
      } catch (Throwable e) {
         if (!Thread.currentThread().isInterrupted()) {
            failure.set(e);
         }
      }
   }

   private static ActionContext quietContext() {
      PrintStream discard = new PrintStream(OutputStream.nullOutputStream());
      return new ActionContext(System.in, discard, discard);
   }

   private static int producerCount(ActiveMQServer server) {
      int count = 0;
      for (ServerSession session : server.getSessions()) {
         for (ServerProducer producer : session.getServerProducers()) {
            if (QUEUE_NAME.equals(producer.getAddress())) {
               count++;
            }
         }
      }
      return count;
   }

   private static String negativeMetrics(Queue queue, PagingStore store) {
      PageSubscriptionCounter counter = queue.getPageSubscription().getCounter();
      long[] values = {queue.getMessageCount(), queue.getDurableMessageCount(), queue.getDeliveringCount(), queue.getPersistentSize(), counter.getValue(), counter.getPersistentSize(), store.getAddressSize(), store.getAddressElements()};
      for (long value : values) {
         if (value < 0) {
            return describe(queue, store);
         }
      }
      return null;
   }

   private static String describe(Queue queue, PagingStore store) {
      PageSubscriptionCounter counter = queue.getPageSubscription().getCounter();
      return "messageCount=" + queue.getMessageCount() +
         ", durableMessageCount=" + queue.getDurableMessageCount() +
         ", deliveringCount=" + queue.getDeliveringCount() +
         ", persistentSize=" + queue.getPersistentSize() +
         ", pageCounter=" + counter.getValue() +
         ", pageCounterSize=" + counter.getPersistentSize() +
         ", pageCounterRebuilding=" + counter.isRebuilding() +
         ", addressSize=" + store.getAddressSize() +
         ", addressElements=" + store.getAddressElements() +
         ", paging=" + store.isPaging();
   }
}
