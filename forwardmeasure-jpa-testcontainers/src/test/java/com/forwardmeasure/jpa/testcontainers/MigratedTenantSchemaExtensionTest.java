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
package com.forwardmeasure.jpa.testcontainers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

import com.forwardmeasure.jpa.tenancy.TenantSchema;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ParameterContext;
import org.junit.jupiter.api.extension.ParameterResolutionException;
import org.junit.jupiter.api.extension.ParameterResolver;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.junit.platform.launcher.listeners.TestExecutionSummary;

/** Registration errors exercised with real Jupiter contexts and parameter resolution. */
class MigratedTenantSchemaExtensionTest {
  @Test
  void directRegistrationWithoutTheComposedAnnotationFailsBeforeTheTestBody() {
    var summary = execute(MissingAnnotation.class);

    assertEquals(1, summary.getContainersFailedCount());
    assertEquals(0, summary.getTestsStartedCount());
    assertEquals(1, summary.getFailures().size());
    var failure =
        assertInstanceOf(IllegalStateException.class, summary.getFailures().get(0).getException());
    assertEquals(
        MissingAnnotation.class.getName() + " is not annotated with @WithMigratedTenantSchema",
        failure.getMessage());
  }

  @Test
  void resolvingASchemaWithoutMigrationReportsTheMissingLifecycleCallback() {
    var summary = execute(MissingMigration.class);

    assertEquals(1, summary.getTestsFailedCount());
    assertEquals(1, summary.getFailures().size());
    var failure =
        assertInstanceOf(
            ParameterResolutionException.class, summary.getFailures().get(0).getException());
    assertEquals(
        "No migrated TenantSchema available for this test - has beforeAll run yet?",
        failure.getMessage());
  }

  private static TestExecutionSummary execute(Class<?> fixture) {
    var listener = new SummaryGeneratingListener();
    var request =
        LauncherDiscoveryRequestBuilder.request()
            .selectors(selectClass(fixture))
            .configurationParameter("junit.jupiter.extensions.autodetection.enabled", "false")
            .build();
    LauncherFactory.create().execute(request, listener);
    return listener.getSummary();
  }

  @ExtendWith(MigratedTenantSchemaExtension.class)
  static class MissingAnnotation {
    @Test
    void bodyMustNotRun() {
      fail("Migration registration must fail before executing a test without its annotation");
    }
  }

  @ExtendWith(ParameterResolutionOnly.class)
  static class MissingMigration {
    @Test
    void bodyMustNotRun(TenantSchema schema) {
      fail("Parameter resolution must reject a schema that was never migrated");
    }
  }

  /**
   * Deliberately registers only parameter resolution to reproduce missing lifecycle setup. Both
   * methods delegate to the production extension; all contexts and stores come from Jupiter.
   */
  public static class ParameterResolutionOnly implements ParameterResolver {
    private final MigratedTenantSchemaExtension delegate = new MigratedTenantSchemaExtension();

    @Override
    public boolean supportsParameter(ParameterContext parameter, ExtensionContext context) {
      return delegate.supportsParameter(parameter, context);
    }

    @Override
    public Object resolveParameter(ParameterContext parameter, ExtensionContext context) {
      return delegate.resolveParameter(parameter, context);
    }
  }
}
