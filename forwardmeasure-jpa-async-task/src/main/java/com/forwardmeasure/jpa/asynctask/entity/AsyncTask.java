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
package com.forwardmeasure.jpa.asynctask.entity;

import com.forwardmeasure.jpa.asynctask.converter.AsyncTaskStatusConverter;
import com.forwardmeasure.jpa.asynctask.converter.AsyncTaskTypeConverter;
import com.forwardmeasure.jpa.asynctask.model.AsyncTaskRetryPolicy;
import com.forwardmeasure.jpa.asynctask.model.AsyncTaskStatus;
import com.forwardmeasure.jpa.asynctask.model.AsyncTaskType;
import com.forwardmeasure.jpa.core.entity.AuditedEntity;
import com.forwardmeasure.jpa.identity.entity.Actor;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Durable state and lifecycle metadata for an asynchronous operation. */
@Entity
@Table(name = "async_task")
@SequenceGenerator(
    name = "async_task_id_generator",
    sequenceName = "async_task_id_seq",
    allocationSize = 1)
@Getter
@Setter
@SuperBuilder
@NoArgsConstructor
@AllArgsConstructor(access = AccessLevel.PROTECTED)
public class AsyncTask extends AuditedEntity<Long> {

  private static final long serialVersionUID = 1L;

  /**
   * The owner of a task that waits for downstream work to report completion. It holds no lease:
   * nothing reclaims it on a clock; the downstream work completes it.
   */
  public static final String DOWNSTREAM_COMPLETION_OWNER = "downstream_completion";

  @Id
  @GeneratedValue(generator = "async_task_id_generator", strategy = GenerationType.SEQUENCE)
  @Column(name = "id")
  private Long id;

  @NotNull
  @Convert(converter = AsyncTaskTypeConverter.class)
  @Column(name = "task_type", nullable = false, length = 50)
  private AsyncTaskType taskType;

  @NotNull
  @Builder.Default
  @Convert(converter = AsyncTaskStatusConverter.class)
  @Column(name = "status", nullable = false, length = 20)
  private AsyncTaskStatus status = AsyncTaskStatus.ACCEPTED;

  @Column(name = "attempt_count", nullable = false)
  private int attemptCount;

  @Column(name = "next_retry_at")
  private OffsetDateTime nextRetryAt;

  @Column(name = "resource_type", length = 50)
  private String resourceType;

