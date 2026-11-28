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

import com.forwardmeasure.jpa.tenancy.FunctionalSchema;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Objects;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Opens a connection to one tenant's database in a product's functional schema, for the tenant
 * unit's connection provider of every framework adapter. Every failure names the tenant and the
 * schema: a routing failure (no tenant bound, tenant not registered or not active, registry closed)
 * is logged with both and rethrown as it is, and a JDBC failure is rethrown as a {@link
 * SQLException} whose message names both, with the same SQL state and vendor code and the original
 * failure as its cause. Inside a {@link TransactionIsolationScope}, the transaction's isolation and
 * access mode are requested first, before the schema is selected.
 */
public final class TenantConnections {
  private static final Logger LOG = LoggerFactory.getLogger(TenantConnections.class);

  private TenantConnections() {}

  /**
   * @param tenantId the tenant identifier Hibernate routes by, as it was given
   * @param schema the product's functional schema the connection is switched to
   * @param route resolves the tenant's own pooled data source; may fail for an unknown tenant
   */
  public static Connection open(
      String tenantId, FunctionalSchema schema, Supplier<DataSource> route) throws SQLException {
    Objects.requireNonNull(schema, "schema");
    Objects.requireNonNull(route, "route");
    Connection connection;
    try {
      connection = route.get().getConnection();
    } catch (SQLException failure) {
      throw described("open a connection", tenantId, schema, failure);
    } catch (RuntimeException failure) {
      LOG.warn(
          "Could not route tenant {} to its database for the {} schema: {}",
          tenantId,
          schema,
          failure.toString());
      throw failure;
    }
    TransactionIsolationScope isolation = TransactionIsolationScope.current();
    if (isolation != null) {
      try {
        requestCharacteristics(connection, isolation);
      } catch (SQLException failure) {
        throw closedAfter(
            connection,
            described(
                "start the transaction as " + characteristics(isolation),
                tenantId,
                schema,
                failure));
      }
    }
    try {
      connection.setSchema(schema.schemaName());
      return connection;
    } catch (SQLException failure) {
      throw closedAfter(
          connection, described("select the schema on a connection", tenantId, schema, failure));
    }
  }

  /**
   * Gives the scope's transaction its isolation and access mode before the first query. On a
   * connection outside autocommit, which is how a JTA pool hands one out enlisted in the running
   * transaction, they're set for that database transaction only: PostgreSQL applies them until it
   * commits or rolls back, so the pool's next borrower is unaffected. This can't go through JDBC's
   * setters: Agroal refuses {@code setReadOnly} on an enlisted connection, whatever the value, and
   * pgjdbc's isolation setter changes the session default. It runs before the schema is selected,
   * so it precedes every query, and running it again on the same transaction with the same
   * characteristics is harmless. On an autocommit connection, which has no transaction yet, the
   * JDBC setters apply them to the transaction it starts next, and the pool restores them on
   * return.
   */
  private static void requestCharacteristics(
      Connection connection, TransactionIsolationScope isolation) throws SQLException {
    if (connection.getAutoCommit()) {
      connection.setTransactionIsolation(isolation.isolation());
      connection.setReadOnly(isolation.readOnly());
      return;
    }
    try (Statement statement = connection.createStatement()) {
      statement.execute("SET TRANSACTION " + characteristics(isolation));
    }
  }

  /**
   * The scope's characteristics in PostgreSQL's words, such as {@code ISOLATION LEVEL REPEATABLE
   * READ, READ ONLY}.
   */
  static String characteristics(TransactionIsolationScope isolation) {
    String level =
        switch (isolation.isolation()) {
          case Connection.TRANSACTION_READ_COMMITTED -> "READ COMMITTED";
          case Connection.TRANSACTION_REPEATABLE_READ -> "REPEATABLE READ";
          case Connection.TRANSACTION_SERIALIZABLE -> "SERIALIZABLE";
          default ->
              throw new IllegalStateException(
                  "Isolation must be READ COMMITTED, REPEATABLE READ or SERIALIZABLE, not "
                      + isolation.isolation());
        };
    return "ISOLATION LEVEL " + level + ", " + (isolation.readOnly() ? "READ ONLY" : "READ WRITE");
  }

  private static SQLException closedAfter(Connection connection, SQLException described) {
    try {
      connection.close();
    } catch (SQLException closeFailure) {
      described.addSuppressed(closeFailure);
    }
    return described;
  }

  private static SQLException described(
      String action, String tenantId, FunctionalSchema schema, SQLException failure) {
    return new SQLException(
        "Could not "
            + action
            + " for tenant "
            + tenantId
            + " in the "
            + schema
            + " schema: "
            + failure.getMessage(),
        failure.getSQLState(),
        failure.getErrorCode(),
        failure);
  }
}
