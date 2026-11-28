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

import java.sql.Connection;

/**
 * A synchronous transaction scope whose tenant connections start their database transaction at a
 * requested isolation level, and optionally read only. Open it before the transaction begins and
 * close it after it has committed or rolled back:
 *
 * <pre>{@code
 * try (var scope = TransactionIsolationScope.open(Connection.TRANSACTION_REPEATABLE_READ, true)) {
 *   return QuarkusTransaction.requiringNew().call(work);
 * }
 * }</pre>
 *
 * <p>It exists for frameworks whose transaction manager has no per-transaction isolation, such as
 * Quarkus with Narayana. There the pool hands out a connection enlisted in the running transaction
 * and outside autocommit. Selecting the tenant's schema would otherwise be the transaction's first
 * statement, and Agroal refuses {@code setReadOnly} on an enlisted connection. {@link
 * TenantConnections} therefore starts the database transaction with PostgreSQL's {@code SET
 * TRANSACTION} carrying the scope's isolation and access mode, before it selects the schema. Those
 * last only until the transaction commits or rolls back, so the pool's next borrower gets the
 * pool's own settings. On a connection still in autocommit it uses the JDBC setters instead, which
 * the pool restores on return.
 */
public final class TransactionIsolationScope implements AutoCloseable {
  private static final ThreadLocal<TransactionIsolationScope> CURRENT = new ThreadLocal<>();
  private final int isolation;
  private final boolean readOnly;
  private boolean closed;

  private TransactionIsolationScope(int isolation, boolean readOnly) {
    if (isolation != Connection.TRANSACTION_READ_COMMITTED
        && isolation != Connection.TRANSACTION_REPEATABLE_READ
        && isolation != Connection.TRANSACTION_SERIALIZABLE)
      throw new IllegalArgumentException(
          "Isolation must be READ COMMITTED, REPEATABLE READ or SERIALIZABLE, not " + isolation);
    this.isolation = isolation;
    this.readOnly = readOnly;
  }

  /**
   * Opens the scope on this thread.
   *
   * @param isolation a {@link Connection} isolation constant: read committed, repeatable read or
   *     serializable
   * @param readOnly whether the transaction is read only
   * @throws IllegalStateException when an isolation scope is already open on this thread
   */
  public static TransactionIsolationScope open(int isolation, boolean readOnly) {
    if (CURRENT.get() != null)
      throw new IllegalStateException("A transaction isolation scope is already active");
    TransactionIsolationScope scope = new TransactionIsolationScope(isolation, readOnly);
    CURRENT.set(scope);
    return scope;
  }

  /** The scope open on this thread, or null. */
  static TransactionIsolationScope current() {
    TransactionIsolationScope scope = CURRENT.get();
    if (scope != null && scope.closed)
      throw new IllegalStateException("Transaction isolation scope is closed");
    return scope;
  }

  int isolation() {
    return isolation;
  }

  boolean readOnly() {
    return readOnly;
  }

  @Override
  public void close() {
    if (closed) return;
    if (CURRENT.get() != this)
      throw new IllegalStateException(
          "Transaction isolation scope must close on its opening thread");
    closed = true;
    CURRENT.remove();
  }

  @Override
  public String toString() {
    return "TransactionIsolationScope[isolation=" + isolation + ", readOnly=" + readOnly + "]";
  }
}
