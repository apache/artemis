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
package org.apache.activemq.artemis.tests.integration.replication;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.lang.invoke.MethodHandles;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.apache.activemq.artemis.api.core.Interceptor;
import org.apache.activemq.artemis.api.core.Message;
import org.apache.activemq.artemis.api.core.QueueConfiguration;
import org.apache.activemq.artemis.api.core.RoutingType;
import org.apache.activemq.artemis.api.core.client.ClientProducer;
import org.apache.activemq.artemis.api.core.client.ClientSession;
import org.apache.activemq.artemis.api.core.client.ClientSessionFactory;
import org.apache.activemq.artemis.api.core.client.ServerLocator;
import org.apache.activemq.artemis.core.config.ClusterConnectionConfiguration;
import org.apache.activemq.artemis.core.config.Configuration;
import org.apache.activemq.artemis.core.config.HAPolicyConfiguration;
import org.apache.activemq.artemis.core.config.ha.DistributedLockManagerConfiguration;
import org.apache.activemq.artemis.core.config.ha.ReplicationBackupPolicyConfiguration;
import org.apache.activemq.artemis.core.config.ha.ReplicationPrimaryPolicyConfiguration;
import org.apache.activemq.artemis.core.config.impl.ConfigurationImpl;
import org.apache.activemq.artemis.core.postoffice.RoutingStatus;
import org.apache.activemq.artemis.core.protocol.core.impl.PacketImpl;
import org.apache.activemq.artemis.core.protocol.core.impl.wireformat.ReplicationResponseMessageV2;
import org.apache.activemq.artemis.core.server.ActiveMQServer;
import org.apache.activemq.artemis.core.server.ActiveMQServers;
import org.apache.activemq.artemis.core.server.JournalType;
import org.apache.activemq.artemis.core.server.ServerSession;
import org.apache.activemq.artemis.core.server.plugin.ActiveMQServerMessagePlugin;
import org.apache.activemq.artemis.core.transaction.Transaction;
import org.apache.activemq.artemis.lockmanager.DistributedLock;
import org.apache.activemq.artemis.lockmanager.DistributedLockManager;
import org.apache.activemq.artemis.lockmanager.MutableLong;
import org.apache.activemq.artemis.lockmanager.UnavailableStateException;
import org.apache.activemq.artemis.lockmanager.file.FileBasedLockManager;
import org.apache.activemq.artemis.logs.AssertionLoggerHandler;
import org.apache.activemq.artemis.tests.util.ActiveMQTestBase;
import org.apache.activemq.artemis.utils.Wait;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A primary using a lock manager must not acknowledge a durable write that the lost replica did not confirm until it
 * has advanced the coordinated activation sequence: until then the replica may have taken over, and a write
 * acknowledged by the primary alone would be lost.
 */
public class LockManagerReplicaLossTest extends ActiveMQTestBase {

   private static final Logger logger = LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

   private static final String QUEUE = "replicaLoss";

   private static final long ACK_HELD_PROBE_MILLIS = 1000;

   private static final long FINAL_SYNCHRONIZATION_TIMEOUT_MILLIS = 60_000;

   private static final long PROMPT_STOP_MILLIS = 30_000;

   private static final long SHORT_FINAL_SYNCHRONIZATION_TIMEOUT_MILLIS = 5_000;

   private ReplicationPrimaryPolicyConfiguration primaryPolicy;
   private ActiveMQServer primary;
   private ActiveMQServer backup;
   private ExecutorService senders;
   private final AtomicInteger sendsRouted = new AtomicInteger();
   private final AtomicInteger replicationResponsesDropped = new AtomicInteger();
   private final AtomicInteger synchronizationAcknowledgementsDropped = new AtomicInteger();
   private volatile boolean dropReplicationResponses;
   private volatile boolean dropSynchronizationAcknowledgement;

