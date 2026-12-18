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
import com.forwardmeasure.jpa.asynctask.model.TaskWorkProgress;
import com.forwardmeasure.platform.api.ContractJson;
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
    var known = progress.downstream();
    progress.members.putAll(
        ContractJson.members(
            new TaskWorkProgress()
                .phase("AWAITING_DOWNSTREAM_PROCESSING")
                .recordsMaterialized(known.getRecordsMaterialized() == null ? 0L : null)
                .workUnitsCompleted(known.getWorkUnitsCompleted() == null ? 0L : null)));
    return progress;
  }

  void completed() {
    members.putAll(ContractJson.members(new TaskWorkProgress().phase("COMPLETED")));
  }

  Work work() {
    var known = downstream();
    return new Work(
        known.getWorkUnitsExpected() == null ? -1 : known.getWorkUnitsExpected(),
        known.getWorkUnitsCompleted() == null ? 0 : known.getWorkUnitsCompleted());
  }

  /** The store's downstream work counters among the task's own members; none when unreadable. */
  private TaskWorkProgress downstream() {
    try {
      return ContractJson.fromMembers(members, TaskWorkProgress.class);
    } catch (IllegalArgumentException notTheStores) {
      // The task's own members may use a counter's name for something else.
      System.getLogger(TaskProgress.class.getName())
          .log(
              System.Logger.Level.DEBUG,
              "A progress document holds no downstream counters the store can read",
              notTheStores);
      return new TaskWorkProgress();
    }
  }

  record Work(long expected, long completed) {
    boolean isComplete() {
      return expected >= 0 && completed >= expected;
    }
  }
}
