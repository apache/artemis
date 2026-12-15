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
package org.apache.activemq.artemis.core.server.cluster.ha;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.apache.activemq.artemis.api.config.ActiveMQDefaultConfiguration;
import org.apache.activemq.artemis.core.io.IOCriticalErrorListener;
import org.apache.activemq.artemis.core.server.impl.ActiveMQServerImpl;
import org.apache.activemq.artemis.core.server.impl.ColocatedActivation;
import org.apache.activemq.artemis.core.server.impl.PrimaryActivation;

@Deprecated(forRemoval = true)
public class ColocatedPolicy implements HAPolicy<PrimaryActivation> {

   /*live stuff*/
   private boolean requestBackup = ActiveMQDefaultConfiguration.isDefaultHapolicyRequestBackup();

   private int backupRequestRetries = ActiveMQDefaultConfiguration.getDefaultHapolicyBackupRequestRetries();

   private long backupRequestRetryInterval = ActiveMQDefaultConfiguration.getDefaultHapolicyBackupRequestRetryInterval();

   private int maxBackups = ActiveMQDefaultConfiguration.getDefaultHapolicyMaxBackups();

   private int backupPortOffset = ActiveMQDefaultConfiguration.getDefaultHapolicyBackupPortOffset();

   /*backup stuff*/
   private List<String> excludedConnectors = new ArrayList<>();

   private BackupPolicy backupPolicy;

   private HAPolicy<PrimaryActivation> primaryPolicy;

   @Deprecated(forRemoval = true)
   public ColocatedPolicy(boolean requestBackup,
                          int backupRequestRetries,
                          long backupRequestRetryInterval,
                          int maxBackups,
                          int backupPortOffset,
                          List<String> excludedConnectors,
                          HAPolicy primaryPolicy,
                          BackupPolicy backupPolicy) {
      this.requestBackup = requestBackup;
      this.backupRequestRetries = backupRequestRetries;
      this.backupRequestRetryInterval = backupRequestRetryInterval;
      this.maxBackups = maxBackups;
      this.backupPortOffset = backupPortOffset;
      this.excludedConnectors = excludedConnectors;
      this.primaryPolicy = primaryPolicy;
      this.backupPolicy = backupPolicy;
   }

   @Deprecated(forRemoval = true)
   @Override
   public String getBackupGroupName() {
      final HAPolicy<PrimaryActivation> primaryPolicy = this.primaryPolicy;
      if (primaryPolicy == null) {
         return null;
      }
      return primaryPolicy.getBackupGroupName();
   }

   @Deprecated(forRemoval = true)
   @Override
   public boolean isSharedStore() {
      return backupPolicy.isSharedStore();
   }

   @Deprecated(forRemoval = true)
   @Override
   public boolean isBackup() {
      return false;
   }

   @Deprecated(forRemoval = true)
   @Override
   public PrimaryActivation createActivation(ActiveMQServerImpl server,
                                             boolean wasPrimary,
                                             Map<String, Object> activationParams,
                                             IOCriticalErrorListener ioCriticalErrorListener) throws Exception {
      return new ColocatedActivation(server, this, primaryPolicy.createActivation(server, wasPrimary, activationParams, ioCriticalErrorListener));
   }

   @Deprecated(forRemoval = true)
   @Override
   public boolean canScaleDown() {
      return false;
   }

   @Deprecated(forRemoval = true)
   public boolean isRequestBackup() {
      return requestBackup;
   }

   @Deprecated(forRemoval = true)
   public void setRequestBackup(boolean requestBackup) {
      this.requestBackup = requestBackup;
   }

   @Deprecated(forRemoval = true)
   public int getBackupRequestRetries() {
      return backupRequestRetries;
   }

   @Deprecated(forRemoval = true)
   public void setBackupRequestRetries(int backupRequestRetries) {
      this.backupRequestRetries = backupRequestRetries;
   }

   @Deprecated(forRemoval = true)
   public long getBackupRequestRetryInterval() {
      return backupRequestRetryInterval;
   }

   @Deprecated(forRemoval = true)
   public void setBackupRequestRetryInterval(long backupRequestRetryInterval) {
      this.backupRequestRetryInterval = backupRequestRetryInterval;
   }

   @Deprecated(forRemoval = true)
   public int getMaxBackups() {
      return maxBackups;
   }

   @Deprecated(forRemoval = true)
   public void setMaxBackups(int maxBackups) {
      this.maxBackups = maxBackups;
   }

   @Deprecated(forRemoval = true)
   public int getBackupPortOffset() {
      return backupPortOffset;
   }

   @Deprecated(forRemoval = true)
   public void setBackupPortOffset(int backupPortOffset) {
      this.backupPortOffset = backupPortOffset;
   }

   @Deprecated(forRemoval = true)
   public List<String> getExcludedConnectors() {
      return excludedConnectors;
   }

   @Deprecated(forRemoval = true)
   public void setExcludedConnectors(List<String> excludedConnectors) {
      this.excludedConnectors = excludedConnectors;
   }

   @Deprecated(forRemoval = true)
   public HAPolicy<PrimaryActivation> getPrimaryPolicy() {
      return primaryPolicy;
   }

   @Deprecated(forRemoval = true)
   public void setPrimaryPolicy(HAPolicy<PrimaryActivation> primaryPolicy) {
      this.primaryPolicy = primaryPolicy;
   }

   @Deprecated(forRemoval = true)
   public BackupPolicy getBackupPolicy() {
      return backupPolicy;
   }

   @Deprecated(forRemoval = true)
   public void setBackupPolicy(BackupPolicy backupPolicy) {
      this.backupPolicy = backupPolicy;
   }
}