   @BeforeEach
   @Override
   public void setUp() throws Exception {
      super.setUp();
      ControlledLockManager.reset();
      senders = Executors.newCachedThreadPool();

      final File locks = new File(temporaryFolder, "locks");
      assertTrue(locks.mkdirs());
      final Map<String, String> lockProperties = Map.of("locks-folder", locks.toString());

      primaryPolicy = ReplicationPrimaryPolicyConfiguration.withDefault();
      primaryPolicy.setDistributedManagerConfiguration(new DistributedLockManagerConfiguration(ControlledLockManager.class.getName(), lockProperties));
      // far beyond the time a primary may take to stop once its lock check answered
      primaryPolicy.setInitialReplicationSyncTimeout(FINAL_SYNCHRONIZATION_TIMEOUT_MILLIS);
      final ReplicationBackupPolicyConfiguration backupPolicy = ReplicationBackupPolicyConfiguration.withDefault();
      backupPolicy.setDistributedManagerConfiguration(new DistributedLockManagerConfiguration(FileBasedLockManager.class.getName(), lockProperties));
      backupPolicy.setClusterName("cluster");

      primary = addServer(ActiveMQServers.newActiveMQServer(createConfiguration("primary", 61616, "backup", 61617, primaryPolicy)));
      primary.setIdentity("PRIMARY");
      backup = addServer(ActiveMQServers.newActiveMQServer(createConfiguration("backup", 61617, "primary", 61616, backupPolicy)));
      backup.setIdentity("BACKUP");
   }

   @AfterEach
   @Override
   public void tearDown() throws Exception {
      // never leave the primary's activation sequence check blocked while the servers stop
      ControlledLockManager.reset();
      senders.shutdownNow();
      super.tearDown();
   }

   @Test
   public void testSendIsNotAcknowledgedWhenPrimaryLostItsLockAfterReplicaLoss() throws Exception {
      final long sequence = startReplicatedPair();
      try (ClientSessionFactory factory = createSessionFactory(createPrimaryLocator());
           ClientSession pendingOnReplica = factory.createSession();
           ClientSession afterReplicaLoss = factory.createSession()) {

         final Future<Long> pendingSend = holdReplicationAndSendPendingOnReplica(pendingOnReplica);
         final Future<Long> lateSend = loseReplicaAndSend(afterReplicaLoss);

         assertFalse(Wait.waitFor(() -> pendingSend.isDone() || lateSend.isDone(), ACK_HELD_PROBE_MILLIS, 10),
                     "a durable send was acknowledged before the activation sequence check answered");

         // a backup took over meanwhile: the primary lock is no longer held
         ControlledLockManager.answerCheck(false);

         Wait.assertTrue(() -> primary.getState() == ActiveMQServer.SERVER_STATE.STOPPED, 30_000, 10);
         assertSendFailed(pendingSend);
         assertSendFailed(lateSend);
         assertEquals(sequence, ControlledLockManager.committedSequence(), "the coordinated activation sequence must not change");
      }
   }

   @Test
   public void testSendIsAcknowledgedAfterActivationSequenceAdvancedOnReplicaLoss() throws Exception {
      final long sequence = startReplicatedPair();
      try (ClientSessionFactory factory = createSessionFactory(createPrimaryLocator());
           ClientSession pendingOnReplica = factory.createSession();
           ClientSession afterReplicaLoss = factory.createSession()) {

         final Future<Long> pendingSend = holdReplicationAndSendPendingOnReplica(pendingOnReplica);
         final Future<Long> lateSend = loseReplicaAndSend(afterReplicaLoss);

         assertFalse(Wait.waitFor(() -> pendingSend.isDone() || lateSend.isDone(), ACK_HELD_PROBE_MILLIS, 10),
                     "a durable send was acknowledged before the activation sequence check answered");

         // ordinary replica loss: the primary still holds its lock
         ControlledLockManager.answerCheck(true);

         assertEquals(sequence + 1, pendingSend.get(30, TimeUnit.SECONDS), "acknowledged before the coordinated activation sequence advanced");
         assertEquals(sequence + 1, lateSend.get(30, TimeUnit.SECONDS), "acknowledged before the coordinated activation sequence advanced");
         assertEquals(sequence + 1, primary.getNodeManager().getNodeActivationSequence());

         // the primary keeps serving, unreplicated
         assertTrue(primary.isActive());
         assertEquals(sequence + 1, sendDurable(afterReplicaLoss));
         Wait.assertEquals(3L, () -> primary.locateQueue(QUEUE).getMessageCount(), 30_000);
      }
   }

   @Test
   public void testPrimaryLosingItsLockDuringFinalSynchronizationStopsWithoutAcknowledging() throws Exception {
      final long sequence = startPrimary();
      try (ClientSessionFactory factory = createSessionFactory(createPrimaryLocator());
           ClientSession session = factory.createSession()) {

         startBackupWithoutFinalSynchronizationAcknowledgement();
         final Future<Long> send = senders.submit(() -> sendDurable(session));
         loseReplica();
         awaitSendReachedServerAfterFinalSynchronization();

         assertFalse(Wait.waitFor(send::isDone, ACK_HELD_PROBE_MILLIS, 10),
                     "a durable send was acknowledged before the activation sequence check answered");

         // the replica applied the final synchronization and took over meanwhile
         ControlledLockManager.answerCheck(false);

         // without waiting for the final synchronization to time out
         Wait.assertTrue(() -> primary.getState() == ActiveMQServer.SERVER_STATE.STOPPED, PROMPT_STOP_MILLIS, 10);
         assertSendFailed(send);
         assertEquals(sequence, ControlledLockManager.committedSequence(), "the coordinated activation sequence must not change");
      }
   }

