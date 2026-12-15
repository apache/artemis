/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.activemq.artemis.core.server.management;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import javax.management.MalformedObjectNameException;
import javax.management.ObjectName;

import java.util.Set;

public class JMXAccessControlListTest {

   @Test
   public void testBasicDomain() throws MalformedObjectNameException {
      JMXAccessControlList controlList = new JMXAccessControlList();
      controlList.addToAllowList("org.myDomain", null);
      controlList.addToAllowList("org.myDomain.foo", null);
      assertTrue(controlList.isInAllowList(new ObjectName("org.myDomain:*")));
      assertTrue(controlList.isInAllowList(new ObjectName("org.myDomain.foo:*")));
      assertFalse(controlList.isInAllowList(new ObjectName("org.myDomain.bar:*")));
   }

   @Test
   public void testBasicDomainWithProperty() throws MalformedObjectNameException {
      JMXAccessControlList controlList = new JMXAccessControlList();
      controlList.addToAllowList("org.myDomain", "type=foo");
      controlList.addToAllowList("org.myDomain.foo", "type=bar");
      assertFalse(controlList.isInAllowList(new ObjectName("org.myDomain:*")));
      assertFalse(controlList.isInAllowList(new ObjectName("org.myDomain.foo:*")));
      assertFalse(controlList.isInAllowList(new ObjectName("org.myDomain.bar:*")));
      assertFalse(controlList.isInAllowList(new ObjectName("org.myDomain:subType=foo")));

      assertTrue(controlList.isInAllowList(new ObjectName("org.myDomain:type=foo")));
      assertTrue(controlList.isInAllowList(new ObjectName("org.myDomain:subType=bar,type=foo")));
   }

   @Test
   public void testBasicDomainWithWildCardProperty() throws MalformedObjectNameException {
      JMXAccessControlList controlList = new JMXAccessControlList();
      controlList.addToAllowList("org.myDomain", "type=*");
      assertFalse(controlList.isInAllowList(new ObjectName("org.myDomain:*")));
      assertFalse(controlList.isInAllowList(new ObjectName("org.myDomain.foo:*")));
      assertFalse(controlList.isInAllowList(new ObjectName("org.myDomain.bar:*")));
      assertTrue(controlList.isInAllowList(new ObjectName("org.myDomain:type=foo")));
   }

   @Test
   public void testWildcardDomain() throws MalformedObjectNameException {
      JMXAccessControlList controlList = new JMXAccessControlList();
      controlList.addToAllowList("*", null);
      assertTrue(controlList.isInAllowList(new ObjectName("org.myDomain:*")));
      assertTrue(controlList.isInAllowList(new ObjectName("org.myDomain.foo:*")));
   }

   @Test
   public void testWildcardDomainWithProperty() throws MalformedObjectNameException {
      JMXAccessControlList controlList = new JMXAccessControlList();
      controlList.addToAllowList("*", "type=foo");
      controlList.addToAllowList("org.myDomain.foo", "type=bar");
      assertFalse(controlList.isInAllowList(new ObjectName("org.myDomain:*")));
      assertFalse(controlList.isInAllowList(new ObjectName("org.myDomain.foo:*")));
      assertTrue(controlList.isInAllowList(new ObjectName("org.myDomain.foo:type=bar")));
      assertFalse(controlList.isInAllowList(new ObjectName("org.myDomain.foo:type=foo")));
      assertFalse(controlList.isInAllowList(new ObjectName("org.myDomain.bar:*")));
      assertFalse(controlList.isInAllowList(new ObjectName("org.myDomain:subType=foo")));

      assertTrue(controlList.isInAllowList(new ObjectName("org.myDomain:type=foo")));
      assertTrue(controlList.isInAllowList(new ObjectName("org.myDomain:subType=bar,type=foo")));
   }

   @Test
   public void testAllowListEntryAddedAfterLookup() throws MalformedObjectNameException {
      JMXAccessControlList controlList = new JMXAccessControlList();
      ObjectName objectName = new ObjectName("org.myDomain:type=foo");

      assertFalse(controlList.isInAllowList(objectName));

      controlList.addToAllowList("org.myDomain", "type=foo");

      assertTrue(controlList.isInAllowList(objectName));
   }

   @Test
   public void testAllowListWildcardDomainEntryAddedAfterLookup() throws MalformedObjectNameException {
      JMXAccessControlList controlList = new JMXAccessControlList();
      ObjectName objectName = new ObjectName("org.myDomain:type=foo");

      controlList.addToAllowList("org.otherDomain", "type=foo");
      assertFalse(controlList.isInAllowList(objectName));

      // a WILDCARD domain entry changes the answer for object names in every other domain
      controlList.addToAllowList("*", "type=foo");

      assertTrue(controlList.isInAllowList(objectName));
   }

