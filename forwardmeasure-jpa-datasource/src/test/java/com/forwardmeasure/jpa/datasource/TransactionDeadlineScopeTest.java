/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements. See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.forwardmeasure.jpa.datasource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.forwardmeasure.jpa.tenancy.TenantDatabase;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Scope misuse must fail without losing the owning thread's transaction deadline. */
class TransactionDeadlineScopeTest {
  private static final TenantDatabase DATABASE = TenantDatabase.forAlias("deadline-guards");

  @ParameterizedTest
  @MethodSource("invalidTimeouts")
  void invalidDeadlinesDoNotLeaveAnActiveScope(Duration timeout) {
    var failure =
        assertThrows(
            IllegalArgumentException.class, () -> TransactionDeadlineScope.open(DATABASE, timeout));
    assertEquals(
        "Transaction deadline must be between one millisecond and one hour", failure.getMessage());
    try (var scope = TransactionDeadlineScope.open(DATABASE, Duration.ofMillis(1))) {
      // A rejected deadline must not block the next valid scope on this thread.
    }
  }

  private static Stream<Duration> invalidTimeouts() {
    return Stream.of(
        Duration.ZERO,
        Duration.ofNanos(999999),
        Duration.ofMillis(-1),
        Duration.ofHours(1).plusMillis(1));
  }

  @Test
  void nestingIsRejectedAndCloseIsIdempotent() {
    var scope = TransactionDeadlineScope.open(DATABASE, Duration.ofHours(1));
    try (scope) {
      var failure =
          assertThrows(
              IllegalStateException.class,
              () -> TransactionDeadlineScope.open(DATABASE, Duration.ofSeconds(1)));
      assertEquals("A transaction deadline scope is already active", failure.getMessage());
    }
    scope.close();
    try (var next = TransactionDeadlineScope.open(DATABASE, Duration.ofMillis(1))) {
      // Closing twice must not retain the old scope or interfere with a new one.
    }
  }

  @Test
  void aForeignThreadCannotCloseOrRemoveTheOwnersDeadline() throws Exception {
    try (var scope = TransactionDeadlineScope.open(DATABASE, Duration.ofSeconds(5));
        var executor = Executors.newSingleThreadExecutor()) {
      var rejected =
          assertThrows(
              ExecutionException.class,
              () -> executor.submit(scope::close).get(5, TimeUnit.SECONDS));
      var failure = assertInstanceOf(IllegalStateException.class, rejected.getCause());
      assertEquals(
          "Transaction deadline scope must close on its opening thread", failure.getMessage());
      assertThrows(
          IllegalStateException.class,
          () -> TransactionDeadlineScope.open(DATABASE, Duration.ofSeconds(1)));
    }
    try (var next = TransactionDeadlineScope.open(DATABASE, Duration.ofMillis(1))) {
      // The opening thread must still be able to close and replace its scope.
    }
  }
}