   @Test
   public void testFinalSynchronizationIsReleasedAfterActivationSequenceAdvancedOnReplicaLoss() throws Exception {
      final long sequence = startPrimary();
      try (ClientSessionFactory factory = createSessionFactory(createPrimaryLocator());
           ClientSession session = factory.createSession()) {

         startBackupWithoutFinalSynchronizationAcknowledgement();
         final Future<Long> send = senders.submit(() -> sendDurable(session));
         loseReplica();
         awaitSendReachedServerAfterFinalSynchronization();

         assertFalse(Wait.waitFor(send::isDone, ACK_HELD_PROBE_MILLIS, 10),
                     "a durable send was acknowledged before the activation sequence check answered");

         ControlledLockManager.answerCheck(true);

         // without waiting for the final synchronization to time out
         assertEquals(sequence + 1, send.get(PROMPT_STOP_MILLIS, TimeUnit.MILLISECONDS), "acknowledged before the coordinated activation sequence advanced");
         assertTrue(primary.isActive());
         assertEquals(sequence + 1, sendDurable(session));
      }
   }

   @Test
   public void testFinalSynchronizationTimeoutIsHandledAsReplicaLoss() throws Exception {
      primaryPolicy.setInitialReplicationSyncTimeout(SHORT_FINAL_SYNCHRONIZATION_TIMEOUT_MILLIS);
      final long sequence = startPrimary();
      try (AssertionLoggerHandler loggerHandler = new AssertionLoggerHandler(true);
           ClientSessionFactory factory = createSessionFactory(createPrimaryLocator());
           ClientSession session = factory.createSession()) {

         // the backup stays connected: only the timeout can end the final synchronization
         ControlledLockManager.holdNextCheck();
         startBackupWithoutFinalSynchronizationAcknowledgement();
         final Future<Long> send = senders.submit(() -> sendDurable(session));
         assertTrue(ControlledLockManager.awaitCheck(30, TimeUnit.SECONDS), "the primary did not check its lock after the final synchronization timed out");
         assertTrue(loggerHandler.findTrace("AMQ229114"), "the final synchronization timeout was not reported");
         awaitSendReachedServerAfterFinalSynchronization();

         assertFalse(Wait.waitFor(send::isDone, ACK_HELD_PROBE_MILLIS, 10),
                     "a durable send was acknowledged before the activation sequence check answered");

         // primary.isReplicaSync() waits for the activation sequence check: it is asserted after the answer
         // the dropped backup is in sync and waits for the primary's lock: stopping it now would wait for that too
         ControlledLockManager.answerCheck(true);

         assertEquals(sequence + 1, send.get(PROMPT_STOP_MILLIS, TimeUnit.MILLISECONDS), "acknowledged before the coordinated activation sequence advanced");
         assertTrue(primary.isActive());
         assertFalse(primary.isReplicaSync());
      }
   }

   /**
    * The final synchronization holds the storage until it ends: once the replica loss ended it, the send reaches the
    * server and only the acknowledgement is held.
    */
   private void awaitSendReachedServerAfterFinalSynchronization() throws Exception {
      Wait.assertEquals(1, sendsRouted::get, 30_000, 10);
   }

   private long startReplicatedPair() throws Exception {
      final long sequence = startPrimary();
      backup.start();
      Wait.assertTrue(primary::isReplicaSync, 30_000, 10);
      Wait.assertTrue(backup::isReplicaSync, 30_000, 10);
      return sequence;
   }

   /**
    * Starts the backup so that it applies the final synchronization, while its acknowledgement never reaches the
    * primary.
    */
   private void startBackupWithoutFinalSynchronizationAcknowledgement() throws Exception {
      dropSynchronizationAcknowledgement = true;
      backup.start();
      Wait.assertTrue(backup::isReplicaSync, 30_000, 10);
      Wait.assertTrue(() -> synchronizationAcknowledgementsDropped.get() > 0, 30_000, 10);
      assertFalse(primary.isReplicaSync());
   }

