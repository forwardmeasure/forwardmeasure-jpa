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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.forwardmeasure.jpa.asynctask.entity.AsyncTask;
import com.forwardmeasure.jpa.asynctask.model.AsyncTaskStatus;
import com.forwardmeasure.jpa.asynctask.model.TaskErrorReport;
import com.forwardmeasure.jpa.asynctask.model.TaskStatusReport;
import com.forwardmeasure.jpa.asynctask.repository.AsyncTaskRepository;
import com.forwardmeasure.jpa.asynctask.service.TaskStatusHandler;
import com.forwardmeasure.jpa.asynctask.service.impl.AsyncTaskServiceImpl;
import com.forwardmeasure.jpa.asynctask.support.TestAsyncTaskType;
import com.forwardmeasure.platform.api.ContractJson;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TaskStatusHandlerTest {

  @Test
  void projectsFailureDetailsAndNormalizesRootApiPath() {
    AsyncTask task = task();
    task.markProcessing();
    task.markFailedPermanently("PROCESSOR_FAILED", "Processor failed", Map.of("step", "extract"));
    TaskStatusHandler handler = handler();

    var projection = handler.statusReport(task, "/");

    assertEquals("failed", projection.getStatus());
    assertEquals("/tasks/" + task.getUuid() + "/status", projection.getLocation());
    assertEquals(
        new TaskErrorReport()
            .errorCode("PROCESSOR_FAILED")
            .errorMessage("Processor failed")
            .errorDetail(
                new com.fasterxml.jackson.databind.ObjectMapper()
                    .valueToTree(Map.of("step", "extract"))),
        projection.getError());
    assertFalse(
        ContractJson.names(TaskStatusReport.class).contains("max_attempts"),
        "a task has no attempt budget");
    assertTrue(handler.isFailed(task));
    assertFalse(handler.isPending(task));
  }

  @Test
  void projectsCancelledTaskWithoutError() {
    AsyncTask task = task();
    task.markCancelled();
    TaskStatusHandler handler = handler();

    var projection = handler.statusReport(task, null);

    assertEquals("cancelled", projection.getStatus());
    assertNull(projection.getError());
    assertTrue(handler.isCancelled(task));
  }

  @Test
  void returnsEmptyResultForExternalOrAbsentPayload() {
    AsyncTask external = task();
    external.markProcessing();
    external.markCompletedWithUri("object://tenant/result.json");
    TaskStatusHandler handler = handler();

    assertTrue(handler.deserializeResult(external, Result.class).isEmpty());

    AsyncTask empty = task();
    empty.markProcessing();
    empty.markCompleted(Map.of());
    assertTrue(handler.deserializeResult(empty, Result.class).isEmpty());
  }

  private TaskStatusHandler handler() {
    return new TaskStatusHandler(
        new AsyncTaskServiceImpl(new AsyncTaskRepository()), new ObjectMapper());
  }

  private AsyncTask task() {
    OffsetDateTime timestamp = OffsetDateTime.now(ZoneOffset.UTC);
    return AsyncTask.builder()
        .uuid(UUID.randomUUID())
        .createdAt(timestamp)
        .updatedAt(timestamp)
        .taskType(TestAsyncTaskType.EXTRACTION)
        .resourceType("evidence")
        .taskResourceId(UUID.randomUUID())
        .status(AsyncTaskStatus.ACCEPTED)
        .expiresAt(timestamp.plusDays(1))
        .build();
  }

  private record Result(int count) {}

  @Test
  void distinguishesActiveCompletedFailedAndCancelledStates() {
    TaskStatusHandler handler = handler();
    for (AsyncTaskStatus state : AsyncTaskStatus.values()) {
      AsyncTask task = task();
      task.setStatus(state);
      assertEquals(
          java.util.Set.of(AsyncTaskStatus.ACCEPTED, AsyncTaskStatus.PROCESSING).contains(state),
          handler.isPending(task));
      assertEquals(state == AsyncTaskStatus.COMPLETED, handler.isCompleted(task));
      assertEquals(state == AsyncTaskStatus.FAILED, handler.isFailed(task));
      assertEquals(state == AsyncTaskStatus.CANCELLED, handler.isCancelled(task));
    }
  }

  @Test
  void preservesPartialErrorsAndHandlesMissingResourceMetadata() {
    TaskStatusHandler handler = handler();
    AsyncTask task = task();
    task.setResourceType(null);
    task.setTaskResourceId(null);
    task.setErrorMessage("message-only failure");
    var projection = handler.statusReport(task, "/api");
    assertEquals("", projection.getResourceType());
    assertEquals("", projection.getResourceId());
    var error = projection.getError();
    assertEquals("message-only failure", error.getErrorMessage());
    assertNull(error.getErrorCode());
    task.setErrorMessage(null);
    task.setErrorDetail(Map.of("reason", "detail-only failure"));
    error = handler.statusReport(task, "/api").getError();
    assertEquals(
        com.forwardmeasure.platform.api.ContractJson.object(
            Map.of("reason", "detail-only failure")),
        error.getErrorDetail());
    assertNull(error.getErrorMessage());
  }
}
