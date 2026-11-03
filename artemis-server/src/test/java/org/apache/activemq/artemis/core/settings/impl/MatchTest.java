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

package org.apache.activemq.artemis.core.settings.impl;

import java.time.Duration;
import java.util.function.Predicate;

import org.apache.activemq.artemis.core.config.WildcardConfiguration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class MatchTest {

   @Test
   public void predicateTestAnyChildDefault() {
      predicateTestAnyChild(WildcardConfiguration.DEFAULT_WILDCARD_CONFIGURATION.getAnyWords());
   }

   @Test
   public void predicateTestAnyChildDollar() {
      predicateTestAnyChild('$');
   }

   private void predicateTestAnyChild(char anyWords) {

      final Match<?> underTest = new Match<>("test." + anyWords, null, new WildcardConfiguration().setAnyWords(anyWords));
      final Predicate<String> predicate = underTest.getPattern().asPredicate();

      assertTrue(predicate.test("test"));
      assertTrue(predicate.test("test.A"));
      assertTrue(predicate.test("test.A.B"));

      assertFalse(predicate.test("testing.A"));
   }

   @Test
   public void predicateTestAnyWord() {

      final Match<?> underTest = new Match<>("test.*", null, new WildcardConfiguration());
      final Predicate<String> predicate = underTest.getPattern().asPredicate();

      assertTrue(predicate.test("test.A"));

      assertFalse(predicate.test("testing.A"));
      assertFalse(predicate.test("test"));
      assertFalse(predicate.test("test.A.B"));
   }

   @Test
   public void testDollarMatching() {
      final Match<?> underTest = new Match<>("$test.#", null, new WildcardConfiguration());
      final Predicate<String> predicate = underTest.getPattern().asPredicate();

      assertTrue(predicate.test("$test"));
      assertTrue(predicate.test("$test.A"));
      assertTrue(predicate.test("$test.A.B"));

      assertFalse(predicate.test("$testing.A"));
   }

   @Test
   public void testAnyChildMatchScalesLinearly() {
      final String address = "activemq.management";
      final Match<?> underTest = new Match<>(address + ".#", null, WildcardConfiguration.DEFAULT_WILDCARD_CONFIGURATION);

      // A linear matcher resolves this easily within the timeout; a matcher that backtracks exponentially (e.g. without
      // DOTALL) would take vastly longer than this deadline on an input this size.
      assertTimeoutPreemptively(Duration.ofSeconds(5), () -> attemptMatch(underTest, address, 50_000));
   }

   /**
    * Builds an address which cannot be consumed by {@code .} without {@code DOTALL}, so it never matches and the regex
    * engine must fully explore the wildcard-child group before giving up.
    */
   private static void attemptMatch(final Match<?> match, final String addressPrefix, final int segments) {
      final StringBuilder addressBuilder = new StringBuilder(addressPrefix);
      for (int i = 0; i < segments; i++) {
         addressBuilder.append(".x");
      }
      addressBuilder.append('\n');
      final String address = addressBuilder.toString();

      match.getPattern().matcher(address).matches();
   }
}