   private void loseReplica() throws Exception {
      ControlledLockManager.holdNextCheck();
      backup.stop();
      assertTrue(ControlledLockManager.awaitCheck(30, TimeUnit.SECONDS), "the primary did not check its lock after the replica loss");
   }

   private long startPrimary() throws Exception {
      primary.start();
      Wait.assertTrue(primary::isActive, 30_000, 10);
      primary.createQueue(QueueConfiguration.of(QUEUE).setRoutingType(RoutingType.ANYCAST).setDurable(true));
      primary.registerBrokerPlugin(new ActiveMQServerMessagePlugin() {
         @Override
         public void afterSend(ServerSession session, Transaction tx, Message message, boolean direct,
                               boolean noAutoCreateQueue, RoutingStatus result) {
            sendsRouted.incrementAndGet();
         }
      });
      // registered before the backup connects so that it applies to the replication connection too
      primary.getRemotingService().addIncomingInterceptor((Interceptor) (packet, connection) -> {
         if (dropReplicationResponses && (packet.getType() == PacketImpl.REPLICATION_RESPONSE || packet.getType() == PacketImpl.REPLICATION_RESPONSE_V2)) {
            replicationResponsesDropped.incrementAndGet();
            return false;
         }
         if (dropSynchronizationAcknowledgement && packet instanceof ReplicationResponseMessageV2 response && response.isSynchronizationIsFinishedAcknowledgement()) {
            synchronizationAcknowledgementsDropped.incrementAndGet();
            return false;
         }
         return true;
      });

      final long sequence = primary.getNodeManager().getNodeActivationSequence();
      assertEquals(sequence, ControlledLockManager.committedSequence());
      return sequence;
   }

   /**
    * Sends a durable message that the replica receives but never confirms.
    */
   private Future<Long> holdReplicationAndSendPendingOnReplica(ClientSession session) throws Exception {
      dropReplicationResponses = true;
      final Future<Long> send = senders.submit(() -> sendDurable(session));
      Wait.assertEquals(1, sendsRouted::get, 30_000, 10);
      // the replica received the send: only its confirmation is missing
      Wait.assertTrue(() -> replicationResponsesDropped.get() > 0, 30_000, 10);
      assertFalse(send.isDone(), "a durable send was acknowledged without the replica confirmation");
      return send;
   }

   /**
    * Drops the replica while the activation sequence check is held, then sends another durable message.
    */
   private Future<Long> loseReplicaAndSend(ClientSession session) throws Exception {
      loseReplica();
      final Future<Long> send = senders.submit(() -> sendDurable(session));
      Wait.assertEquals(2, sendsRouted::get, 30_000, 10);
      return send;
   }

   /**
    * {@return the coordinated activation sequence committed when the send was acknowledged}
    */
   private static long sendDurable(ClientSession session) throws Exception {
      try (ClientProducer producer = session.createProducer(QUEUE)) {
         producer.send(session.createMessage(true));
      }
      return ControlledLockManager.committedSequence();
   }

   private static void assertSendFailed(Future<Long> send) throws Exception {
      final ExecutionException failure = assertThrows(ExecutionException.class, () -> send.get(30, TimeUnit.SECONDS),
                                                      "a durable send was acknowledged by a primary that lost its lock");
      logger.debug("send failed as expected", failure);
   }

   private ServerLocator createPrimaryLocator() {
      return createNettyNonHALocator().setReconnectAttempts(0).setBlockOnDurableSend(true);
   }

   private Configuration createConfiguration(String name,
                                             int port,
                                             String peerName,
                                             int peerPort,
                                             HAPolicyConfiguration haPolicy) throws Exception {
      final File brokerDir = new File(temporaryFolder, name);
      assertTrue(brokerDir.mkdirs());
      final Configuration conf = new ConfigurationImpl();
      conf.setName("localhost::" + name);
      conf.setBrokerInstance(brokerDir);
      conf.addAcceptorConfiguration(name, "tcp://localhost:" + port);
      conf.addConnectorConfiguration(name, "tcp://localhost:" + port);
      conf.addConnectorConfiguration(peerName, "tcp://localhost:" + peerPort);
      conf.setClusterUser("mycluster");
      conf.setClusterPassword("mypassword");
      conf.setHAPolicyConfiguration(haPolicy);
      final ClusterConnectionConfiguration clusterConnection = new ClusterConnectionConfiguration();
      clusterConnection.setStaticConnectors(new ArrayList<>()).getStaticConnectors().add(peerName);
      clusterConnection.setName("cluster");
      clusterConnection.setConnectorName(name);
      conf.addClusterConfiguration(clusterConnection);
      conf.setSecurityEnabled(false).setJMXManagementEnabled(false).setJournalType(JournalType.MAPPED).setJournalFileSize(1024 * 512);
      return conf;
   }

