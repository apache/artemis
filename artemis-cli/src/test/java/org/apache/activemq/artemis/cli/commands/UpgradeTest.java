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
package org.apache.activemq.artemis.cli.commands;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class UpgradeTest {

   @TempDir
   File tempDir;

   @Test
   public void testUpgradeManagementMergesRolesFromMultipleRoleAccessEntries() throws Exception {
      final String hawtioDomainEntry = "<entry domain=\"hawtio\"/>";
      final File etcFolder = new File(tempDir, "etc");
      final File tmp = new File(tempDir, "tmp");
      final File bkpFolder = new File(tempDir, "bkp");
      etcFolder.mkdirs();
      tmp.mkdirs();
      bkpFolder.mkdirs();

      final File management = new File(etcFolder, Create.ETC_MANAGEMENT_XML);
      Files.writeString(management.toPath(), """
              <management-context xmlns="http://activemq.apache.org/schema">
                 <authorisation>
                    <allowlist>
                       <entry domain="hawtio"/>
                    </allowlist>
                    <default-access>
                       <access method="list*" roles="amq"/>
                    </default-access>
                    <role-access>
                       <match domain="org.apache.activemq.artemis" key="*">
                          <access method="list*" roles="admin"/>
                       </match>
                       <match domain="org.apache.activemq.artemis" key="*">
                          <access method="list*" roles="user1, user2"/>
                       </match>
                    </role-access>
                 </authorisation>
              </management-context>
              """);

      final List<String> preUpgrade = getLines(management.toPath());
      assertTrue(preUpgrade.contains(hawtioDomainEntry), "The hawtio allowlist entry must exist before the upgrade");

      new Upgrade().upgradeManagement(new ActionContext(), etcFolder, tmp, bkpFolder);

      final List<String> postUpgrade = getLines(management.toPath());
      assertFalse(postUpgrade.contains(hawtioDomainEntry), "The hawtio allowlist entry must be removed by the upgrade");

      final int matchIndex = postUpgrade.indexOf("<match domain=\"hawtio\" key=\"name=ArtemisJMXSecurity\">");
      assertTrue(matchIndex >= 0, "No hawtio match block was added for ArtemisJMXSecurity");
      assertTrue(postUpgrade.get(matchIndex + 1).contains("roles=\"admin,user1,user2\""), "The roles must be preserved: " + postUpgrade.get(matchIndex + 1));
   }

   private List<String> getLines(Path path) throws IOException {
      final List<String> lines;
      try (Stream<String> stream = Files.lines(path)) {
         lines = stream.map(String::trim).collect(Collectors.toList());
      }
      return lines;
   }
}
