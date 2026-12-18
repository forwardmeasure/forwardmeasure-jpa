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
import com.forwardmeasure.jpa.asynctask.model.TaskRetryExhaustion;
import com.forwardmeasure.platform.api.ContractJson;
import com.forwardmeasure.platform.typeddata.PassThrough;
import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The task handler's error detail, with the store's retry receipt flattened into it on exhaustion.
 */
record TaskFailureDetail(
    @JsonValue
        @PassThrough(
            "Task handlers own the additional failure members; retry exhaustion overlays the"
                + " store's code and attempt count")
        Map<String, Object> members)
    implements Serializable {
  @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
  TaskFailureDetail {}

  static TaskFailureDetail from(Map<String, Object> detail) {
    return detail == null ? null : new TaskFailureDetail(detail);
  }

  static TaskFailureDetail exhausted(String failedCode, int attempts, Map<String, Object> detail) {
    Map<String, Object> members = new LinkedHashMap<>();
    if (detail != null) members.putAll(detail);
    members.putAll(
        ContractJson.members(new TaskRetryExhaustion().failedCode(failedCode).attempts(attempts)));
    return new TaskFailureDetail(members);
  }

  int attemptsOr(int fallback) {
    Integer attempts;
    try {
      attempts = ContractJson.fromMembers(members, TaskRetryExhaustion.class).getAttempts();
    } catch (IllegalArgumentException notTheStores) {
      // The handler's own members may use the receipt's names for something else.
      System.getLogger(TaskFailureDetail.class.getName())
          .log(
              System.Logger.Level.DEBUG,
              "A failure detail holds no retry receipt the store can read",
              notTheStores);
      attempts = null;
    }
    return attempts == null ? fallback : attempts;
  }
}
