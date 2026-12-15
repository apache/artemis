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
package org.apache.activemq.artemis.core.config.ha;

import java.util.ArrayList;
import java.util.List;

import org.apache.activemq.artemis.api.config.ActiveMQDefaultConfiguration;
import org.apache.activemq.artemis.core.config.HAPolicyConfiguration;

@Deprecated(forRemoval = true)
public class ColocatedPolicyConfiguration implements HAPolicyConfiguration {

   private boolean requestBackup = ActiveMQDefaultConfiguration.isDefaultHapolicyRequestBackup();

   private int backupRequestRetries = ActiveMQDefaultConfiguration.getDefaultHapolicyBackupRequestRetries();

   private long backupRequestRetryInterval = ActiveMQDefaultConfiguration.getDefaultHapolicyBackupRequestRetryInterval();

   private int maxBackups = ActiveMQDefaultConfiguration.getDefaultHapolicyMaxBackups();

   private int backupPortOffset = ActiveMQDefaultConfiguration.getDefaultHapolicyBackupPortOffset();

   private List<String> excludedConnectors = new ArrayList<>();

   private int portOffset = ActiveMQDefaultConfiguration.getDefaultHapolicyBackupPortOffset();

   private HAPolicyConfiguration primaryConfig;

   private HAPolicyConfiguration backupConfig;

   @Deprecated(forRemoval = true)
   public ColocatedPolicyConfiguration() {
   }

   @Deprecated(forRemoval = true)
   @Override
   public TYPE getType() {
      return TYPE.COLOCATED;
   }

   @Deprecated(forRemoval = true)
   public boolean isRequestBackup() {
      return requestBackup;
   }

   @Deprecated(forRemoval = true)
   public ColocatedPolicyConfiguration setRequestBackup(boolean requestBackup) {
      this.requestBackup = requestBackup;
      return this;
   }

   @Deprecated(forRemoval = true)
   public int getBackupRequestRetries() {
      return backupRequestRetries;
   }

   @Deprecated(forRemoval = true)
   public ColocatedPolicyConfiguration setBackupRequestRetries(int backupRequestRetries) {
      this.backupRequestRetries = backupRequestRetries;
      return this;
   }

   @Deprecated(forRemoval = true)
   public long getBackupRequestRetryInterval() {
      return backupRequestRetryInterval;
   }

   @Deprecated(forRemoval = true)
   public ColocatedPolicyConfiguration setBackupRequestRetryInterval(long backupRequestRetryInterval) {
      this.backupRequestRetryInterval = backupRequestRetryInterval;
      return this;
   }

   @Deprecated(forRemoval = true)
   public int getMaxBackups() {
      return maxBackups;
   }

   @Deprecated(forRemoval = true)
   public ColocatedPolicyConfiguration setMaxBackups(int maxBackups) {
      this.maxBackups = maxBackups;
      return this;
   }

   @Deprecated(forRemoval = true)
   public int getBackupPortOffset() {
      return backupPortOffset;
   }

   @Deprecated(forRemoval = true)
   public ColocatedPolicyConfiguration setBackupPortOffset(int backupPortOffset) {
      this.backupPortOffset = backupPortOffset;
      return this;
   }

   @Deprecated(forRemoval = true)
   public List<String> getExcludedConnectors() {
      return excludedConnectors;
   }

   @Deprecated(forRemoval = true)
   public ColocatedPolicyConfiguration setExcludedConnectors(List<String> excludedConnectors) {
      this.excludedConnectors = excludedConnectors;
      return this;
   }

   @Deprecated(forRemoval = true)
   public int getPortOffset() {
      return portOffset;
   }

   @Deprecated(forRemoval = true)
   public ColocatedPolicyConfiguration setPortOffset(int portOffset) {
      this.portOffset = portOffset;
      return this;
   }

   @Deprecated(forRemoval = true)
   public HAPolicyConfiguration getPrimaryConfig() {
      return primaryConfig;
   }

   @Deprecated(forRemoval = true)
   public ColocatedPolicyConfiguration setPrimaryConfig(HAPolicyConfiguration primaryConfig) {
      this.primaryConfig = primaryConfig;
      return this;
   }

   @Deprecated(forRemoval = true)
   public HAPolicyConfiguration getBackupConfig() {
      return backupConfig;
   }

   @Deprecated(forRemoval = true)
   public ColocatedPolicyConfiguration setBackupConfig(HAPolicyConfiguration backupConfig) {
      this.backupConfig = backupConfig;
      return this;
   }
}
