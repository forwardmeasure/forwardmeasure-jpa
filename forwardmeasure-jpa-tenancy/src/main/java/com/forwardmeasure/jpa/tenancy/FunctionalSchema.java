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

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Validated schema name a product owns within one tenant's {@link TenantDatabase} - the second,
 * fixed axis of tenant routing alongside the dynamically-resolved {@link TenantDatabase} itself.
 * Unlike {@link TenantDatabase} (resolved per request from a tenant id), a product's own functional
 * schema is a product-owned constant (for example {@code FunctionalSchema.of("openworkflow")}),
 * never resolved dynamically per call.
 *
 * <p>No cross-schema foreign keys between product schemas are expected: products integrate over
 * REST/gRPC/CloudEvents, not shared SQL joins, and cross-database foreign keys are impossible in
 * Postgres regardless. The platform-owned {@link IdentitySchema#NAME} schema is reserved and
 * rejected here.
 */
public record FunctionalSchema(String schemaName) {

  private static final Pattern VALID_SCHEMA = Pattern.compile("[a-z][a-z0-9_]{0,62}");

  public FunctionalSchema {
    Objects.requireNonNull(schemaName, "schemaName");
    schemaName = schemaName.toLowerCase(Locale.ROOT);
    if (!VALID_SCHEMA.matcher(schemaName).matches()) {
      throw new IllegalArgumentException(
          "Functional schema must match [a-z][a-z0-9_]{0,62}: " + schemaName);
    }
    if (IdentitySchema.NAME.equals(schemaName)) {
      throw new IllegalArgumentException(
          "Functional schema '"
              + IdentitySchema.NAME
              + "' is reserved for the platform identity schema");
    }
  }

  public static FunctionalSchema of(String schemaName) {
    return new FunctionalSchema(schemaName);
  }

  @Override
  public String toString() {
    return schemaName;
  }
}