   @Test
   public void testBasicRole() throws MalformedObjectNameException {
      JMXAccessControlList controlList = new JMXAccessControlList();
      controlList.addToRoleAccess("org.myDomain", null, "listSomething", "admin");
      assertTrue(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:*"), "listSomething", Set.of("admin")));
      assertFalse(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:*"), "listSomething", Set.of("view")));
   }

   @Test
   public void testBasicRoleWithKey() throws MalformedObjectNameException {
      JMXAccessControlList controlList = new JMXAccessControlList();
      controlList.addToRoleAccess("org.myDomain", "type=foo", "listSomething", "admin");
      controlList.addToRoleAccess("org.myDomain", null, "listSomething", "view");

      assertTrue(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:type=foo"), "listSomething", Set.of("admin")));
      assertFalse(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:type=foo"), "listSomething", Set.of("view")));
   }

   @Test
   public void testBasicRoleWithKeyContainingQuotes() throws MalformedObjectNameException {
      JMXAccessControlList controlList = new JMXAccessControlList();
      controlList.addToRoleAccess("org.myDomain", "type=foo", "listSomething", "admin");
      controlList.addToRoleAccess("org.myDomain", null, "listSomething", "view");

      assertTrue(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:type=\"foo\""), "listSomething", Set.of("admin")));
      assertFalse(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:type=\"foo\""), "listSomething", Set.of("view")));
   }

