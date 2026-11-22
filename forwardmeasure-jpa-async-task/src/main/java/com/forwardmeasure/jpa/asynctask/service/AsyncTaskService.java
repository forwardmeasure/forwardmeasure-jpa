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
package com.forwardmeasure.jpa.asynctask.service;

import com.forwardmeasure.jpa.asynctask.entity.AsyncTask;
import com.forwardmeasure.jpa.asynctask.model.AsyncTaskStatus;
import com.forwardmeasure.jpa.asynctask.model.AsyncTaskType;
import com.forwardmeasure.jpa.core.service.AuditedEntityService;
import com.forwardmeasure.jpa.identity.entity.Actor;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Application-facing asynchronous task lifecycle operations. */
public interface AsyncTaskService extends AuditedEntityService<AsyncTask, Long> {

  Optional<AsyncTask> findByUuidForUpdate(UUID uuid);

  List<AsyncTask> findByResource(String resourceType, UUID resourceId);

  List<AsyncTask> findByResourceAndStatus(
      String resourceType, UUID resourceId, AsyncTaskStatus status);

  List<AsyncTask> findRetryable(String taskType, int limit);

  List<AsyncTask> findDispatchableRetries(int limit);

  List<AsyncTask> findExpiredProcessingLeases(int limit);

  Optional<AsyncTask> findByIdempotencyKey(String key);

  Optional<AsyncTask> findByIdempotencyFingerprint(String fingerprint);

  List<AsyncTask> listTasks(
      AsyncTaskStatus status, String taskType, String resourceType, int page, int pageSize);

  long countTasks(AsyncTaskStatus status, String taskType, String resourceType);

  List<AsyncTask> listByResourceId(UUID resourceId, AsyncTaskStatus status, int page, int pageSize);

  long countByResourceId(UUID resourceId, AsyncTaskStatus status);

  AsyncTask createTask(AsyncTaskType taskType, UUID resourceId, Actor actor);

  AsyncTask createTask(AsyncTaskType taskType, UUID resourceId, Actor actor, String idempotencyKey);

  AsyncTask createTask(
      AsyncTaskType taskType,
      UUID resourceId,
      Actor actor,
      String idempotencyKey,
      String idempotencyFingerprint);

  int cancelByResource(String resourceType, UUID resourceId);

  long deleteByResource(String resourceType, UUID resourceId);

  long deleteExpired();

  Optional<AsyncTask> markProcessing(UUID taskId);

  Optional<AsyncTask> markProcessing(
      UUID taskId, String processingOwner, OffsetDateTime leaseExpiresAt);

  Optional<AsyncTask> markCompleted(UUID taskId, Map<String, Object> payload);

  Optional<AsyncTask> markCompletedWithUri(UUID taskId, String uri);

  Optional<AsyncTask> deferCompletion(UUID taskId, Map<String, Object> payload);

  Optional<AsyncTask> markProgress(UUID taskId, Map<String, Object> payload);

  /**
   * Records an attempt that failed on a dependency; the task is attempted again, up to the retry
   * policy's attempts ({@link com.forwardmeasure.jpa.asynctask.model.AsyncTaskRetryPolicy}), then
   * ends failed as dependency-unavailable, which {@link #resume} undoes.
   */
  Optional<AsyncTask> markFailed(
      UUID taskId, String errorCode, String errorSummary, Map<String, Object> errorDetail);

  /** Ends the task as failed: a failure no further attempt can change. */
  Optional<AsyncTask> markFailedPermanently(
      UUID taskId, String errorCode, String errorSummary, Map<String, Object> errorDetail);

  Optional<AsyncTask> markFailed(
      UUID taskId,
      String errorCode,
      String errorSummary,
      Map<String, Object> errorDetail,
      Duration retryDelay);

  /**
   * Resumes a task that ended failed because its dependency was unavailable after its last attempt:
   * it is accepted again, due at once, with a whole new set of attempts.
   *
   * @throws IllegalStateException when the task did not end so
   */
  Optional<AsyncTask> resume(UUID taskId);

  boolean extendProcessingLease(UUID taskId, String processingOwner, OffsetDateTime leaseExpiresAt);

  Optional<AsyncTask> markCancelled(UUID taskId);
}