   /**
    * A file based lock manager that lets the test hold the primary's lock check and decide its answer, and that
    * records the last committed coordinated activation sequence.
    */
   public static final class ControlledLockManager implements DistributedLockManager {

      private static volatile CompletableFuture<Boolean> heldCheckAnswer;
      private static volatile CountDownLatch checkEntered = new CountDownLatch(1);
      private static final AtomicLong committedSequence = new AtomicLong();

      private final FileBasedLockManager delegate;

      public ControlledLockManager(Map<String, String> args) {
         this.delegate = new FileBasedLockManager(args);
      }

      static void reset() {
         final CompletableFuture<Boolean> answer = heldCheckAnswer;
         heldCheckAnswer = null;
         if (answer != null) {
            answer.complete(false);
         }
         checkEntered = new CountDownLatch(1);
         committedSequence.set(0);
      }

      static void holdNextCheck() {
         checkEntered = new CountDownLatch(1);
         heldCheckAnswer = new CompletableFuture<>();
      }

      static boolean awaitCheck(long timeout, TimeUnit unit) throws InterruptedException {
         return checkEntered.await(timeout, unit);
      }

      static void answerCheck(boolean held) {
         heldCheckAnswer.complete(held);
      }

      static long committedSequence() {
         return committedSequence.get();
      }

      @Override
      public void addUnavailableManagerListener(UnavailableManagerListener listener) {
         delegate.addUnavailableManagerListener(listener);
      }

      @Override
      public void removeUnavailableManagerListener(UnavailableManagerListener listener) {
         delegate.removeUnavailableManagerListener(listener);
      }

      @Override
      public boolean start(long timeout, TimeUnit unit) throws InterruptedException, ExecutionException {
         return delegate.start(timeout, unit);
      }

      @Override
      public void start() throws InterruptedException, ExecutionException {
         delegate.start();
      }

      @Override
      public boolean isStarted() {
         return delegate.isStarted();
      }

      @Override
      public void stop() {
         delegate.stop();
      }

      @Override
      public DistributedLock getDistributedLock(String lockId) throws ExecutionException {
         return new ControlledLock(delegate.getDistributedLock(lockId));
      }

      @Override
      public MutableLong getMutableLong(String mutableLongId) throws ExecutionException {
         final MutableLong mutableLong = delegate.getMutableLong(mutableLongId);
         return new MutableLong() {
            @Override
            public String getMutableLongId() {
               return mutableLong.getMutableLongId();
            }

            @Override
            public long get() throws UnavailableStateException {
               return mutableLong.get();
            }

            @Override
            public void set(long value) throws UnavailableStateException {
               mutableLong.set(value);
               // a negative value is a claim, a positive one a commit
               if (value > 0) {
                  committedSequence.set(value);
               }
            }

            @Override
            public void close() {
               mutableLong.close();
            }
         };
      }

      private static final class ControlledLock implements DistributedLock {

         private final DistributedLock delegate;

         ControlledLock(DistributedLock delegate) {
            this.delegate = delegate;
         }

         @Override
         public String getLockId() {
            return delegate.getLockId();
         }

         @Override
         public boolean isHeldByCaller() throws UnavailableStateException {
            final CompletableFuture<Boolean> answer = heldCheckAnswer;
            if (answer != null) {
               checkEntered.countDown();
               try {
                  if (!answer.get(60, TimeUnit.SECONDS)) {
                     return false;
                  }
               } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
                  throw new UnavailableStateException(e);
               } catch (ExecutionException | TimeoutException e) {
                  throw new UnavailableStateException(e);
               }
            }
            return delegate.isHeldByCaller();
         }

         @Override
         public boolean tryLock() throws UnavailableStateException, InterruptedException {
            return delegate.tryLock();
         }

         @Override
         public void unlock() throws UnavailableStateException {
            delegate.unlock();
         }

         @Override
         public void addListener(UnavailableLockListener listener) {
            delegate.addListener(listener);
         }

         @Override
         public void removeListener(UnavailableLockListener listener) {
            delegate.removeListener(listener);
         }

         @Override
         public void close() {
            delegate.close();
         }
      }
   }
}
