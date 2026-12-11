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

import java.lang.invoke.MethodHandles;

import org.apache.activemq.artemis.api.core.QueueConfiguration;
import org.apache.activemq.artemis.api.core.RoutingType;
import org.apache.activemq.artemis.api.core.SimpleString;
import org.apache.activemq.artemis.api.core.client.ClientMessage;
import org.apache.activemq.artemis.api.core.client.ClientProducer;
import org.apache.activemq.artemis.api.core.client.ClientSession;
import org.apache.activemq.artemis.api.core.client.ClientSessionFactory;
import org.apache.activemq.artemis.api.core.client.ServerLocator;
import org.apache.activemq.artemis.core.paging.PagingStore;
import org.apache.activemq.artemis.core.paging.cursor.PageIterator;
import org.apache.activemq.artemis.core.paging.cursor.PageSubscription;
import org.apache.activemq.artemis.core.paging.cursor.PagedReference;
import org.apache.activemq.artemis.core.paging.cursor.impl.PageCursorProviderTestAccessor;
import org.apache.activemq.artemis.core.server.ActiveMQServer;
import org.apache.activemq.artemis.core.server.Queue;
import org.apache.activemq.artemis.core.server.impl.AddressInfo;
import org.apache.activemq.artemis.core.settings.impl.AddressFullMessagePolicy;
import org.apache.activemq.artemis.core.settings.impl.AddressSettings;
import org.apache.activemq.artemis.tests.util.ActiveMQTestBase;
import org.apache.activemq.artemis.utils.Wait;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A management operation such as removeAllMessages acks paged messages with its own iterator, ahead of the queue's
 * iterator. The pages it completes are deleted while the queue's iterator still has to read them, and that iterator
 * must not deliver their messages again: a consumer would get purged messages, and its acks would take the page
 * counter below zero.
 */
public class PageIteratorDeletedPageTest extends ActiveMQTestBase {

   private static final Logger logger = LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

   private static final SimpleString ADDRESS = SimpleString.of("pageIteratorDeletedPage");

   private static final int PAGE_SIZE = 10 * 1024;

   private static final int MESSAGES = 100;

   private static final int LATE_MESSAGES = 5;

   private static final String LATE = "late";

   @Test
   public void testIteratorSkipsPagesDeletedWhileReadingThem() throws Exception {
      final ActiveMQServer server = createServer(true, createDefaultInVMConfig());
      server.getAddressSettingsRepository().addMatch("#", new AddressSettings().setPageSizeBytes(PAGE_SIZE).setMaxSizeBytes(10 * PAGE_SIZE).setAddressFullMessagePolicy(AddressFullMessagePolicy.PAGE).setMaxReadPageBytes(-1));
      server.start();

      server.addAddressInfo(new AddressInfo(ADDRESS).addRoutingType(RoutingType.ANYCAST));
      server.createQueue(QueueConfiguration.of(ADDRESS).setAddress(ADDRESS).setRoutingType(RoutingType.ANYCAST).setDurable(true));

      final Queue queue = server.locateQueue(ADDRESS);
      // the queue does not depage while paused, so only the iterators of this test read the pages
      queue.pause();

      final PagingStore store = queue.getPagingStore();
      store.startPaging();

      final ServerLocator locator = addServerLocator(createInVMNonHALocator()).setBlockOnDurableSend(true);
      final ClientSessionFactory sf = createSessionFactory(locator);
      final ClientSession session = addClientSession(sf.createSession(false, true, true));
      final ClientProducer producer = session.createProducer(ADDRESS);

      send(session, producer, MESSAGES, false);
      // left unacked, they keep the store paging
      send(session, producer, LATE_MESSAGES, true);
      assertTrue(store.getNumberOfPages() > 2, "the messages should be on several pages, got " + store.getNumberOfPages());

      final PageSubscription subscription = queue.getPageSubscription();

      // the queue's iterator, which stays on the first page while the pages are completed by another iterator
      final PageIterator reader = subscription.iterator();
      assertTrue(reader.hasNext());
      final PagedReference first = reader.next();
      reader.remove();
      subscription.ack(first);
      logger.debug("the reader stays on page {}", first.getPagedMessage().getPageNumber());

      // the iterator of the management operation acks every other message that is not late
      int acked = 0;
      long firstLatePage = -1;
      try (PageIterator purger = subscription.iterator()) {
         while (purger.hasNext()) {
            final PagedReference reference = purger.next();
            if (reference.getMessage().getBooleanProperty(LATE)) {
               if (firstLatePage < 0) {
                  firstLatePage = reference.getPagedMessage().getPageNumber();
               }
            } else {
               subscription.ack(reference);
               purger.remove();
               acked++;
            }
         }
      }
      assertEquals(MESSAGES - 1, acked);

      assertTrue(firstLatePage > first.getPagedMessage().getPageNumber() + 1, "the reader should be pages behind the late messages, it is on page " + first.getPagedMessage().getPageNumber() + " and they start on page " + firstLatePage);

      // the completed pages are deleted once their acks are stored
      final long lastDeletedPage = firstLatePage - 1;
      Wait.assertTrue(() -> {
         PageCursorProviderTestAccessor.cleanup(store.getCursorProvider());
         return store.getFirstPage() > lastDeletedPage;
      }, 5000, 10);

      int read = 0;
      while (reader.hasNext()) {
         final PagedReference reference = reader.next();
         assertTrue(reference.getMessage().getBooleanProperty(LATE), "message " + reference.getPagedMessage().getMessageNumber() + " of page " + reference.getPagedMessage().getPageNumber() + " was acked and its page deleted, but it was read again");
         reader.remove();
         read++;
      }
      reader.close();

      assertEquals(LATE_MESSAGES, read);
      assertEquals(LATE_MESSAGES, subscription.getMessageCount());
   }

   private static void send(ClientSession session, ClientProducer producer, int count, boolean late) throws Exception {
      for (int i = 0; i < count; i++) {
         final ClientMessage message = session.createMessage(true);
         message.getBodyBuffer().writeBytes(new byte[1024]);
         message.putBooleanProperty(LATE, late);
         producer.send(message);
      }
   }
}
