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

package org.apache.activemq.artemis.tests.db.common;

import java.lang.invoke.MethodHandles;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.apache.activemq.artemis.core.config.Configuration;
import org.apache.activemq.artemis.core.config.storage.DatabaseStorageConfiguration;
import org.apache.activemq.artemis.tests.extensions.parameterized.Parameter;
import org.apache.activemq.artemis.tests.extensions.parameterized.ParameterizedTestExtension;
import org.apache.activemq.artemis.utils.Wait;
import org.apache.activemq.artemis.utils.RealServerTestBase;
import org.apache.artemis.database.DatabaseProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;

@ExtendWith(ParameterizedTestExtension.class)
public abstract class ParameterDBTestBase extends RealServerTestBase {
   private static final Logger logger = LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

   @Override
   protected void dropEmbeddedDatabases() throws Exception {
      cleanupData(database.getName());
   }

   @Override
   protected final String getTestJDBCConnectionUrl() {
      return database.getJdbcURI();
   }

   int postgres_loCount;

   protected int countPostgresLargeObjects() {
      try (java.sql.Connection jdbcConnection = database.getConnection()) {
         ResultSet resultSet = jdbcConnection.createStatement().executeQuery("select count(*) from pg_largeobject");
         resultSet.next();
         return resultSet.getInt(1);
      } catch (Exception e) {
         // not throwing a SQLException as this method is used on Supplier<String>
         // however if an exception still happened, the test should receive an error
         throw new RuntimeException(e.getMessage(), e);
      }
   }
   public void prepareCheckPostgres() throws Exception {
      postgres_loCount = countPostgresLargeObjects();
   }

   public void checkPostgres() throws Exception {
      Wait.assertTrue(() -> "There are still " + countPostgresLargeObjects() + " pg_largeObject records", () -> countPostgresLargeObjects() - postgres_loCount < 10, 60_000, 100);
   }


   @Parameter(index = 0)
   public Database database;

   @BeforeEach
   @Override
   public void setUp() throws Exception {
      super.setUp();
      disableCheckThread();
      if (database == Database.HSQL) {
         runAfter(this::shutdownEmbeddedDatabases);
      }

      registerDB();

      if (isDropDatabase()) {
         dropDatabase();
      }
   }

   protected boolean isDropDatabase() {
      return true;
   }


   // Register the database on driver and prepares the classLoader to be used
   private void registerDB() throws Exception {
      ClassLoader dbClassLoader = database.getDBClassLoader();
      if (dbClassLoader != null) {
         ClassLoader tccl = Thread.currentThread().getContextClassLoader();
         Thread.currentThread().setContextClassLoader(dbClassLoader);
         final Thread currentThread = Thread.currentThread();
         runAfter((() -> {
            currentThread.setContextClassLoader(tccl);
         }));
         database.registerDriver();
      }
   }

   @Override
   protected String getJDBCUser() {
      return database == Database.HSQL ? super.getJDBCUser() : null;
   }

   @Override
   protected String getJDBCPassword() {
      return database == Database.HSQL ? super.getJDBCPassword() : null;
   }

   protected static List<Object[]> convertParameters(List<Database> dbList) {
      List<Object[]> parameters = new ArrayList<>();
      dbList.forEach(s -> {
         logger.info("Adding {} to the list for the test", s);
         parameters.add(new Object[]{s});
      });

      return parameters;
   }

   public Connection getConnection() throws Exception {
      return database.getConnection();
   }

   private static final String[] BASE_TABLE_NAMES = {"MESSAGE", "LARGE_MESSAGES", "PAGE_STORE", "NODE_MANAGER", "BINDING", "BINDINGS", "MESSAGES", "DB_MESSAGES", "DB_REFERENCES", "DB_PAGE_DEFINITION", "DB_ADDRESS", "DB_QUEUE", "DB_PAGE", "DB_PAGE_REFERENCES", "DB_BROKER_DATA", "DB_CONFIG_DATA", "DB_PREP_TX"};

   public int dropDatabase() {
      return dropDatabase(new String[0]);
   }

   public int dropDatabase(String... prefixes) {
      if (database == Database.POSTGRES) {
         try (Connection connection = getConnection()) {
            logger.info("Removing large objects on postgres");
            connection.createStatement().execute("DELETE FROM pg_largeobject");
         } catch (Exception e) {
            logger.warn(e.getMessage(), e);
         }
      }

      return switch (database) {
         case JOURNAL -> 0;
         case HSQL -> {
            try {
               logger.info("Drop HSQL");
               dropEmbeddedDatabases();
            } catch (Exception e) {
               logger.debug("Error dropping HSQL db: {}", e.getMessage());
            }
            yield 1;
         }
         default -> {
            String[] tables = buildTableNames(prefixes);
            yield dropTables(tables, new String[] {"PAGE_STORE"});
         }
      };
   }

