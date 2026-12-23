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
package com.forwardmeasure.jpa.quarkus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arjuna.ats.arjuna.common.ObjectStoreEnvironmentBean;
import com.arjuna.ats.internal.jta.transaction.arjunacore.TransactionSynchronizationRegistryImple;
import com.arjuna.common.internal.util.propertyservice.BeanPopulator;
import com.forwardmeasure.jpa.datasource.TenantConnections;
import com.forwardmeasure.jpa.datasource.TenantDataSourceTemplate;
import com.forwardmeasure.jpa.datasource.TransactionIsolationScope;
import com.forwardmeasure.jpa.tenancy.FunctionalSchema;
import com.forwardmeasure.jpa.tenancy.TenantDatabase;
import jakarta.transaction.TransactionManager;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.logging.Logger;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A snapshot's tenant connection, taken from the same Agroal pool Quarkus uses, enlisted in a real
 * Narayana transaction. Agroal refuses {@code setReadOnly} on an enlisted connection, so the
 * isolation and access mode must reach PostgreSQL as {@code SET TRANSACTION} before the schema is
 * selected. A recording JDBC driver stands under the pool: it accepts every setter, so a refusal
 * can only come from Agroal's own wrapper, as it did on GKE. It records what reaches the driver;
 * what PostgreSQL does with it is {@code QuarkusJpaContractTest}'s.
 */
class TenantSnapshotConnectionTest {

  private static final String URL_PREFIX = "jdbc:fwmrecording://tenant-host/";
  private static final String SET_SNAPSHOT =
      "execute(SET TRANSACTION ISOLATION LEVEL REPEATABLE READ, READ ONLY)";
  private static final String SELECT_SCHEMA =
      "setSchema(" + FunctionalSchema.of("openworkflow").schemaName() + ")";

  private static RecordingDriver driver;
  private static TransactionManager transactions;
  private static TransactionSynchronizationRegistryImple synchronizations;
  private DataSource pool;

  @BeforeAll
  static void startTheTransactionManager() throws SQLException {
    // Narayana's stores go under target/, not the working directory.
    String store = Path.of("target", "narayana-object-store").toAbsolutePath().toString();
    BeanPopulator.getDefaultInstance(ObjectStoreEnvironmentBean.class).setObjectStoreDir(store);
    BeanPopulator.getNamedInstance(ObjectStoreEnvironmentBean.class, "communicationStore")
        .setObjectStoreDir(store);
    BeanPopulator.getNamedInstance(ObjectStoreEnvironmentBean.class, "stateStore")
        .setObjectStoreDir(store);
    transactions = com.arjuna.ats.jta.TransactionManager.transactionManager();
    synchronizations = new TransactionSynchronizationRegistryImple();
    driver = new RecordingDriver();
    DriverManager.registerDriver(driver);
  }

  @AfterAll
  static void deregisterTheDriver() throws SQLException {
    DriverManager.deregisterDriver(driver);
  }

  @BeforeEach
  void openThePool() {
    driver.connections.clear();
    pool =
        QuarkusTenantDataSourceProducer.jtaEnlistedPools(transactions, synchronizations)
            .create(
                TenantDatabase.forAlias("snapshot"),
                new TenantDataSourceTemplate(URL_PREFIX, "tenant", "secret"));
  }

  @AfterEach
  void closeThePool() throws Exception {
    if (transactions.getTransaction() != null) transactions.rollback();
    ((AutoCloseable) pool).close();
  }

