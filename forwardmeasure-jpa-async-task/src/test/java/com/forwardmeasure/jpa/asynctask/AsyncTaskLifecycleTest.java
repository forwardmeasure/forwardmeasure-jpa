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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.forwardmeasure.jpa.asynctask.entity.AsyncTask;
import com.forwardmeasure.jpa.asynctask.model.AsyncTaskRetryPolicy;
import com.forwardmeasure.jpa.asynctask.model.AsyncTaskStatus;
import com.forwardmeasure.jpa.asynctask.model.AsyncTaskType;
import com.forwardmeasure.jpa.asynctask.model.AsyncTaskTypeDefinition;
import com.forwardmeasure.jpa.asynctask.model.TaskRetryExhaustion;
import com.forwardmeasure.jpa.asynctask.model.TaskWorkProgress;
import com.forwardmeasure.platform.api.ContractJson;
import com.forwardmeasure.platform.retry.DependencyRetry;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AsyncTaskLifecycleTest {
  private static final String FAILED_CODE = ContractJson.name(TaskRetryExhaustion::getFailedCode);
  private static final String WORK_UNITS_EXPECTED =
      ContractJson.name(TaskWorkProgress::getWorkUnitsExpected);
  private static final String WORK_UNITS_COMPLETED =
      ContractJson.name(TaskWorkProgress::getWorkUnitsCompleted);
  private static final String PHASE = ContractJson.name(TaskWorkProgress::getPhase);

  @Test
  void startsProcessingAndRecordsFirstAttemptAndLease() {
    AsyncTask task = task();
    OffsetDateTime lease = now().plusMinutes(2);

    task.markProcessing("worker-1", lease);

    assertEquals(AsyncTaskStatus.PROCESSING, task.getStatus());
    assertEquals(1, task.getAttemptCount());
    assertEquals("worker-1", task.getProcessingOwner());
    assertEquals(lease, task.getProcessingLeaseExpiresAt());
    assertNotNull(task.getStartedAt());
    assertNull(task.getNextRetryAt());
  }

  /** Three attempts and the store's own back-off, set through the variables. */
  private static final AsyncTaskRetryPolicy THREE_ATTEMPTS =
      AsyncTaskRetryPolicy.fromEnvironment(Map.of(DependencyRetry.ATTEMPTS, "3"));

  @Test
  void aDependencyFailureIsAttemptedUpToTheSettingsAttemptsThenEndsFailedTyped() {
    AsyncTask task = task();
    for (int attempt = 1; attempt <= 2; attempt++) {
      task.markProcessing();
      task.markFailed(
          "STORAGE_UNAVAILABLE",
          "Retry",
          Map.of("attempt", attempt),
          Duration.ZERO,
          THREE_ATTEMPTS);

      assertEquals(AsyncTaskStatus.ACCEPTED, task.getStatus());
      assertTrue(task.isRetryable());
      assertNotNull(task.getNextRetryAt());
      assertNull(task.getProcessingOwner());
    }
    task.markProcessing();
    task.markFailed(
        "STORAGE_UNAVAILABLE",
        "Storage did not answer",
        Map.of("attempt", 3),
        null,
        THREE_ATTEMPTS);

    assertEquals(AsyncTaskStatus.FAILED, task.getStatus());
    assertTrue(task.isDependencyUnavailable());
    assertFalse(task.isRetryable());
    assertNull(task.getNextRetryAt());
    assertNotNull(task.getCompletedAt());
    assertEquals(AsyncTaskRetryPolicy.DEPENDENCY_UNAVAILABLE, task.getErrorCode());
    assertEquals("Storage did not answer", task.getErrorMessage());
    assertEquals(
        Map.of("attempt", 3, FAILED_CODE, "STORAGE_UNAVAILABLE", "attempts", 3),
        task.getErrorDetail());
  }

  @Test
  void aResumedTaskIsDueAtOnceWithAWholeNewSetOfAttemptsAndCompletesOnceTheDependencyAnswers() {
    AsyncTask task = task();
    for (int attempt = 1; attempt <= 3; attempt++) {
      task.markProcessing();
      task.markFailed("STORAGE_UNAVAILABLE", "Retry", Map.of(), Duration.ZERO, THREE_ATTEMPTS);
    }
    assertTrue(task.isDependencyUnavailable());

    task.resume();

    assertEquals(AsyncTaskStatus.ACCEPTED, task.getStatus());
    assertEquals(0, task.getAttemptCount());
    assertFalse(task.getNextRetryAt().isAfter(now()));
    assertNull(task.getCompletedAt());
    assertNull(task.getExpiresAt());
    for (int attempt = 1; attempt <= 2; attempt++) {
      task.markProcessing();
      task.markFailed("STORAGE_UNAVAILABLE", "Retry", Map.of(), Duration.ZERO, THREE_ATTEMPTS);
      assertEquals(AsyncTaskStatus.ACCEPTED, task.getStatus());
    }
    task.markProcessing();
    task.markCompleted(Map.of("stored", true));
    assertEquals(AsyncTaskStatus.COMPLETED, task.getStatus());
  }

  @Test
  void onlyATaskWhoseDependencyWasUnavailableCanBeResumed() {
    AsyncTask permanent = task();
    permanent.markProcessing();
    permanent.markFailedPermanently("INVALID_INPUT", "Refused", Map.of());
    assertThrows(IllegalStateException.class, permanent::resume);

    AsyncTask completed = task();
    completed.markProcessing();
    completed.markCompleted(Map.of());
    assertThrows(IllegalStateException.class, completed::resume);

    AsyncTask running = task();
    running.markProcessing();
    assertThrows(IllegalStateException.class, running::resume);
  }

  @Test
  void theBackOffGrowsToItsCeilingAndNeverOverflows() {
    var manyAttempts =
        AsyncTaskRetryPolicy.fromEnvironment(Map.of(DependencyRetry.ATTEMPTS, "1000"));
    AsyncTask task = task();
    for (int attempt = 1; attempt <= 200; attempt++) {
      task.markProcessing();
      task.markFailed("TEMPORARY", "Retry", Map.of(), null, manyAttempts);
    }

    Duration ceiling = AsyncTaskRetryPolicy.DEFAULT_BACKOFF.maximum();
    assertEquals(AsyncTaskStatus.ACCEPTED, task.getStatus());
    assertTrue(task.getNextRetryAt().isAfter(now().plus(ceiling).minusSeconds(5)));
    assertFalse(task.getNextRetryAt().isAfter(now().plus(ceiling)));
  }

  @Test
  void onlyAPermanentFailureEndsTheTask() {
    AsyncTask task = task();
    task.markProcessing();
    task.markFailed("TEMPORARY", "Retry", Map.of("retryable", true), Duration.ZERO);
    task.markProcessing();

    task.markFailedPermanently("TERMINAL", "Failed", Map.of("reason", "fatal"));

    assertEquals(AsyncTaskStatus.FAILED, task.getStatus());
    assertTrue(task.isTerminal());
    assertFalse(task.isRetryable());
    assertNull(task.getNextRetryAt());
    assertNotNull(task.getCompletedAt());
    assertEquals("TERMINAL", task.getErrorCode());
    assertEquals("Failed", task.getErrorMessage());
    assertEquals(Map.of("reason", "fatal"), task.getErrorDetail());
  }

  @Test
  void aRunningTaskHasNoExpiryAndAFinishedOneIsKeptForItsRetention() {
    AsyncTask task =
        AsyncTask.builder().taskType(RETAINED).status(AsyncTaskStatus.ACCEPTED).build();
    task.markProcessing();
    assertNull(task.getExpiresAt());

    task.markCompleted(Map.of());

    assertEquals(task.getCompletedAt().plusSeconds(3600), task.getExpiresAt());
  }

  @Test
  void aLaterExpiryAlreadySetIsKeptWhenTheTaskFinishes() {
    OffsetDateTime kept = OffsetDateTime.parse("9999-12-31T23:59:59Z");
    AsyncTask task =
        AsyncTask.builder()
            .taskType(RETAINED)
            .status(AsyncTaskStatus.ACCEPTED)
            .expiresAt(kept)
            .build();
    task.markProcessing();

    task.markFailedPermanently("TERMINAL", "Failed", Map.of());

    assertEquals(kept, task.getExpiresAt());
  }

  @Test
  void aResumedTaskKeepsAnExpiryItWasStoredWithAndDropsOnlyItsRetention() {
    OffsetDateTime kept = OffsetDateTime.parse("9999-12-31T23:59:59Z");
    AsyncTask pinned =
        AsyncTask.builder()
            .taskType(RETAINED)
            .status(AsyncTaskStatus.ACCEPTED)
            .expiresAt(kept)
            .build();
    AsyncTask retained =
        AsyncTask.builder().taskType(RETAINED).status(AsyncTaskStatus.ACCEPTED).build();
    AsyncTask untyped =
        AsyncTask.builder().status(AsyncTaskStatus.ACCEPTED).expiresAt(kept).build();
    for (AsyncTask task : new AsyncTask[] {pinned, retained, untyped}) {
      for (int attempt = 1; attempt <= 3; attempt++) {
        task.markProcessing();
        task.markFailed("STORAGE_UNAVAILABLE", "Retry", Map.of(), Duration.ZERO, THREE_ATTEMPTS);
      }
      task.resume();
    }

    assertEquals(kept, pinned.getExpiresAt());
    assertEquals(kept, untyped.getExpiresAt());
    assertNull(retained.getExpiresAt());

    pinned.markProcessing();
    pinned.markCompleted(Map.of());
    assertEquals(kept, pinned.getExpiresAt());
  }

  @Test
  void computesDefaultRetryDelayAndRejectsNegativeDelay() {
    AsyncTask task = task();
    task.markProcessing();
    OffsetDateTime before = now().plusSeconds(29);
    task.markFailed("TEMPORARY", "retry", Map.of());
    OffsetDateTime after = now().plusSeconds(31);

    assertTrue(task.getNextRetryAt().isAfter(before));
    assertTrue(task.getNextRetryAt().isBefore(after));

    task.markProcessing();
    assertThrows(
        IllegalArgumentException.class,
        () -> task.markFailed("INVALID", "negative", Map.of(), Duration.ofSeconds(-1)));
  }

  @Test
  void mergesProgressAndDefensivelyCopiesPayloads() {
    AsyncTask task = task();
    task.markProcessing();
    Map<String, Object> first = new LinkedHashMap<>();
    first.put("records", 2);
    task.markProgress(first);
    first.put("records", 99);
    task.markProgress(Map.of("pages", 3));

    assertEquals(Map.of("records", 2, "pages", 3), task.getProgressPayload());

    task.markProgress(Map.of());
    assertNull(task.getProgressPayload());
  }

  @Test
  void defersCompletionToDownstreamProcessing() {
    AsyncTask task = task();
    task.markProcessing("worker", now().plusMinutes(1));

    task.deferCompletion(Map.of(WORK_UNITS_EXPECTED, 2L));

    assertEquals(AsyncTaskStatus.PROCESSING, task.getStatus());
    assertEquals("AWAITING_DOWNSTREAM_PROCESSING", task.getProgressPayload().get(PHASE));
    assertEquals(0L, task.getProgressPayload().get(WORK_UNITS_COMPLETED));
    assertEquals(AsyncTask.DOWNSTREAM_COMPLETION_OWNER, task.getProcessingOwner());
    assertNull(task.getProcessingLeaseExpiresAt());
    assertFalse(task.processingLeaseExpired(now().plusYears(100)));
  }

  @Test
  void completesDeferredTaskWhenExpectedWorkIsAlreadyComplete() {
    AsyncTask task = task();
    task.markProcessing();

    task.deferCompletion(
        Map.of(
            WORK_UNITS_EXPECTED, 2L,
            WORK_UNITS_COMPLETED, 2L));

    assertEquals(AsyncTaskStatus.COMPLETED, task.getStatus());
    assertEquals("COMPLETED", task.getResultPayload().get(PHASE));
    assertNull(task.getProcessingOwner());
    assertNotNull(task.getCompletedAt());
  }

  @Test
  void completesWithExactlyOneDefensivelyCopiedResultRepresentation() {
    AsyncTask inline = task();
    inline.markProcessing();
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("answer", 42);
    inline.markCompleted(payload);
    payload.put("answer", 99);

    assertEquals(Map.of("answer", 42), inline.getResultPayload());
    assertNull(inline.getResultUri());

    AsyncTask external = task();
    external.markProcessing();
    external.markCompletedWithUri("object://tenant/results/task-1.json");
    assertEquals("object://tenant/results/task-1.json", external.getResultUri());
    assertNull(external.getResultPayload());
  }

  @Test
  void rejectsBlankExternalResultUri() {
    AsyncTask task = task();
    task.markProcessing();

    assertThrows(IllegalArgumentException.class, () -> task.markCompletedWithUri("  "));
  }

  @Test
  void cancelsAcceptedOrProcessingTaskAndClearsLease() {
    AsyncTask accepted = task();
    accepted.markCancelled();
    assertTrue(accepted.isCancelled());
    assertNotNull(accepted.getCompletedAt());

    AsyncTask processing = task();
    processing.markProcessing("worker", now().plusMinutes(1));
    processing.markCancelled();
    assertTrue(processing.isCancelled());
    assertNull(processing.getProcessingOwner());
    assertNull(processing.getProcessingLeaseExpiresAt());
  }

  @Test
  void skipsActiveTaskAndMakesItTerminal() {
    AsyncTask task = task();

    task.markSkipped();

    assertEquals(AsyncTaskStatus.SKIPPED, task.getStatus());
    assertTrue(task.isTerminal());
    assertNotNull(task.getCompletedAt());
  }

  @Test
  void evaluatesAndExtendsLeaseOnlyForOwningWorker() {
    AsyncTask task = task();
    OffsetDateTime originalLease = now().minusSeconds(1);
    task.markProcessing("worker-1", originalLease);

    assertTrue(task.processingLeaseExpired(now()));
    assertFalse(task.extendProcessingLease("worker-2", now().plusMinutes(1)));
    OffsetDateTime extended = now().plusMinutes(2);
    assertTrue(task.extendProcessingLease("worker-1", extended));
    assertEquals(extended, task.getProcessingLeaseExpiresAt());
    assertFalse(task.processingLeaseExpired(now()));
  }

  @Test
  void treatsMissingProcessingLeaseAsExpired() {
    AsyncTask task = task();
    task.markProcessing();

    assertTrue(task.processingLeaseExpired(now()));
  }

  @Test
  void rejectsTransitionsFromTerminalState() {
    AsyncTask task = task();
    task.markProcessing();
    task.markCompleted(Map.of());

    assertThrows(IllegalStateException.class, task::markProcessing);
    assertThrows(IllegalStateException.class, task::markCancelled);
    assertThrows(IllegalStateException.class, task::markSkipped);
    assertThrows(IllegalStateException.class, () -> task.markProgress(Map.of("late", true)));
    assertThrows(IllegalStateException.class, () -> task.markFailed("LATE", "late", Map.of()));
  }

  private static final AsyncTaskType RETAINED =
      new AsyncTaskType() {
        @Override
        public AsyncTaskTypeDefinition definition() {
          return AsyncTaskTypeDefinition.of("retained", "resource", 3600);
        }

        @Override
        public String name() {
          return "RETAINED";
        }
      };

  private AsyncTask task() {
    return AsyncTask.builder().taskType(RETAINED).status(AsyncTaskStatus.ACCEPTED).build();
  }

  private OffsetDateTime now() {
    return OffsetDateTime.now(ZoneOffset.UTC);
  }

  @Test
  void classifiesEveryPersistedStateAndIncompleteRecords() {
    for (AsyncTaskStatus state : AsyncTaskStatus.values()) {
      AsyncTask task = task();
      task.setStatus(state);
      assertEquals(state == AsyncTaskStatus.ACCEPTED, task.isPending());
      assertEquals(state == AsyncTaskStatus.PROCESSING, task.isProcessing());
      assertEquals(state == AsyncTaskStatus.COMPLETED, task.isCompleted());
      assertEquals(state == AsyncTaskStatus.FAILED, task.isFailed());
      assertEquals(state == AsyncTaskStatus.CANCELLED, task.isCancelled());
      boolean terminal =
          java.util.Set.of(
                  AsyncTaskStatus.COMPLETED,
                  AsyncTaskStatus.FAILED,
                  AsyncTaskStatus.CANCELLED,
                  AsyncTaskStatus.SKIPPED)
              .contains(state);
      assertEquals(terminal, task.isTerminal());
      assertEquals(terminal, state.isTerminal());
    }
    AsyncTask incomplete = task();
    incomplete.setStatus(null);
    assertFalse(incomplete.isTerminal());
  }

  @Test
  void aRetryNeedsAnEarlierAttemptAndAScheduledRetry() {
    AsyncTask task = task();
    task.setNextRetryAt(now());
    assertFalse(task.isRetryable(), "an unattempted task is not a retry");
    task.setAttemptCount(1);
    assertTrue(task.isRetryable());
    task.setNextRetryAt(null);
    assertFalse(task.isRetryable(), "no retry has been scheduled");
    task.setNextRetryAt(now());
    task.setAttemptCount(Integer.MAX_VALUE);
    assertTrue(task.isRetryable(), "the attempts are bounded when an attempt fails, not here");
  }

  @Test
  void derivesResourceTypeOnlyWhenTheCallerHasNotSuppliedOne() {
    AsyncTask derived = task();
    derived.setTaskType(com.forwardmeasure.jpa.asynctask.support.TestAsyncTaskType.EXTRACTION);
    derived.markProcessing();
    assertEquals(derived.getTaskType().resourceType(), derived.getResourceType());
    AsyncTask explicit = task();
    explicit.setTaskType(com.forwardmeasure.jpa.asynctask.support.TestAsyncTaskType.EXTRACTION);
    explicit.setResourceType("custom-resource");
    explicit.markProcessing();
    assertEquals("custom-resource", explicit.getResourceType());
  }

  @Test
  void missingDownstreamCountsDoNotCompleteWorkPrematurely() {
    AsyncTask task = task();
    task.markProcessing();
    task.deferCompletion(null);
    assertTrue(task.isProcessing());
    assertEquals(0L, task.getProgressPayload().get(WORK_UNITS_COMPLETED));
    task.markProgress(Map.of(WORK_UNITS_EXPECTED, "unknown", WORK_UNITS_COMPLETED, "unknown"));
    task.deferCompletion(null);
    assertTrue(task.isProcessing());
    assertNull(task.getCompletedAt());
    assertEquals(AsyncTask.DOWNSTREAM_COMPLETION_OWNER, task.getProcessingOwner());
    assertEquals("AWAITING_DOWNSTREAM_PROCESSING", task.getProgressPayload().get(PHASE));
  }

  @Test
  void nullPayloadsClearProgressAndPermitPayloadlessCompletion() {
    AsyncTask task = task();
    task.markProgress(Map.of("records", 3));
    task.markProgress(null);
    assertNull(task.getProgressPayload());
    task.markProcessing();
    assertThrows(IllegalArgumentException.class, () -> task.markCompletedWithUri(null));
    assertTrue(task.isProcessing(), "an invalid URI must not complete the task");
    task.markCompleted(null);
    assertTrue(task.isCompleted());
    assertNull(task.getResultPayload());
    assertNull(task.getResultUri());
  }

  @Test
  void leaseRenewalRequiresAnActiveOwnerAndExpirationIncludesTheBoundary() {
    AsyncTask task = task();
    OffsetDateTime timestamp = now();
    assertFalse(task.processingLeaseExpired(timestamp));
    assertFalse(task.extendProcessingLease("worker", timestamp.plusMinutes(1)));
    task.markProcessing();
    assertFalse(task.extendProcessingLease("worker", timestamp.plusMinutes(1)));
    task.setProcessingOwner("worker");
    task.setProcessingLeaseExpiresAt(timestamp);
    assertTrue(task.processingLeaseExpired(timestamp));
    assertTrue(task.extendProcessingLease("worker", timestamp.plusMinutes(1)));
    assertFalse(task.processingLeaseExpired(timestamp));
  }
}
