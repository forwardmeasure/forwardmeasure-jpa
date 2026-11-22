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
package com.forwardmeasure.jpa.asynctask;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.forwardmeasure.jpa.asynctask.model.AsyncTaskRetryPolicy;
import com.forwardmeasure.platform.retry.DependencyRetry;
import com.forwardmeasure.platform.retry.RetrySettingRefused;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class AsyncTaskRetryPolicyTest {
  @Test
  void unsetThePlatformsAttemptsAndTheStoresDocumentedBackOff() {
    var policy = AsyncTaskRetryPolicy.fromEnvironment(Map.of());
    assertEquals(AsyncTaskRetryPolicy.DEFAULTS, policy);
    assertEquals(10, policy.attempts());
    assertEquals(
        List.of(
            Duration.ofSeconds(30),
            Duration.ofMinutes(2),
            Duration.ofMinutes(8),
            Duration.ofMinutes(32),
            Duration.ofHours(1),
            Duration.ofHours(1)),
        IntStream.rangeClosed(1, 6).mapToObj(policy::delayAfter).toList());
  }

  @Test
  void everyValueIsReadFromItsVariable() {
    var policy =
        AsyncTaskRetryPolicy.fromEnvironment(
            Map.of(
                DependencyRetry.ATTEMPTS,
                "4",
                AsyncTaskRetryPolicy.PREFIX + "_INITIAL_BACKOFF",
                "PT5S",
                AsyncTaskRetryPolicy.PREFIX + "_MAXIMUM_BACKOFF",
                "PT20S",
                AsyncTaskRetryPolicy.PREFIX + "_MULTIPLIER",
                "3"));
    assertEquals(4, policy.attempts());
    assertEquals(
        List.of(Duration.ofSeconds(5), Duration.ofSeconds(15), Duration.ofSeconds(20)),
        IntStream.rangeClosed(1, 3).mapToObj(policy::delayAfter).toList());
  }

  @Test
  void aValueThatCannotBeUsedIsRefusedNamingItsVariable() {
    for (var entry :
        List.of(
            Map.entry(DependencyRetry.ATTEMPTS, "0"),
            Map.entry(AsyncTaskRetryPolicy.PREFIX + "_INITIAL_BACKOFF", "thirty"),
            Map.entry(AsyncTaskRetryPolicy.PREFIX + "_MULTIPLIER", "0.5"))) {
      var refused =
          assertThrows(
              RetrySettingRefused.class,
              () -> AsyncTaskRetryPolicy.fromEnvironment(Map.of(entry.getKey(), entry.getValue())));
      assertEquals(entry.getKey(), refused.setting());
    }
  }
}
