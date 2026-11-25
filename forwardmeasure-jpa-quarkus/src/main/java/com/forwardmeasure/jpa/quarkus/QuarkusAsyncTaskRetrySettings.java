/*
 * Licensed to the Apache Software Foundation (ASF) under one or more contributor license
 * agreements. See the NOTICE file distributed with this work for additional information regarding
 * copyright ownership. The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with the License. You may obtain a
 * copy of the License at https://www.apache.org/licenses/LICENSE-2.0 Unless required by applicable
 * law or agreed to in writing, software distributed under the License is distributed on an "AS IS"
 * BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and limitations under the License.
 */
package com.forwardmeasure.jpa.quarkus;

import com.forwardmeasure.jpa.asynctask.model.AsyncTaskRetryPolicy;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;

/**
 * Reads the asynchronous tasks' retry policy ({@link AsyncTaskRetryPolicy}: the platform's {@code
 * FORWARDMEASURE_DEPENDENCY_RETRY_ATTEMPTS} and the task store's {@code
 * FORWARDMEASURE_ASYNC_TASK_RETRY_*} back-off) when the application starts, so a value that cannot
 * be used stops it from starting, naming the variable. Quarkus makes the task service itself only
 * when it is first used; Spring and Micronaut make it at start.
 *
 * <p>An application that leaves {@code forwardmeasure-jpa-async-task} out has no asynchronous tasks,
 * so there is nothing to read.
 */
@ApplicationScoped
public class QuarkusAsyncTaskRetrySettings {
  private static final String RETRY_POLICY =
      "com/forwardmeasure/jpa/asynctask/model/AsyncTaskRetryPolicy.class";

  void readAtStart(@Observes StartupEvent startup) {
    if (QuarkusAsyncTaskRetrySettings.class.getClassLoader().getResource(RETRY_POLICY) != null) {
      AsyncTaskRetryPolicy.configured();
    }
  }
}
