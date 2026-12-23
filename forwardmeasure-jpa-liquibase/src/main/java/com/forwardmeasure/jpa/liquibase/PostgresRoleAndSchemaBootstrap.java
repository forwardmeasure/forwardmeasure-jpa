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

import com.forwardmeasure.jpa.tenancy.FunctionalSchema;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import javax.sql.DataSource;

/**
 * Shared PostgreSQL role, schema, and least-privilege DML bootstrap helper for administrator-run
 * migrations across all ForwardMeasure products (both standalone dedicated-database deployments and
 * shared-database distinct-schema deployments).
 *
 * <p>Never logs passwords and never grants schema {@code CREATE} or object ownership to a runtime
 * role.
 */
public final class PostgresRoleAndSchemaBootstrap {

  private static final Pattern SQL_IDENTIFIER = Pattern.compile("^[a-z][a-z0-9_]{0,62}$");

  private PostgresRoleAndSchemaBootstrap() {}

  /**
   * Creates the runtime login role if missing ({@code NOSUPERUSER NOCREATEDB NOCREATEROLE}) and
   * rotates its password on every run using a collision-safe dollar-quoted literal.
   */
  public static void ensureRuntimeRole(
      DataSource administrator, String runtimeRole, String runtimePassword) {
    Objects.requireNonNull(administrator, "administrator");
    String quoted = quotedRole(runtimeRole);
    if (runtimePassword == null || runtimePassword.isEmpty()) {
      throw new IllegalArgumentException("The runtime role's password is required");
    }
    try (Connection connection = administrator.getConnection();
        Statement statement = connection.createStatement()) {
      boolean exists;
      try (PreparedStatement query =
          connection.prepareStatement("SELECT 1 FROM pg_roles WHERE rolname = ?")) {
        query.setString(1, runtimeRole);
        try (ResultSet rows = query.executeQuery()) {
          exists = rows.next();
        }
      }
      if (!exists) {
        statement.execute(
            "CREATE ROLE " + quoted + " WITH LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE");
      }
      statement.execute("ALTER ROLE " + quoted + " WITH PASSWORD " + dollarQuote(runtimePassword));
    } catch (SQLException failure) {
      throw new IllegalStateException(
          "Creating or rotating runtime role " + quoted + " failed", failure);
    }
  }

  /** Creates {@code schema} owned by the administrator if it does not already exist. */
  public static void ensureSchema(DataSource administrator, FunctionalSchema schema) {
    Objects.requireNonNull(administrator, "administrator");
    Objects.requireNonNull(schema, "schema");
    try (Connection connection = administrator.getConnection();
        Statement statement = connection.createStatement()) {
      statement.execute("CREATE SCHEMA IF NOT EXISTS " + quotedIdentifier(schema.schemaName()));
    } catch (SQLException failure) {
      throw new IllegalStateException(
          "Creating schema " + schema.schemaName() + " failed", failure);
    }
  }

  /**
   * Grants {@code USAGE} on {@code schema}, {@code SELECT, INSERT, UPDATE, DELETE} on {@code
   * tables}, and {@code USAGE, SELECT} on {@code sequences} to {@code runtimeRole} inside a single
   * transaction.
   */
  public static void grantRuntimeDml(
      DataSource owner,
      FunctionalSchema schema,
      String runtimeRole,
      Collection<String> tables,
      Collection<String> sequences) {
    Objects.requireNonNull(owner, "owner");
    Objects.requireNonNull(schema, "schema");
    Objects.requireNonNull(tables, "tables");
    Objects.requireNonNull(sequences, "sequences");
    String quotedSchema = quotedIdentifier(schema.schemaName());
    String quoted = quotedRole(runtimeRole);
    List<String> validatedTables =
        tables.stream().map(name -> qualified(schema.schemaName(), name)).toList();
    List<String> validatedSequences =
        sequences.stream().map(name -> qualified(schema.schemaName(), name)).toList();
    try (Connection connection = owner.getConnection();
        Statement statement = connection.createStatement()) {
      connection.setAutoCommit(false);
      statement.execute("GRANT USAGE ON SCHEMA " + quotedSchema + " TO " + quoted);
      if (!validatedTables.isEmpty()) {
        statement.execute(
            "GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE "
                + String.join(", ", validatedTables)
                + " TO "
                + quoted);
      }
      if (!validatedSequences.isEmpty()) {
        statement.execute(
            "GRANT USAGE, SELECT ON SEQUENCE "
                + String.join(", ", validatedSequences)
                + " TO "
                + quoted);
      }
      connection.commit();
    } catch (SQLException failure) {
      throw new IllegalStateException(
          "Granting runtime DML permissions on schema " + schema.schemaName() + " failed", failure);
    }
  }

  static String quotedRole(String role) {
    if (role == null
        || role.isBlank()
        || role.indexOf(0) >= 0
        || role.getBytes(StandardCharsets.UTF_8).length > 63) {
      throw new IllegalArgumentException(
          "A PostgreSQL runtime role of at most 63 bytes is required");
    }
    return "\"" + role.replace("\"", "\"\"") + "\"";
  }

  static String dollarQuote(String value) {
    String tag = "$fm$";
    for (int suffix = 0; (value + tag).indexOf(tag) != value.length(); suffix++) {
      tag = "$fm" + suffix + "$";
    }
    return tag + value + tag;
  }

  private static String qualified(String schema, String objectName) {
    if (objectName == null || !SQL_IDENTIFIER.matcher(objectName).matches()) {
      throw new IllegalArgumentException("Invalid PostgreSQL object identifier: " + objectName);
    }
    return quotedIdentifier(schema) + "." + quotedIdentifier(objectName);
  }

  private static String quotedIdentifier(String identifier) {
    return "\"" + identifier + "\"";
  }
}
