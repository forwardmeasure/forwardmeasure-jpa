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
package com.forwardmeasure.jpa.asynctask.model;

import com.forwardmeasure.platform.retry.Backoff;
import com.forwardmeasure.platform.retry.DependencyRetry;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;

/**
 * How often, and how far apart, an asynchronous task's attempt is made again after it failed for a
 * reason a later attempt may not meet (a dependency failing or unreachable: {@code markFailed}).
 * The number of attempts, the first included, is the platform's dependency-retry setting ({@value
 * DependencyRetry#ATTEMPTS}, 10 unless set); after the last, the task ends failed with {@value
 * #DEPENDENCY_UNAVAILABLE} and a person resumes it ({@code AsyncTaskService.resume}). The wait
 * before each further attempt is this store's own back-off, under the prefix {@value #PREFIX}:
 * {@value #PREFIX}{@code _INITIAL_BACKOFF} ({@code PT30S}), {@code _MAXIMUM_BACKOFF} ({@code
 * PT1H}), {@code _MULTIPLIER} ({@code 4}) and {@code _JITTER} ({@code 0}): a whole task is
 * attempted again on a scale of minutes, not the seconds of one call. A value that cannot be used
 * is refused when the service starts, naming the variable ({@link
 * com.forwardmeasure.platform.retry.RetrySettingRefused}).
 */
public record AsyncTaskRetryPolicy(int attempts, Backoff backoff) {

  /** The prefix of the task store's back-off variables. */
  public static final String PREFIX = "FORWARDMEASURE_ASYNC_TASK_RETRY";

  /** The error code of a task whose last attempt failed on a dependency. */
  public static final String DEPENDENCY_UNAVAILABLE = "dependency-unavailable";

  /** The waits when unset: 30 seconds, four times longer after each further attempt, an hour. */
  public static final Backoff DEFAULT_BACKOFF =
      new Backoff(Duration.ofSeconds(30), Duration.ofHours(1), 4, 0);

  /** The policy when no variable is set. */
  public static final AsyncTaskRetryPolicy DEFAULTS =
      new AsyncTaskRetryPolicy(DependencyRetry.DEFAULT_ATTEMPTS, DEFAULT_BACKOFF);

  public AsyncTaskRetryPolicy {
    if (attempts < 1) throw new IllegalArgumentException("attempts must be at least 1");
    Objects.requireNonNull(backoff, "backoff");
  }

  /**
   * The policy {@code environment} gives.
   *
   * @throws com.forwardmeasure.platform.retry.RetrySettingRefused naming the variable, when a value
   *     cannot be used
   */
  public static AsyncTaskRetryPolicy fromEnvironment(Function<String, String> environment) {
    return new AsyncTaskRetryPolicy(
        DependencyRetry.fromEnvironment(environment).attempts(),
        Backoff.fromEnvironment(environment, PREFIX, DEFAULT_BACKOFF));
  }

  /** The policy {@code environment} gives. */
  public static AsyncTaskRetryPolicy fromEnvironment(Map<String, String> environment) {
    Objects.requireNonNull(environment, "environment");
    return fromEnvironment((Function<String, String>) environment::get);
  }

  /**
   * The policy this process's environment gives, read once.
   *
   * @throws com.forwardmeasure.platform.retry.RetrySettingRefused naming the variable, when a value
   *     cannot be used
   */
  public static AsyncTaskRetryPolicy configured() {
    AsyncTaskRetryPolicy policy = configured;
    if (policy == null) {
      // Read again until it can be used: a refused value is refused, by its type, on every use.
      policy = fromEnvironment(System::getenv);
      configured = policy;
    }
    return policy;
  }

  private static volatile AsyncTaskRetryPolicy configured;

  /** The wait before the attempt after {@code attempts} attempts, the last of which failed. */
  public Duration delayAfter(int attempts) {
    return backoff.jittered(Math.max(1, attempts), ThreadLocalRandom.current().nextDouble());
  }
}