   @Test
   public void testBasicRoleWithWildcardKey() throws MalformedObjectNameException {
      JMXAccessControlList controlList = new JMXAccessControlList();
      controlList.addToRoleAccess("org.myDomain", "type=*", "listSomething", "admin");
      controlList.addToRoleAccess("org.myDomain", null, "listSomething", "view");

      assertTrue(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:type=foo"), "listSomething", Set.of("admin")));
      assertFalse(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:type=foo"), "listSomething", Set.of("view")));
   }

   @Test
   public void testBasicRoleWithWildcardInKey() throws MalformedObjectNameException {
      JMXAccessControlList controlList = new JMXAccessControlList();
      controlList.addToRoleAccess("org.myDomain", "type=foo*", "listSomething", "update");
      controlList.addToRoleAccess("org.myDomain", "type=bar*", "listSomething", "browse");
      controlList.addToRoleAccess("org.myDomain", "type=foo.bar*", "listSomething", "admin");
      controlList.addToRoleAccess("org.myDomain", null, "listSomething", "view");

      assertTrue(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:type=foo.bar.test"), "listSomething", Set.of("admin")));
      assertFalse(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:type=foo.bar.test"), "listSomething", Set.of("view", "update", "browse")));

      assertTrue(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:type=bar.test"), "listSomething", Set.of("browse")));
      assertFalse(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:type=bar.test"), "listSomething", Set.of("view", "update", "admin")));
   }

   @Test
   public void testAuthorize_RegexMetacharactersInKeyKeepRegexSemantics() throws MalformedObjectNameException {
      /*
       * A configured key is evaluated as a regex against the whole "name=value" string, so regex
       * metacharacters in it stay live. Bucketing must not quietly turn these into literals.
       */
      JMXAccessControlList dot = new JMXAccessControlList();
      dot.addToRoleAccess("org.myDomain", "type=a.b", "listSomething", "admin");
      assertTrue(dot.authorizeUserForMethod(new ObjectName("org.myDomain:type=axb"), "listSomething", Set.of("admin")));
      assertTrue(dot.authorizeUserForMethod(new ObjectName("org.myDomain:type=a.b"), "listSomething", Set.of("admin")));

      JMXAccessControlList alternation = new JMXAccessControlList();
      alternation.addToRoleAccess("org.myDomain", "type=(foo|bar)", "listSomething", "admin");
      assertTrue(alternation.authorizeUserForMethod(new ObjectName("org.myDomain:type=foo"), "listSomething", Set.of("admin")));
      assertTrue(alternation.authorizeUserForMethod(new ObjectName("org.myDomain:type=bar"), "listSomething", Set.of("admin")));

      JMXAccessControlList plus = new JMXAccessControlList();
      plus.addToRoleAccess("org.myDomain", "type=ab+", "listSomething", "admin");
      assertTrue(plus.authorizeUserForMethod(new ObjectName("org.myDomain:type=abbb"), "listSomething", Set.of("admin")));
   }

   @Test
   public void testAuthorize_LiteralKeyStillMatchesExactly() throws MalformedObjectNameException {
      JMXAccessControlList controlList = new JMXAccessControlList();
      controlList.addToRoleAccess("org.myDomain", "type=foo", "listSomething", "admin");

      assertTrue(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:type=foo"), "listSomething", Set.of("admin")));
      assertFalse(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:type=bar"), "listSomething", Set.of("admin")));
   }

   @Test
   public void testMutipleBasicRoles() throws MalformedObjectNameException {
      JMXAccessControlList controlList = new JMXAccessControlList();
      controlList.addToRoleAccess("org.myDomain", null, "listSomething", "admin", "view", "update");

      assertTrue(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:*"), "listSomething", Set.of("view", "update", "admin")));
   }

   @Test
   public void testBasicRoleWithPrefix() throws MalformedObjectNameException {
      JMXAccessControlList controlList = new JMXAccessControlList();
      controlList.addToRoleAccess("org.myDomain", null, "list*", "admin");

      assertTrue(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:*"), "listSomething", Set.of("admin")));
   }

   @Test
   public void testBasicRoleWithBoth() throws MalformedObjectNameException {
      JMXAccessControlList controlList = new JMXAccessControlList();
      controlList.addToRoleAccess("org.myDomain", null, "listSomething", "admin");
      controlList.addToRoleAccess("org.myDomain", null, "list*", "view");

      assertTrue(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:*"), "listSomething", Set.of("admin")));
      assertFalse(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:*"), "listSomething", Set.of("view")));

      assertTrue(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:*"), "listSomethingMore", Set.of("view")));
      assertFalse(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:*"), "listSomethingMore", Set.of("admin")));
   }

   @Test
   public void testBasicRoleWithDefaultsPrefix() throws MalformedObjectNameException {
      JMXAccessControlList controlList = new JMXAccessControlList();
      controlList.addToDefaultAccess("setSomething", "admin");
      controlList.addToRoleAccess("org.myDomain", null, "list*", "view");

      assertTrue(controlList.authorizeUserForMethod(new ObjectName("org.myDomain.foo:*"), "setSomething", Set.of("admin")));
      assertFalse(controlList.authorizeUserForMethod(new ObjectName("org.myDomain.foo:*"), "setSomething", Set.of("view")));
   }

   @Test
   public void testBasicRoleWithDefaultsWildcardPrefix() throws MalformedObjectNameException {
      JMXAccessControlList controlList = new JMXAccessControlList();
      controlList.addToDefaultAccess("setSomething", "admin");
      controlList.addToDefaultAccess("set*", "admin");
      controlList.addToRoleAccess("org.myDomain", null, "list*", "view");

      assertTrue(controlList.authorizeUserForMethod(new ObjectName("org.myDomain.foo:*"), "setSomethingMore", Set.of("admin")));
      assertFalse(controlList.authorizeUserForMethod(new ObjectName("org.myDomain.foo:*"), "setSomethingMore", Set.of("view")));
   }

   @Test
   public void testBasicRoleWithDefaultscatchAllPrefix() throws MalformedObjectNameException {
      JMXAccessControlList controlList = new JMXAccessControlList();
      controlList.addToDefaultAccess("setSomething", "admin");
      controlList.addToDefaultAccess("*", "admin");
      controlList.addToRoleAccess("org.myDomain", null, "list*", "view");

      assertTrue(controlList.authorizeUserForMethod(new ObjectName("org.myDomain.foo:*"), "setSomethingMore", Set.of("admin")));
      assertFalse(controlList.authorizeUserForMethod(new ObjectName("org.myDomain.foo:*"), "setSomethingMore", Set.of("view")));
   }

   @Test
   public void testKeylessDomain() throws MalformedObjectNameException {
      JMXAccessControlList controlList = new JMXAccessControlList();
      controlList.addToRoleAccess("org.myDomain.foo", null, "list*", "amq", "monitor");
      controlList.addToRoleAccess("org.myDomain.foo", null, "get*", "amq", "monitor");
      controlList.addToRoleAccess("org.myDomain.foo", null, "is*", "amq", "monitor");
      controlList.addToRoleAccess("org.myDomain.foo", null, "set*", "amq");
      controlList.addToRoleAccess("org.myDomain.foo", null, "*", "amq");

      ObjectName withProperty = new ObjectName("org.myDomain.foo:foo=bar");

      assertTrue(controlList.authorizeUserForMethod(withProperty, "listFoo", Set.of("monitor")));
      assertTrue(controlList.authorizeUserForMethod(withProperty, "getFoo", Set.of("monitor")));
      assertTrue(controlList.authorizeUserForMethod(withProperty, "isFoo", Set.of("monitor")));

      assertTrue(controlList.authorizeUserForMethod(withProperty, "setFoo", Set.of("amq")));
      assertFalse(controlList.authorizeUserForMethod(withProperty, "setFoo", Set.of("monitor")));

      assertTrue(controlList.authorizeUserForMethod(withProperty, "createFoo", Set.of("amq")));
      assertFalse(controlList.authorizeUserForMethod(withProperty, "createFoo", Set.of("monitor")));
   }

   @Test
   public void testBareWildcardKey() throws MalformedObjectNameException {
      // no "=" in the pattern
      JMXAccessControlList controlList = new JMXAccessControlList();
      controlList.addToRoleAccess("org.myDomain", "*", "listSomething", "admin");

      assertTrue(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:foo=bar"), "listSomething", Set.of("admin")));
   }

   @Test
   public void testWildcardInKeyName() throws MalformedObjectNameException {
      // wildcard in the part before equal sign
      JMXAccessControlList controlList = new JMXAccessControlList();
      controlList.addToRoleAccess("org.myDomain", "*=bar", "listSomething", "admin");

      assertTrue(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:foo=bar"), "listSomething", Set.of("admin")));
   }

   @Test
   public void testRegexMetacharacterInKeyName() throws MalformedObjectNameException {
      // a regex metacharacter other than '*' before the equal sign must still match
      JMXAccessControlList controlList = new JMXAccessControlList();
      controlList.addToRoleAccess("org.myDomain", "ty.e=bar", "listSomething", "admin");

      assertTrue(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:type=bar"), "listSomething", Set.of("admin")));
   }

   @Test
   public void testLongerWildcardInKeyNameTakesPriority() throws MalformedObjectNameException {
      // longer wildcard matches should have higher priority than the shorter wildcard matches.
      JMXAccessControlList controlList = new JMXAccessControlList();
      controlList.addToRoleAccess("org.myDomain", "type=*", "listSomething", "roleA");
      controlList.addToRoleAccess("org.myDomain", "*=verylongvalue", "listSomething", "roleB");

      assertTrue(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:type=verylongvalue"), "listSomething", Set.of("roleB")));
      assertFalse(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:type=verylongvalue"), "listSomething", Set.of("roleA")));
   }

   @Test
   public void testAuthorize_KeyAddedAfterLookup() throws MalformedObjectNameException {
      JMXAccessControlList controlList = new JMXAccessControlList();
      controlList.addToRoleAccess("org.myDomain", null, "listSomething", "view");

      assertTrue(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:type=foo"), "listSomething", Set.of("view")));

      controlList.addToRoleAccess("org.myDomain", "type=foo", "listSomething", "admin");

      assertTrue(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:type=foo"), "listSomething", Set.of("admin")));
      assertFalse(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:type=foo"), "listSomething", Set.of("view")));
   }

   @Test
   public void testAuthorize_MethodAddedToExistingKeyAfterLookup() throws MalformedObjectNameException {
      JMXAccessControlList controlList = new JMXAccessControlList();
      controlList.addToRoleAccess("org.myDomain", "type=foo", "listSomething", "view");

      ObjectName objectName = new ObjectName("org.myDomain:type=foo");
      assertTrue(controlList.authorizeUserForMethod(objectName, "listSomething", Set.of("view")));
      assertFalse(controlList.authorizeUserForMethod(objectName, "getSomething", Set.of("view")));

      controlList.addToRoleAccess("org.myDomain", "type=foo", "getSomething", "view");

      assertTrue(controlList.authorizeUserForMethod(objectName, "getSomething", Set.of("view")));
   }

   @Test
   public void testManyKeysWithDots() throws MalformedObjectNameException {
      // many keys holding '.' go through the regex patterns, every one of them has to keep resolving correctly
      JMXAccessControlList controlList = new JMXAccessControlList();
      controlList.addToRoleAccess("org.myDomain", null, "listSomething", "domainRole");
      for (int i = 0; i < 1000; i++) {
         controlList.addToRoleAccess("org.myDomain", "address=QUEUE.ADDRESS" + i, "listSomething", "addressRole" + i);
         controlList.addToRoleAccess("org.myDomain", "queue=DLQ.QUEUE.ADDRESS" + i, "listSomething", "queueRole" + i);
      }

      for (int round = 0; round < 2; round++) {
         for (int i = 0; i < 1000; i++) {
            ObjectName address = new ObjectName("org.myDomain:address=\"QUEUE.ADDRESS" + i + "\"");
            assertTrue(controlList.authorizeUserForMethod(address, "listSomething", Set.of("addressRole" + i)));
            assertFalse(controlList.authorizeUserForMethod(address, "listSomething", Set.of("domainRole")));

            ObjectName queue = new ObjectName("org.myDomain:queue=\"DLQ.QUEUE.ADDRESS" + i + "\"");
            assertTrue(controlList.authorizeUserForMethod(queue, "listSomething", Set.of("queueRole" + i)));
            assertFalse(controlList.authorizeUserForMethod(queue, "listSomething", Set.of("addressRole" + i)));
         }
      }

      // '.' is a regex wildcard in keys, so it matches any character
      assertTrue(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:address=QUEUExADDRESS7"), "listSomething", Set.of("addressRole7")));
      // no key matches, fall back to the domain access
      assertTrue(controlList.authorizeUserForMethod(new ObjectName("org.myDomain:address=OTHER"), "listSomething", Set.of("domainRole")));
   }

}