   private static String[] buildTableNames(String... prefixes) {
      if (prefixes == null || prefixes.length == 0) {
         return BASE_TABLE_NAMES;
      }
      List<String> allTables = new ArrayList<>(java.util.Arrays.asList(BASE_TABLE_NAMES));
      for (String prefix : prefixes) {
         for (String base : BASE_TABLE_NAMES) {
            allTables.add(prefix + base);
         }
      }
      return allTables.toArray(new String[0]);
   }


   private int dropTables(String[] tables, String[] patterns) {
      int dropped = 0;

      try (Connection connection = getConnection()) {
         ResultSet data = connection.getMetaData().getTables(null, "%", "%", new String[]{"TABLE"});
         while (data.next()) {
            String table = data.getString("TABLE_NAME");

            logger.debug("Checking table {}", table);

            boolean drop = false;
            for (String str : patterns) {
               logger.debug("Checking pattern {}", str);
               if (table.toUpperCase(Locale.ROOT).contains(str)) {
                  logger.debug("Table {} is part of the list as it is matching", table, str);
                  drop = true;
                  break;
               }
            }
            for (String str : tables) {
               logger.debug("Checking table {}", str);
               if (table.toUpperCase(Locale.ROOT).equals(str)) {
                  logger.debug("Table {} is part of the list as it is matching", table, str);
                  drop = true;
                  break;
               }
            }

            if (drop) {
               if (dropTable(connection, table)) {
                  dropped++;
               }
            }
         }
      } catch (Exception e) {
         logger.warn(e.getMessage(), e);
         return -1;
      }

      return dropped;
   }

   private boolean dropTable(Connection connection, String table) {
      try {
         try (Statement statement = connection.createStatement()) {
            statement.execute("DROP TABLE " + table);
         }
         logger.debug("Dropped {}", table);
         return true;
      } catch (Exception e) {
         logger.warn("Error dropping {} -> {}", table, e.getMessage());
         return false;
      }
   }


   @Override
   protected Configuration createDefaultConfig(final int serverID, final boolean netty) throws Exception {
      Configuration configuration = super.createDefaultConfig(serverID, netty);
      if (database != Database.JOURNAL) {
         setDBStoreType(configuration);
      }
      configuration.getAddressSettings().clear();
      return configuration;
   }

   @Override
   protected DatabaseStorageConfiguration createDefaultDatabaseStorageConfiguration() {
      DatabaseStorageConfiguration dbStorageConfiguration = new DatabaseStorageConfiguration();
      String connectionURI = getTestJDBCConnectionUrl();
      dbStorageConfiguration.setJdbcDriverClassName(database.getDriverClass());
      dbStorageConfiguration.setJdbcConnectionUrl(connectionURI);
      dbStorageConfiguration.setBindingsTableName("BINDINGS");
      dbStorageConfiguration.setMessageTableName("MESSAGES");
      dbStorageConfiguration.setLargeMessageTableName("LARGE_MESSAGES");
      dbStorageConfiguration.setPageStoreTableName("PAGE_STORE");
      dbStorageConfiguration.setJdbcPassword(getJDBCPassword());
      dbStorageConfiguration.setJdbcUser(getJDBCUser());
      dbStorageConfiguration.setJdbcLockAcquisitionTimeoutMillis(getJdbcLockAcquisitionTimeoutMillis());
      dbStorageConfiguration.setJdbcLockExpirationMillis(getJdbcLockExpirationMillis());
      dbStorageConfiguration.setJdbcLockRenewPeriodMillis(getJdbcLockRenewPeriodMillis());
      dbStorageConfiguration.setJdbcNetworkTimeout(-1);
      dbStorageConfiguration.setJdbcAllowedTimeDiff(250L);
      return dbStorageConfiguration;
   }

   protected static void validateNewDBTotalMessages(DatabaseProvider databaseProvider,
                                                    int expectedMessages,
                                                    int expectedReferences) throws Exception {
      try (Connection sqlconnection = databaseProvider.getConnection()) {
         assertEquals(expectedMessages, selectCount(sqlconnection, databaseProvider.getSqlProvider().getMessages()));
         assertEquals(expectedReferences, selectCount(sqlconnection, databaseProvider.getSqlProvider().getRefs()));
      }
   }


   protected static int selectCount(Connection connection, String tableName) throws SQLException {
      return selectNumber(connection, "SELECT COUNT(*) FROM " + tableName);
   }

   protected static int selectNumber(Connection connection, String sqlStatement) throws SQLException {
      try (Statement queryStatement = connection.createStatement()) {
         ResultSet rset = queryStatement.executeQuery(sqlStatement);
         rset.next();
         return rset.getInt(1);
      }
   }


}
