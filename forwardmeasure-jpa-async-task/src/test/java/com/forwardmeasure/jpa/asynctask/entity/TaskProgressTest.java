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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.forwardmeasure.jpa.asynctask.model.TaskWorkProgress;
import com.forwardmeasure.platform.api.ContractJson;
import com.forwardmeasure.platform.api.JsonTrees;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TaskProgressTest {
  private static final String WORK_UNITS_EXPECTED =
      ContractJson.name(TaskWorkProgress::getWorkUnitsExpected);
  private static final String WORK_UNITS_COMPLETED =
      ContractJson.name(TaskWorkProgress::getWorkUnitsCompleted);
  private static final String PHASE = ContractJson.name(TaskWorkProgress::getPhase);

  private final ObjectMapper json = JsonTrees.mapper();

  @Test
  void progressKeepsTheHandlersWireMembersWhileReadingOnlyNumericWorkCounts() throws Exception {
    var document =
        json.readTree(
            """
            {"work_units_expected":"pending","work_units_completed":null,"rows":{"batch":[4,6]}}
            """);
    var progress = json.treeToValue(document, TaskProgress.class);
    assertEquals(document, json.valueToTree(progress));
    assertEquals(new TaskProgress.Work(-1, 0), progress.work());

    var waiting = TaskProgress.awaiting(progress, Map.of(WORK_UNITS_EXPECTED, 2));
    assertEquals("pending", progress.members().get(WORK_UNITS_EXPECTED));
    assertEquals(new TaskProgress.Work(2, 0), waiting.work());
    assertEquals(false, waiting.work().isComplete());
    var finished = TaskProgress.merge(waiting, Map.of(WORK_UNITS_COMPLETED, 2));
    assertEquals(true, finished.work().isComplete());
    finished.completed();
    assertEquals("COMPLETED", finished.members().get(PHASE));
    assertEquals(document.get("rows"), json.valueToTree(finished).get("rows"));
  }

  @Test
  void existingCallersCanStillEditAProgressDocumentThroughItsPublicMap() {
    var initial = new LinkedHashMap<String, Object>();
    var task = AsyncTask.builder().progressPayload(initial).build();
    task.getProgressPayload().put("custom", "recorded");
    assertEquals("recorded", initial.get("custom"));
    task.setProgressPayload(null);
    assertNull(task.getProgressPayload());
  }
}
