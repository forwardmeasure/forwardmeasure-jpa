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
package com.forwardmeasure.jpa.liquibase;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class PostgresRoleAndSchemaBootstrapTest {

  @Test
  void quotedRoleValidatesAndEscapesDoubleQuotes() {
    assertEquals("\"fdp\"", PostgresRoleAndSchemaBootstrap.quotedRole("fdp"));
    assertEquals("\"app\"\"role\"", PostgresRoleAndSchemaBootstrap.quotedRole("app\"role"));
    assertThrows(
        IllegalArgumentException.class, () -> PostgresRoleAndSchemaBootstrap.quotedRole(null));
    assertThrows(
        IllegalArgumentException.class, () -> PostgresRoleAndSchemaBootstrap.quotedRole("  "));
    assertThrows(
        IllegalArgumentException.class, () -> PostgresRoleAndSchemaBootstrap.quotedRole("a\0b"));
    assertThrows(
        IllegalArgumentException.class,
        () -> PostgresRoleAndSchemaBootstrap.quotedRole("r".repeat(64)));
  }

  @Test
  void dollarQuoteAvoidsEmbeddedAndTrailingTagCollisions() {
    assertEquals("$fm$secret$fm$", PostgresRoleAndSchemaBootstrap.dollarQuote("secret"));
    String embedded = PostgresRoleAndSchemaBootstrap.dollarQuote("a$fm$b");
    assertTrue(embedded.startsWith("$fm0$") && embedded.endsWith("$fm0$"));
    String trailing = PostgresRoleAndSchemaBootstrap.dollarQuote("abc$fm");
    assertTrue(trailing.startsWith("$fm0$") && trailing.endsWith("$fm0$"));
  }
}
