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

package org.apache.activemq.artemis.cli.commands.tools;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintStream;

import org.apache.activemq.artemis.cli.commands.ActionContext;
import org.apache.activemq.artemis.cli.commands.Configurable;
import org.apache.activemq.artemis.core.config.impl.FileConfiguration;
import org.apache.activemq.artemis.core.config.storage.DatabaseStorageConfiguration;
import org.apache.artemis.database.sql.SQLProvider;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

@Command(name = "ddl", description = "Print the database schema DDL for the database storage.")
public class PrintSchema extends Configurable {

   @Option(names = "--output", description = "Output file for the DDL. If not specified, prints to standard output.")
   private File output;

   @Override
   public Object execute(ActionContext context) throws Exception {
      super.execute(context);

      FileConfiguration configuration = getFileConfiguration();

      if (!configuration.isDatabaseStorage()) {
         context.err.println("This command is only supported with the database storage configuration (database-storage=true).");
         return null;
      }

      DatabaseStorageConfiguration dbConfig = (DatabaseStorageConfiguration) configuration.getStoreConfiguration();

      SQLProvider sqlProvider = SQLProvider.createFromJdbcUrl(dbConfig.getJdbcConnectionUrl());
      sqlProvider.setMessages(dbConfig.getMessageTableName());
      sqlProvider.setRefs(dbConfig.getReferencesTableName());
      sqlProvider.setAddress(dbConfig.getAddressTableName());
      sqlProvider.setQueue(dbConfig.getQueueTableName());
      sqlProvider.setBrokerData(dbConfig.getBrokerDataTableName());
      sqlProvider.setConfigData(dbConfig.getConfigDataTableName());
      sqlProvider.setPrepTx(dbConfig.getPreparedTXTableName());

      if (output != null) {
         try (PrintStream out = new PrintStream(new BufferedOutputStream(new FileOutputStream(output)))) {
            sqlProvider.printSchema(out);
         }
      } else {
         sqlProvider.printSchema(context.out);
      }

      return null;
   }
}
