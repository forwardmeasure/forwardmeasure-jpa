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
package com.forwardmeasure.jpa.tenancy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class FunctionalSchemaTest {

  @Test
  void normalizesToLowercaseAndReturnsSchemaNameFromToString() {
    FunctionalSchema schema = FunctionalSchema.of("OPENWORKFLOW");
    assertEquals("openworkflow", schema.schemaName());
    assertEquals("openworkflow", schema.toString());
    assertEquals(FunctionalSchema.of("openworkflow"), schema);
    assertEquals("fdp", FunctionalSchema.of("fdp").schemaName());
    assertEquals("entity_intelligence", FunctionalSchema.of("ENTITY_INTELLIGENCE").schemaName());
    assertEquals("a" + "1".repeat(62), FunctionalSchema.of("a" + "1".repeat(62)).schemaName());
  }

  @Test
  void rejectsNullBlankInvalidAndIdentitySchema() {
    assertThrows(NullPointerException.class, () -> FunctionalSchema.of(null));
    assertThrows(IllegalArgumentException.class, () -> FunctionalSchema.of(""));
    assertThrows(IllegalArgumentException.class, () -> FunctionalSchema.of(" "));
    assertThrows(IllegalArgumentException.class, () -> FunctionalSchema.of("1invalid"));
    assertThrows(IllegalArgumentException.class, () -> FunctionalSchema.of("_invalid"));
    assertThrows(IllegalArgumentException.class, () -> FunctionalSchema.of("has-hyphen"));
    assertThrows(IllegalArgumentException.class, () -> FunctionalSchema.of("has.dot"));
    assertThrows(IllegalArgumentException.class, () -> FunctionalSchema.of("a".repeat(64)));
    assertThrows(IllegalArgumentException.class, () -> FunctionalSchema.of(IdentitySchema.NAME));
    assertThrows(IllegalArgumentException.class, () -> FunctionalSchema.of("IDENTITY"));
  }
}
