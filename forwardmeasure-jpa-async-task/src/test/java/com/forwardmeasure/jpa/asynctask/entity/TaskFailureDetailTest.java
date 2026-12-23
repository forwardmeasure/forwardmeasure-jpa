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
import com.forwardmeasure.jpa.asynctask.model.TaskRetryExhaustion;
import com.forwardmeasure.platform.api.ContractJson;
import com.forwardmeasure.platform.api.JsonTrees;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TaskFailureDetailTest {
  private static final String FAILED_CODE = ContractJson.name(TaskRetryExhaustion::getFailedCode);

  private final ObjectMapper json = JsonTrees.mapper();

  @Test
  void loadedHandlerDetailsRoundTripWithOriginalMemberNamesAndTypes() throws Exception {
    for (String shape :
        new String[] {
          "{}",
          "{\"attempts\":\"later\",\"failed_code\":null,\"handler\":{\"ids\":[1,2]}}",
          "{\"attempts\":3,\"failed_code\":\"provider_unavailable\"}"
        }) {
      var detail = json.readValue(shape, TaskFailureDetail.class);
      assertEquals(json.readTree(shape), json.valueToTree(detail));
      var snapshot = json.readValue(json.writeValueAsBytes(detail), TaskFailureDetail.class);
      assertEquals(detail, snapshot);
      assertEquals(detail.hashCode(), snapshot.hashCode());
      int expected = detail.members().get("attempts") instanceof Number ? 3 : 5;
      assertEquals(expected, detail.attemptsOr(5));
    }
  }

  @Test
  void exhaustionWritesOwnedKeysAndKeepsTheHandlerDetail() {
    var incoming =
        new LinkedHashMap<String, Object>(
            Map.of("attempts", "handler attempt", "nested", Map.of("step", 2)));
    var exhausted = TaskFailureDetail.exhausted("unavailable", 3, incoming);
    assertEquals(
        Map.of(FAILED_CODE, "unavailable", "attempts", 3, "nested", Map.of("step", 2)),
        exhausted.members());
    assertEquals("handler attempt", incoming.get("attempts"));
    var task = AsyncTask.builder().errorDetail(incoming).attemptCount(5).build();
    assertEquals(5, task.recordedFailureAttempts());
    task.setErrorDetail(null);
    assertNull(task.getErrorDetail());
    assertEquals(5, task.recordedFailureAttempts());
    assertEquals(Map.of(), task.getInvocationMetadata());
  }
}
