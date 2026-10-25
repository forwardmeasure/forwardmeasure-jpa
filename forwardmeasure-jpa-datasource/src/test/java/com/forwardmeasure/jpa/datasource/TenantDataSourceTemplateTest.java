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
package com.forwardmeasure.jpa.datasource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Invalid pool settings must fail at configuration time, before any database is contacted. */
class TenantDataSourceTemplateTest {
  @ParameterizedTest
  @MethodSource("invalidSettings")
  void invalidPoolSettingsAreRejected(
      String prefix, int minimum, int maximum, Duration eviction, String expected) {
    var failure =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                new TenantDataSourceTemplate(
                    prefix, "user", "password", minimum, maximum, eviction, Map.of()));
    assertEquals(expected, failure.getMessage());
  }

  private static Stream<Arguments> invalidSettings() {
    var idle = Duration.ofMinutes(1);
    var prefix = "jdbc:postgresql://localhost:5432/";
    return Stream.of(
        Arguments.of(null, 0, 1, idle, "jdbcUrlPrefix must not be blank"),
        Arguments.of(" ", 0, 1, idle, "jdbcUrlPrefix must not be blank"),
        Arguments.of(prefix, -1, 1, idle, "minimumIdle must not be negative"),
        Arguments.of(prefix, 0, 0, idle, "maximumPoolSize must be at least 1"),
        Arguments.of(prefix, 0, 1, Duration.ZERO, "idleEvictionTimeout must be positive"),
        Arguments.of(prefix, 0, 1, Duration.ofMillis(-1), "idleEvictionTimeout must be positive"));
  }

  @Test
  void callerMutationsCannotChangeConnectionStartupProperties() {
    var properties = new HashMap<>(Map.of("options", "-c statement_timeout=7000"));
    var template =
        new TenantDataSourceTemplate(
            "jdbc:postgresql://localhost:5432/",
            "user",
            "password",
            0,
            1,
            Duration.ofMinutes(1),
            properties);
    properties.put("options", "-c statement_timeout=0");
    assertEquals(Map.of("options", "-c statement_timeout=7000"), template.connectionProperties());
    assertThrows(
        UnsupportedOperationException.class,
        () -> template.connectionProperties().put("options", ""));
  }
}
