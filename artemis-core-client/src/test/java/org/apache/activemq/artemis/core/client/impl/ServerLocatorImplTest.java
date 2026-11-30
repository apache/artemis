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
package org.apache.activemq.artemis.core.client.impl;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.apache.activemq.artemis.api.core.TransportConfiguration;
import org.apache.activemq.artemis.core.remoting.impl.netty.NettyConnectorFactory;
import org.apache.activemq.artemis.tests.util.ArtemisTestCase;
import org.apache.activemq.artemis.utils.UUIDGenerator;
import org.junit.jupiter.api.Test;

public class ServerLocatorImplTest extends ArtemisTestCase {

   private static final TransportConfiguration CONNECTOR =
      new TransportConfiguration(NettyConnectorFactory.class.getName(), Map.of("host", "localhost", "port", 61616));

   private ServerLocatorImpl createLocator() {
      ServerLocatorImpl locator = new ServerLocatorImpl(new Topology(null), true, CONNECTOR);
      runAfter(locator::close);
      return locator;
   }

   /**
    * A locator which was never initialized is still perfectly usable so it must not report itself as closed.
    */
   @Test
   public void testLocatorIsNotClosedBeforeInitialization() {
      assertFalse(createLocator().isClosed());
   }

   @Test
   public void testLocatorIsNotClosedAfterInitialization() throws Exception {
      ServerLocatorImpl locator = createLocator();

      locator.initialize();

      assertFalse(locator.isClosed());
   }

   /**
    * This is the sequence which a cluster bridge hits when its target node isn't in the topology (yet): the lookup
    * returns no factory without initializing the locator, and then the bridge checks {@code isClosed()} before
    * scheduling another attempt.
    */
   @Test
   public void testLocatorIsNotClosedAfterUnknownNodeLookup() throws Exception {
      ServerLocatorImpl locator = createLocator();

      assertNull(locator.createSessionFactory(UUIDGenerator.getInstance().generateStringUUID()));

      assertFalse(locator.isClosed());
   }

   @Test
   public void testLocatorIsClosedAfterClose() {
      ServerLocatorImpl locator = createLocator();

      locator.close();

      assertTrue(locator.isClosed());
   }

   @Test
   public void testLocatorIsClosedAfterCleanup() {
      ServerLocatorImpl locator = createLocator();

      locator.cleanup();

      assertTrue(locator.isClosed());
   }
}
