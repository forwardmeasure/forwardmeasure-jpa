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

import java.util.Objects;

/**
 * Stable metadata for an asynchronous task type and how long a finished task's record is kept.
 * Nothing here limits running work: a task is retried until it succeeds, fails permanently or is
 * cancelled.
 */
public record AsyncTaskTypeDefinition(String value, String resourceType, long retentionSeconds) {

  /** A finished task's record is kept for seven days after it finished. */
  public static final long DEFAULT_RETENTION_SECONDS = 7L * 24 * 60 * 60;

  public AsyncTaskTypeDefinition {
    requireText(value, "value");
    requireText(resourceType, "resourceType");
    if (value.length() > 50 || !value.matches("[a-z][a-z0-9_]*")) {
      throw new IllegalArgumentException("value must be snake_case and at most 50 characters");
    }
    if (resourceType.length() > 50) {
      throw new IllegalArgumentException("resourceType must be at most 50 characters");
    }
    if (retentionSeconds <= 0) {
      throw new IllegalArgumentException("retentionSeconds must be greater than zero");
    }
  }

  public static AsyncTaskTypeDefinition of(String value, String resourceType) {
    return new AsyncTaskTypeDefinition(value, resourceType, DEFAULT_RETENTION_SECONDS);
  }

  public static AsyncTaskTypeDefinition of(
      String value, String resourceType, long retentionSeconds) {
    return new AsyncTaskTypeDefinition(value, resourceType, retentionSeconds);
  }

  private static void requireText(String value, String field) {
    Objects.requireNonNull(value, field);
    if (value.isBlank()) {
      throw new IllegalArgumentException(field + " must not be blank");
    }
  }
}