  @Column(name = "resource_id")
  private UUID taskResourceId;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "actor_id", referencedColumnName = "id")
  private Actor actor;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "result_payload")
  private Map<String, Object> resultPayload;

  @Column(name = "result_uri")
  private String resultUri;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "progress_payload")
  private Map<String, Object> progressPayload;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "input_payload_json")
  private Map<String, Object> inputPayload;

  @Column(name = "error_code")
  private String errorCode;

  @Column(name = "error_message")
  private String errorMessage;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "error_detail")
  private Map<String, Object> errorDetail;

  /**
   * When this task's record may be deleted. Empty while the task runs; set when it finishes, to the
   * finish time plus its type's retention, unless a later time was already set. Never ends work.
   */
  @Column(name = "expires_at")
  private OffsetDateTime expiresAt;

  @Column(name = "started_at")
  private OffsetDateTime startedAt;

  @Column(name = "completed_at")
  private OffsetDateTime completedAt;

  @Column(name = "processing_owner")
  private String processingOwner;

  @Column(name = "processing_lease_expires_at")
  private OffsetDateTime processingLeaseExpiresAt;

  @Column(name = "idempotency_key")
  private String idempotencyKey;

  @Column(name = "idempotency_fingerprint")
  private String idempotencyFingerprint;

  @Column(name = "dispatch_topic_path", length = 255)
  private String dispatchTopicPath;

  @Column(name = "dispatch_event_type", length = 255)
  private String dispatchEventType;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "invocation_metadata_json")
  @Builder.Default
  private Map<String, Object> invocationMetadata = new LinkedHashMap<>();

  public boolean isPending() {
    return status == AsyncTaskStatus.ACCEPTED;
  }

  public boolean isProcessing() {
    return status == AsyncTaskStatus.PROCESSING;
  }

  public boolean isCompleted() {
    return status == AsyncTaskStatus.COMPLETED;
  }

  public boolean isFailed() {
    return status == AsyncTaskStatus.FAILED;
  }

  public boolean isCancelled() {
    return status == AsyncTaskStatus.CANCELLED;
  }

  public boolean isTerminal() {
    return status != null && status.isTerminal();
  }

  public boolean isRetryable() {
    return status == AsyncTaskStatus.ACCEPTED && attemptCount > 0 && nextRetryAt != null;
  }

  public void markProcessing() {
    markProcessing(null, null);
  }

  public void markProcessing(String owner, OffsetDateTime leaseExpiresAt) {
    requireStatus(AsyncTaskStatus.ACCEPTED, "start processing");
    status = AsyncTaskStatus.PROCESSING;
    attemptCount++;
    nextRetryAt = null;
    processingOwner = owner;
    processingLeaseExpiresAt = leaseExpiresAt;
    if (startedAt == null) {
      startedAt = now();
    }
    if (resourceType == null && taskType != null) {
      resourceType = taskType.resourceType();
    }
  }

  public void markCompleted(Map<String, Object> payload) {
    requireStatus(AsyncTaskStatus.PROCESSING, "complete");
    status = AsyncTaskStatus.COMPLETED;
    finish();
    resultPayload = copy(payload);
    resultUri = null;
    clearProcessingLease();
  }

  /** Completes with an implementation-neutral object-storage URI. */
  public void markCompletedWithUri(String uri) {
    requireStatus(AsyncTaskStatus.PROCESSING, "complete");
    if (uri == null || uri.isBlank()) {
      throw new IllegalArgumentException("uri must not be blank");
    }
    status = AsyncTaskStatus.COMPLETED;
    finish();
    resultUri = uri;
    resultPayload = null;
    clearProcessingLease();
  }

  public void markProgress(Map<String, Object> payload) {
    requireActive("record progress");
    if (payload == null || payload.isEmpty()) {
      progressPayload = null;
      return;
    }
    Map<String, Object> progress =
        progressPayload == null ? new LinkedHashMap<>() : new LinkedHashMap<>(progressPayload);
    progress.putAll(payload);
    progressPayload = progress;
  }

  public void deferCompletion(Map<String, Object> payload) {
    requireStatus(AsyncTaskStatus.PROCESSING, "defer completion");
    status = AsyncTaskStatus.PROCESSING;
    Map<String, Object> progress =
        progressPayload == null ? new LinkedHashMap<>() : new LinkedHashMap<>(progressPayload);
    if (payload != null) {
      progress.putAll(payload);
    }
    progress.put("phase", "AWAITING_DOWNSTREAM_PROCESSING");
    progress.putIfAbsent("records_materialized", 0L);
    progress.putIfAbsent("work_units_completed", 0L);
    progressPayload = progress;
    processingOwner = DOWNSTREAM_COMPLETION_OWNER;
    processingLeaseExpiresAt = null;

    long expected = numberValue(progress.get("work_units_expected"), -1L);
    long completed = numberValue(progress.get("work_units_completed"), 0L);
    if (expected >= 0L && completed >= expected) {
      progress.put("phase", "COMPLETED");
      markCompleted(progress);
    }
  }

  /**
   * Records an attempt that failed for a reason a later attempt may not meet (a dependency failing
   * or unreachable), with this process's {@link AsyncTaskRetryPolicy#configured() retry policy}. A
   * failure that can never succeed is {@link #markFailedPermanently}.
   */
  public void markFailed(String code, String summary, Map<String, Object> detail) {
    markFailed(code, summary, detail, null);
  }

  /**
   * As {@link #markFailed(String, String, Map)}, scheduling the next attempt after {@code
   * retryDelay}, or after the policy's back-off when it is {@code null}.
   */
  public void markFailed(
      String code, String summary, Map<String, Object> detail, Duration retryDelay) {
    markFailed(code, summary, detail, retryDelay, AsyncTaskRetryPolicy.configured());
  }

  /**
   * Records an attempt that failed for a reason a later attempt may not meet. Before the policy's
   * last attempt the task is scheduled again, after {@code retryDelay} or, when it is {@code null},
   * after the policy's back-off. After the last it ends failed with {@link
   * AsyncTaskRetryPolicy#DEPENDENCY_UNAVAILABLE}: the attempt's own code, summary and detail are
   * kept in its detail ({@code failed_code}, {@code attempts}), and a person may {@link #resume}
   * it.
   */
  public void markFailed(
      String code,
      String summary,
      Map<String, Object> detail,
      Duration retryDelay,
      AsyncTaskRetryPolicy policy) {
    requireStatus(AsyncTaskStatus.PROCESSING, "fail");
    if (retryDelay != null && retryDelay.isNegative()) {
      throw new IllegalArgumentException("retryDelay must not be negative");
    }
    if (policy == null) throw new IllegalArgumentException("policy must not be null");
    if (attemptCount >= policy.attempts()) {
      Map<String, Object> exhausted = new LinkedHashMap<>();
      if (detail != null) exhausted.putAll(detail);
      exhausted.put("failed_code", code);
      exhausted.put("attempts", attemptCount);
      recordFailure(AsyncTaskRetryPolicy.DEPENDENCY_UNAVAILABLE, summary, exhausted);
      nextRetryAt = null;
      status = AsyncTaskStatus.FAILED;
      finish();
      return;
    }
    recordFailure(code, summary, detail);
    nextRetryAt = now().plus(retryDelay == null ? policy.delayAfter(attemptCount) : retryDelay);
    status = AsyncTaskStatus.ACCEPTED;
  }

  /** Whether the task ended failed after its last attempt failed on a dependency. */
  public boolean isDependencyUnavailable() {
    return status == AsyncTaskStatus.FAILED
        && AsyncTaskRetryPolicy.DEPENDENCY_UNAVAILABLE.equals(errorCode);
  }

  /**
   * Resumes a task that ended failed after its last attempt failed on a dependency: it is accepted
   * again and due at once, with a whole new set of attempts. Its last failure stays recorded until
   * the next attempt reports. An expiry the task was stored with (one later than its finish plus
   * its type's retention, or any expiry of a task with no type) is kept; the retention its finish
   * set is dropped, so the task has no expiry of its own while it runs again. Any other task cannot
   * be resumed.
   *
   * @throws IllegalStateException when the task did not end {@link #isDependencyUnavailable()}
   */
  public void resume() {
    if (!isDependencyUnavailable()) {
      throw new IllegalStateException(
          "Cannot resume task in state "
              + status
              + (errorCode == null ? "" : " (" + errorCode + ")")
              + "; only a task whose dependency was unavailable can be resumed");
    }
    if (!expiryWasStoredWithTheTask()) {
      expiresAt = null;
    }
    status = AsyncTaskStatus.ACCEPTED;
    attemptCount = 0;
    nextRetryAt = now();
    completedAt = null;
  }

  /**
   * Whether the expiry is one the task was stored with rather than the retention its finish set.
   * {@link #finish()} keeps an expiry later than the finish plus the retention and otherwise sets
   * exactly that sum, so an expiry later than the sum was stored with the task. An earlier stored
   * expiry that the finish replaced is never needed again: the next finish is later still, and
   * expired records are deleted only once finished.
   */
  private boolean expiryWasStoredWithTheTask() {
    if (expiresAt == null) return false;
    if (taskType == null || completedAt == null) return true;
    return expiresAt.isAfter(completedAt.plusSeconds(taskType.retentionSeconds()));
  }

  /** Ends the task as failed: the failure is one no further attempt can change. */
  public void markFailedPermanently(String code, String summary, Map<String, Object> detail) {
    requireStatus(AsyncTaskStatus.PROCESSING, "fail");
    recordFailure(code, summary, detail);
    nextRetryAt = null;
    status = AsyncTaskStatus.FAILED;
    finish();
  }

  private void recordFailure(String code, String summary, Map<String, Object> detail) {
    errorCode = code;
    errorMessage = summary;
    errorDetail = copy(detail);
    clearProcessingLease();
  }

  public void markCancelled() {
    requireActive("cancel");
    status = AsyncTaskStatus.CANCELLED;
    finish();
    clearProcessingLease();
  }

  public void markSkipped() {
    requireActive("skip");
    status = AsyncTaskStatus.SKIPPED;
    finish();
    clearProcessingLease();
  }

  public boolean processingLeaseExpired(OffsetDateTime timestamp) {
    return status == AsyncTaskStatus.PROCESSING
        && !DOWNSTREAM_COMPLETION_OWNER.equals(processingOwner)
        && (processingLeaseExpiresAt == null || !processingLeaseExpiresAt.isAfter(timestamp));
  }

  public boolean extendProcessingLease(String owner, OffsetDateTime leaseExpiresAt) {
    if (status != AsyncTaskStatus.PROCESSING
        || processingOwner == null
        || !processingOwner.equals(owner)) {
      return false;
    }
    processingLeaseExpiresAt = leaseExpiresAt;
    return true;
  }

  /** Stamps the finish time and keeps the record for its type's retention from then. */
  private void finish() {
    completedAt = now();
    if (taskType != null) {
      OffsetDateTime retainedUntil = completedAt.plusSeconds(taskType.retentionSeconds());
      if (expiresAt == null || expiresAt.isBefore(retainedUntil)) {
        expiresAt = retainedUntil;
      }
    }
  }

  private void clearProcessingLease() {
    processingOwner = null;
    processingLeaseExpiresAt = null;
  }

  private void requireActive(String transition) {
    if (status != AsyncTaskStatus.ACCEPTED && status != AsyncTaskStatus.PROCESSING) {
      throw new IllegalStateException("Cannot " + transition + " task in state " + status);
    }
  }

  private void requireStatus(AsyncTaskStatus required, String transition) {
    if (status != required) {
      throw new IllegalStateException(
          "Cannot " + transition + " task in state " + status + "; required state is " + required);
    }
  }

  private static OffsetDateTime now() {
    return OffsetDateTime.now(ZoneOffset.UTC);
  }

  private static Map<String, Object> copy(Map<String, Object> value) {
    return value == null ? null : new LinkedHashMap<>(value);
  }

  private static long numberValue(Object value, long fallback) {
    return value instanceof Number number ? number.longValue() : fallback;
  }
}
