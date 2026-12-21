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
package org.apache.activemq.artemis.tests.db.dbstorage.integration;

import javax.jms.Connection;
import javax.jms.ConnectionFactory;
import javax.jms.MessageProducer;
import javax.jms.Session;

import java.io.File;
import java.lang.invoke.MethodHandles;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.apache.activemq.artemis.cli.commands.helper.HelperCreate;
import org.apache.activemq.artemis.tests.db.common.Database;
import org.apache.activemq.artemis.tests.db.common.ParameterDBTestBase;
import org.apache.activemq.artemis.tests.extensions.parameterized.ParameterizedTestExtension;
import org.apache.activemq.artemis.tests.extensions.parameterized.Parameters;
import org.apache.activemq.artemis.tests.util.CFUtil;
import org.apache.activemq.artemis.utils.Wait;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.condition.DisabledIf;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@DisabledIf("isNoDatabaseSelected")
@ExtendWith(ParameterizedTestExtension.class)
public class SharedSchemaTest extends ParameterDBTestBase {

   private static final Logger logger = LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

   private static final String SERVER_A = "shared-schema-A";
   private static final String SERVER_B = "shared-schema-B";

   private static final int MESSAGES_A = 10;
   private static final int MESSAGES_B = 17;

   @Parameters(name = "db={0}")
   public static Collection<Object[]> parameters() {
      List<Database> dbList = Database.selectedList();
      dbList.remove(Database.JOURNAL);
      dbList.remove(Database.HSQL);
      return convertParameters(dbList);
   }

   public static boolean isNoDatabaseSelected() {
      return parameters().isEmpty();
   }

   private static final String PREFIX_A = "A_";
   private static final String PREFIX_B = "B_";

   @Override
   protected boolean isDropDatabase() {
      return false;
   }

   @TestTemplate
   public void testSharedSchemaWithPrefix() throws Exception {
      dropDatabase(PREFIX_A, PREFIX_B);

      deleteDirectory(getFileServerLocation(SERVER_A));
      deleteDirectory(getFileServerLocation(SERVER_B));

      // XML-escape the JDBC URL since Create does plain text substitution into XML
      String xmlSafeUrl = database.getJdbcURI().replace("&", "&amp;");

      HelperCreate createA = helperCreate();
      createA.setNoWeb(true)
         .setArtemisInstance(getFileServerLocation(SERVER_A))
         .setArgs("--jdbc", "--database-storage",
                  "--jdbc-connection-url", xmlSafeUrl,
                  "--jdbc-driver-class-name", database.getDriverClass(),
                  "--table-prefix", PREFIX_A,
                  "--global-max-messages", "100");
      createA.createServer();

      HelperCreate createB = helperCreate();
      createB.setNoWeb(true)
         .setPortOffset(1)
         .setArtemisInstance(getFileServerLocation(SERVER_B))
         .setArgs("--jdbc", "--database-storage",
                  "--jdbc-connection-url", xmlSafeUrl,
                  "--jdbc-driver-class-name", database.getDriverClass(),
                  "--table-prefix", PREFIX_B,
                  "--global-max-messages", "100");
      createB.createServer();

      String sourceServerName = "new-" + database.getName();
      File sourceLib = new File(getServerLocation(sourceServerName), "lib");
      copyJdbcDrivers(sourceLib, new File(getServerLocation(SERVER_A), "lib"));
      copyJdbcDrivers(sourceLib, new File(getServerLocation(SERVER_B), "lib"));

      Process processA = startServer(SERVER_A, 0, 60_000);
      Process processB = startServer(SERVER_B, 1, 60_000);

      try {
         ConnectionFactory factoryA = CFUtil.createConnectionFactory("CORE", "tcp://localhost:61616");
         try (Connection connection = factoryA.createConnection()) {
            Session session = connection.createSession(true, Session.SESSION_TRANSACTED);
            MessageProducer producer = session.createProducer(session.createQueue("TEST_A"));
            for (int i = 0; i < MESSAGES_A; i++) {
               producer.send(session.createTextMessage("message-A-" + i));
            }
            session.commit();
         }

         ConnectionFactory factoryB = CFUtil.createConnectionFactory("CORE", "tcp://localhost:61617");
         try (Connection connection = factoryB.createConnection()) {
            Session session = connection.createSession(true, Session.SESSION_TRANSACTED);
            MessageProducer producer = session.createProducer(session.createQueue("TEST_B"));
            for (int i = 0; i < MESSAGES_B; i++) {
               producer.send(session.createTextMessage("message-B-" + i));
            }
            session.commit();
         }

         try (java.sql.Connection dbConnection = database.getConnection()) {
            Wait.assertEquals(MESSAGES_A, () -> selectCount(dbConnection, PREFIX_A + "MESSAGES"), 5000, 100);
            Wait.assertEquals(MESSAGES_B, () -> selectCount(dbConnection, PREFIX_B + "MESSAGES"), 5000, 100);

            Wait.assertEquals(MESSAGES_A, () -> selectCount(dbConnection, PREFIX_A + "DB_REFERENCES"), 5000, 100);
            Wait.assertEquals(MESSAGES_B, () -> selectCount(dbConnection, PREFIX_B + "DB_REFERENCES"), 5000, 100);
         }
      } finally {
         try {
            stopServerWithFile(getServerLocation(SERVER_A), processA, 1, TimeUnit.MINUTES);
         } catch (Exception e) {
            logger.debug("Error stopping server A: {}", e.getMessage());
         }
         try {
            stopServerWithFile(getServerLocation(SERVER_B), processB, 1, TimeUnit.MINUTES);
         } catch (Exception e) {
            logger.debug("Error stopping server B: {}", e.getMessage());
         }
      }
   }

   private static void copyJdbcDrivers(File sourceLib, File targetLib) throws Exception {
      targetLib.mkdirs();
      File[] jars = sourceLib.listFiles((dir, name) -> name.toLowerCase().endsWith(".jar"));
      if (jars != null) {
         for (File jar : jars) {
            Files.copy(jar.toPath(), targetLib.toPath().resolve(jar.getName()), StandardCopyOption.REPLACE_EXISTING);
         }
      }
   }
}
