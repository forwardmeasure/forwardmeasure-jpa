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

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import com.forwardmeasure.platform.typeddata.PassThrough;
import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;

/** A task-specific progress document, including the generic store's downstream work counters. */
record TaskProgress(
    @JsonValue
        @PassThrough(
            "Each task type supplies its progress members; downstream work is read and written"
                + " here")
        Map<String, Object> members)
    implements Serializable {
  private static final String PHASE = "phase";
  private static final String MATERIALIZED = "records_materialized";
  private static final String EXPECTED = "work_units_expected";
  private static final String COMPLETED = "work_units_completed";

  @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
  TaskProgress {}

  static TaskProgress from(Map<String, Object> document) {
    return document == null ? null : new TaskProgress(document);
  }

  static TaskProgress merge(TaskProgress prior, Map<String, Object> update) {
    var document =
        prior == null ? new LinkedHashMap<String, Object>() : new LinkedHashMap<>(prior.members);
    if (update != null) document.putAll(update);
    return new TaskProgress(document);
  }

  static TaskProgress awaiting(TaskProgress prior, Map<String, Object> update) {
    var progress = merge(prior, update);
    progress.members.put(PHASE, "AWAITING_DOWNSTREAM_PROCESSING");
    progress.members.putIfAbsent(MATERIALIZED, 0L);
    progress.members.putIfAbsent(COMPLETED, 0L);
    return progress;
  }

  void completed() {
    members.put(PHASE, "COMPLETED");
  }

  Work work() {
    return new Work(count(members.get(EXPECTED), -1), count(members.get(COMPLETED), 0));
  }

  private static long count(Object value, long fallback) {
    return value instanceof Number number ? number.longValue() : fallback;
  }

  record Work(long expected, long completed) {
    boolean isComplete() {
      return expected >= 0 && completed >= expected;
    }
  }
}