  @Test
  void anEnlistedSnapshotStartsRepeatableReadAndReadOnlyBeforeTheSchemaIsSelected()
      throws Exception {
    try (var ignored =
        TransactionIsolationScope.open(Connection.TRANSACTION_REPEATABLE_READ, true)) {
      transactions.begin();
      Connection tenant =
          TenantConnections.open("tenant-1", FunctionalSchema.of("openworkflow"), () -> pool);
      RecordedConnection physical = driver.only();
      List<String> calls = physical.calls;
      int enlisted = calls.lastIndexOf("setAutoCommit(false)");
      int requested = calls.indexOf(SET_SNAPSHOT);
      int selected = calls.indexOf(SELECT_SCHEMA);
      assertTrue(enlisted >= 0, "the pool enlisted the connection: " + calls);
      assertTrue(enlisted < requested, "requested inside the transaction: " + calls);
      assertTrue(requested < selected, "requested before the schema: " + calls);
      List<String> afterEnlisting = calls.subList(enlisted, calls.size());
      assertTrue(
          afterEnlisting.stream().noneMatch(call -> call.startsWith("setReadOnly(")),
          "no JDBC read-only setter: " + calls);
      assertTrue(
          afterEnlisting.stream().noneMatch(call -> call.startsWith("setTransactionIsolation(")),
          "no session-wide isolation: " + calls);
      tenant.close();
      transactions.commit();
      assertTrue(calls.indexOf("commit()") > selected, "the transaction committed: " + calls);
      assertTrue(physical.autoCommit, "the pool restored autocommit");
    }
  }

  @Test
  void aFailedRequestNamesItsStepKeepsTheCauseAndClosesTheConnection() throws Exception {
    driver.failing = true;
    try (var ignored =
        TransactionIsolationScope.open(Connection.TRANSACTION_REPEATABLE_READ, true)) {
      transactions.begin();
      SQLException failure =
          assertThrows(
              SQLException.class,
              () ->
                  TenantConnections.open(
                      "tenant-1", FunctionalSchema.of("openworkflow"), () -> pool));
      assertEquals(
          "Could not start the transaction as ISOLATION LEVEL REPEATABLE READ, READ ONLY for"
              + " tenant tenant-1 in the openworkflow schema: refused",
          failure.getMessage());
      assertEquals("25001", failure.getSQLState());
      assertEquals("refused", failure.getCause().getMessage());
      List<String> calls = driver.only().calls;
      assertFalse(calls.contains(SELECT_SCHEMA), "no schema after the failure: " + calls);
      transactions.rollback();
    } finally {
      driver.failing = false;
    }
  }

  @Test
  void aSecondCheckoutInTheSameTransactionRequestsTheSameCharacteristicsAgain() throws Exception {
    try (var ignored =
        TransactionIsolationScope.open(Connection.TRANSACTION_REPEATABLE_READ, true)) {
      transactions.begin();
      TenantConnections.open("tenant-1", FunctionalSchema.of("openworkflow"), () -> pool).close();
      TenantConnections.open("tenant-1", FunctionalSchema.of("openworkflow"), () -> pool).close();
      transactions.commit();
      RecordedConnection physical = driver.only();
      assertEquals(
          2,
          physical.calls.stream().filter(SET_SNAPSHOT::equals).count(),
          "both checkouts request the same characteristics: " + physical.calls);
    }
  }

  @Test
  void aWritableSerializableScopeIsRequestedInPostgreSqlsWords() throws Exception {
    try (var ignored = TransactionIsolationScope.open(Connection.TRANSACTION_SERIALIZABLE, false)) {
      transactions.begin();
      TenantConnections.open("tenant-1", FunctionalSchema.of("openworkflow"), () -> pool).close();
      transactions.commit();
    }
    assertTrue(
        driver
            .only()
            .calls
            .contains("execute(SET TRANSACTION ISOLATION LEVEL SERIALIZABLE, READ WRITE)"),
        driver.only().calls::toString);
  }

  @Test
  void withoutAScopeOnlyTheSchemaIsSelected() throws Exception {
    transactions.begin();
    TenantConnections.open("tenant-1", FunctionalSchema.of("openworkflow"), () -> pool).close();
    transactions.commit();
    List<String> calls = driver.only().calls;
    assertTrue(calls.contains(SELECT_SCHEMA), calls::toString);
    assertTrue(calls.stream().noneMatch(call -> call.startsWith("execute(")), calls::toString);
  }

  @Test
  void aScopeOutsideATransactionUsesTheSettersAndThePoolRestoresThem() throws Exception {
    Connection tenant;
    try (var ignored =
        TransactionIsolationScope.open(Connection.TRANSACTION_REPEATABLE_READ, true)) {
      tenant = TenantConnections.open("tenant-1", FunctionalSchema.of("openworkflow"), () -> pool);
    }
    RecordedConnection physical = driver.only();
    assertTrue(
        physical.calls.contains(
            "setTransactionIsolation(" + Connection.TRANSACTION_REPEATABLE_READ + ")"),
        physical.calls::toString);
    assertTrue(physical.calls.contains("setReadOnly(true)"), physical.calls::toString);
    assertTrue(physical.calls.stream().noneMatch(call -> call.startsWith("execute(")));
    tenant.close();
    assertEquals(Connection.TRANSACTION_READ_COMMITTED, physical.isolation);
    assertFalse(physical.readOnly, "the pool restored read-write on return");
  }

