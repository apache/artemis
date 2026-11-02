/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements. See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.activemq.artemis.core.security.impl;

import org.apache.activemq.artemis.api.core.SimpleString;
import org.apache.activemq.artemis.core.security.CheckType;
import org.apache.activemq.artemis.core.security.Role;
import org.apache.activemq.artemis.core.security.SecurityAuth;
import org.apache.activemq.artemis.core.settings.impl.HierarchicalObjectRepository;
import org.apache.activemq.artemis.spi.core.protocol.RemotingConnection;
import org.apache.activemq.artemis.spi.core.security.ActiveMQSecurityManager;
import org.apache.activemq.artemis.spi.core.security.ActiveMQSecurityManager5;
import org.apache.activemq.artemis.spi.core.security.jaas.UserPrincipal;
import org.apache.activemq.artemis.tests.util.ArtemisTestCase;
import org.apache.activemq.artemis.utils.ActiveMQThreadFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockito.Mockito;

import javax.security.auth.Subject;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class SecurityStoreImplAuthzCacheReloadRaceTest extends ArtemisTestCase {

   /**
    * A revoke during an in-flight check must not leave a stale grant in the authorization cache.
    */
   @Test
   @Timeout(10)
   public void testRevokeDuringInFlightCheckDoesNotLeaveStaleGrant() throws Exception {
      final SimpleString address = SimpleString.of("race.address");

      HierarchicalObjectRepository<Set<Role>> repository = new HierarchicalObjectRepository<>();
      Set<Role> grantingRoles = Set.of(new Role("amq", true, false, false, false, false, false, false, false, false, false, false, false));
      repository.addMatch(address.toString(), grantingRoles);

      CountDownLatch authorizeEntered = new CountDownLatch(1);
      CountDownLatch proceedWithAuthorize = new CountDownLatch(1);
      AtomicInteger authorizeCallCount = new AtomicInteger();

      ActiveMQSecurityManager5 racySecurityManager = new ActiveMQSecurityManager5() {
         @Override
         public Subject authenticate(String user, String password, RemotingConnection remotingConnection, String securityDomain) {
            Subject subject = new Subject();
            subject.getPrincipals().add(new UserPrincipal(user));
            return subject;
         }

         @Override
         public boolean authorize(Subject subject, Set<Role> roles, CheckType checkType, String address) {
            if (authorizeCallCount.incrementAndGet() == 1) {
               authorizeEntered.countDown();
               try {
                  assertTrue(proceedWithAuthorize.await(5, TimeUnit.SECONDS));
               } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
               }
            }
            return roles != null && roles.stream().anyMatch(checkType::hasRole);
         }

         @Override
         public boolean validateUser(String user, String password) {
            return true;
         }

         @Override
         public boolean validateUserAndRole(String user, String password, Set<Role> roles, CheckType checkType) {
            return roles != null && roles.stream().anyMatch(checkType::hasRole);
         }
      };

      SecurityStoreImpl securityStore = new SecurityStoreImpl(repository, racySecurityManager, 10_000, true, "", null, null, 1000, 1000, null);

      SecurityAuth session = getSecurityAuth("raceUser", "password");

      ExecutorService checkerExecutor = Executors.newSingleThreadExecutor(ActiveMQThreadFactory.defaultThreadFactory(getClass().getName()));
      runAfter(checkerExecutor::shutdownNow);

      // (1) this check reads the still-granting roles and blocks inside the slow authorizer
      Future<Boolean> firstCheckResult = checkerExecutor.submit(() -> securityStore.hasPermission(address, null, CheckType.SEND, session));
      assertTrue(authorizeEntered.await(5, TimeUnit.SECONDS));

      // (2) revoke while the check above is still blocked
      repository.removeMatch(address.toString());

      // (3) release the check; it already read the pre-revoke roles
      proceedWithAuthorize.countDown();
      assertTrue(firstCheckResult.get(5, TimeUnit.SECONDS), "the in-flight check legitimately resolves using the roles read before the revoke");

      // (4) a brand-new check, made after the revoke, must not be granted
      assertFalse(securityStore.hasPermission(address, null, CheckType.SEND, session));
   }

   /**
    * A stale write-back from a slow check must not regress a newer cache entry already written by a faster, concurrent
    * check.
    */
   @Test
   public void testStaleWriteBackDoesNotRegressNewerCacheEntry() {
      ActiveMQSecurityManager sm = Mockito.mock(ActiveMQSecurityManager.class);
      SecurityStoreImpl securityStore = new SecurityStoreImpl(new HierarchicalObjectRepository<>(), sm, 10_000, true, "", null, null, 1000, 1000, null);
      SimpleString currentAddress = SimpleString.of("race.address.current");
      SimpleString staleAddress = SimpleString.of("race.address.stale");
      String key = securityStore.createAuthorizationCacheKey("raceUser", CheckType.SEND);

      // a faster, concurrent check already wrote the current entry at epoch 5
      securityStore.addAuthorizationCacheEntry(5, currentAddress, key);

      // a slow check's write-back arrives late, tagged with an older epoch
      securityStore.addAuthorizationCacheEntry(3, staleAddress, key);

      SecurityStoreImpl.AuthorizationCacheEntry entry = securityStore.getAuthorizationCache().asMap().get(key);
      assertEquals(5, entry.epoch(), "the stale write-back must not regress the current entry's epoch");
      assertTrue(entry.addresses().contains(currentAddress));
      assertFalse(entry.addresses().contains(staleAddress), "the stale write-back must not be merged into a newer entry");
   }

   private static SecurityAuth getSecurityAuth(String user, String password) {
      SecurityAuth session = Mockito.mock(SecurityAuth.class);
      Mockito.when(session.getUsername()).thenReturn(user);
      Mockito.when(session.getPassword()).thenReturn(password);
      Mockito.when(session.getRemotingConnection()).thenReturn(Mockito.mock(RemotingConnection.class));
      return session;
   }
}