  /** Hands out recorded connections for {@link #URL_PREFIX}. */
  private static final class RecordingDriver implements Driver {
    private final List<RecordedConnection> connections = new ArrayList<>();

    /** Whether its connections' statements fail, as PostgreSQL refusing the request would. */
    private volatile boolean failing;

    RecordedConnection only() {
      assertEquals(1, connections.size(), "one physical connection");
      return connections.getFirst();
    }

    @Override
    public Connection connect(String url, Properties info) {
      if (!acceptsURL(url)) return null;
      RecordedConnection connection = new RecordedConnection(failing);
      connections.add(connection);
      return connection.proxy();
    }

    @Override
    public boolean acceptsURL(String url) {
      return url != null && url.startsWith(URL_PREFIX);
    }

    @Override
    public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) {
      return new DriverPropertyInfo[0];
    }

    @Override
    public int getMajorVersion() {
      return 1;
    }

    @Override
    public int getMinorVersion() {
      return 0;
    }

    @Override
    public boolean jdbcCompliant() {
      return false;
    }

    @Override
    public Logger getParentLogger() throws SQLFeatureNotSupportedException {
      throw new SQLFeatureNotSupportedException();
    }
  }

  /** A physical connection that accepts every call, keeping the state and the calls it got. */
  private static final class RecordedConnection {
    private final List<String> calls = new ArrayList<>();
    private boolean autoCommit = true;
    private boolean readOnly;
    private boolean closed;
    private int isolation = Connection.TRANSACTION_READ_COMMITTED;
    private String schema = "public";
    private final boolean failing;

    RecordedConnection(boolean failing) {
      this.failing = failing;
    }

    Connection proxy() {
      return (Connection)
          Proxy.newProxyInstance(
              getClass().getClassLoader(),
              new Class<?>[] {Connection.class},
              (self, method, args) -> {
                String name = method.getName();
                switch (name) {
                  case "equals":
                    return self == args[0];
                  case "hashCode":
                    return System.identityHashCode(self);
                  case "toString":
                    return "RecordedConnection" + calls;
                  default:
                    break;
                }
                if (args != null && args.length == 1) calls.add(name + "(" + args[0] + ")");
                else if (args == null) calls.add(name + "()");
                switch (name) {
                  case "getAutoCommit":
                    return autoCommit;
                  case "setAutoCommit":
                    autoCommit = (Boolean) args[0];
                    return null;
                  case "isReadOnly":
                    return readOnly;
                  case "setReadOnly":
                    readOnly = (Boolean) args[0];
                    return null;
                  case "getTransactionIsolation":
                    return isolation;
                  case "setTransactionIsolation":
                    isolation = (Integer) args[0];
                    return null;
                  case "getSchema":
                    return schema;
                  case "setSchema":
                    schema = (String) args[0];
                    return null;
                  case "isClosed":
                    return closed;
                  case "close":
                    closed = true;
                    return null;
                  case "isValid":
                    return !closed;
                  case "createStatement":
                    return statement();
                  default:
                    return defaultFor(method.getReturnType());
                }
              });
    }

    private Statement statement() {
      return (Statement)
          Proxy.newProxyInstance(
              getClass().getClassLoader(),
              new Class<?>[] {Statement.class},
              (self, method, args) -> {
                switch (method.getName()) {
                  case "equals":
                    return self == args[0];
                  case "hashCode":
                    return System.identityHashCode(self);
                  case "execute":
                    calls.add("execute(" + args[0] + ")");
                    if (failing) throw new SQLException("refused", "25001");
                    return false;
                  default:
                    return defaultFor(method.getReturnType());
                }
              });
    }

    private static Object defaultFor(Class<?> type) {
      if (type == boolean.class) return false;
      if (type == int.class) return 0;
      if (type == long.class) return 0L;
      return null;
    }
  }
}
