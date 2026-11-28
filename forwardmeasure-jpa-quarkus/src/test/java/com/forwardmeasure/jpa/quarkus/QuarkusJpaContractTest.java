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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.forwardmeasure.jpa.asynctask.service.TaskStatusHandler;
import com.forwardmeasure.jpa.contract.JpaPersistenceContract;
import com.forwardmeasure.jpa.contract.JpaServiceContract;
import com.forwardmeasure.jpa.contract.repository.ContractOwnedEntityRepository;
import com.forwardmeasure.jpa.contract.service.ContractOwnedEntityService;
import com.forwardmeasure.jpa.identity.repository.ActorRepository;
import com.forwardmeasure.jpa.identity.service.ActorService;
import com.forwardmeasure.jpa.locking.service.SystemLockService;
import com.forwardmeasure.jpa.tenancy.TenantDatabase;
import com.forwardmeasure.jpa.tenancy.TenantScope;
import io.agroal.api.AgroalDataSource;
import io.quarkus.hibernate.orm.PersistenceUnitExtension;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.transaction.UserTransaction;
import org.junit.jupiter.api.Test;

@QuarkusTest
@QuarkusTestResource(QuarkusPostgreSqlResource.class)
class QuarkusJpaContractTest {

  @Inject TenantScope tenantScope;

  @Inject com.forwardmeasure.jpa.core.repository.JpaRepositoryContext repositoryContext;

  @Inject com.forwardmeasure.jpa.core.repository.JpaRepositoryTransactions repositoryTransactions;

  @Inject UserTransaction transaction;

  @Inject AgroalDataSource dataSource;

  @Inject @PersistenceUnitExtension QuarkusTenantConnectionResolver tenantConnections;

  @Inject ActorRepository actors;

  @Inject ActorService actorService;

  @Inject ContractOwnedEntityRepository ownedEntities;

  @Inject ContractOwnedEntityService ownedEntityService;

  @Inject SystemLockService systemLocks;

  @Inject TaskStatusHandler taskStatusHandler;

  @Test
  void producedRepositoryContextUsesTheManagedTenantTransaction() throws Exception {
    assertNotNull(repositoryTransactions);
    try (TenantScope.Scope ignored = tenantScope.open(QuarkusPostgreSqlResource.TENANT_ID)) {
      transaction.begin();
      try {
        var repository =
            repositoryContext.create(
                entityManager -> {
                  var result = new ActorRepository();
                  result.bindPersistenceContext(entityManager);
                  return result;
                });
        assertEquals(actors.count(), repository.count());
      } finally {
        transaction.rollback();
      }
    }
  }

  @Test
  void executesTheSameRepositoriesAndServicesThroughQuarkus() throws Exception {
    try (TenantScope.Scope ignored = tenantScope.open(QuarkusPostgreSqlResource.TENANT_ID)) {
      transaction.begin();
      try {
        assertNotNull(taskStatusHandler);
        var repositoryResult = JpaPersistenceContract.verify(actors, ownedEntities);
        var serviceResult = JpaServiceContract.verify(actorService, ownedEntityService);
        systemLocks.acquireLock("contract-lock");
        assertTrue(actors.findByUuid(repositoryResult.actorUuid()).isPresent());
        assertTrue(actorService.findByUuid(serviceResult.actorUuid()).isPresent());
        transaction.commit();
      } catch (Exception | Error failure) {
        transaction.rollback();
        throw failure;
      }
    }
  }

  /**
   * A rolled-back transaction leaves nothing in the tenant database. Quarkus runs Hibernate under
   * JTA, so this only holds if tenant connections are enlisted in the JTA transaction; plain
   * auto-commit connections would have committed each flushed statement already.
   */
  @Test
  void rollingBackATransactionDiscardsItsTenantDatabaseWrites() throws Exception {
    java.util.UUID actorUuid;
    java.util.UUID entityUuid;
    try (TenantScope.Scope ignored = tenantScope.open(QuarkusPostgreSqlResource.TENANT_ID)) {
      transaction.begin();
      try {
        var actor = new com.forwardmeasure.jpa.identity.entity.Actor();
        actor.setSubjectIdentifier("rollback-user");
        actor.setIdentityProvider("contract-idp");
        actor.setType(com.forwardmeasure.jpa.identity.entity.IdentityType.HUMAN);
        actor.setEmail("rollback@example.test");
        actors.persist(actor);
        var entity = new com.forwardmeasure.jpa.contract.entity.ContractOwnedEntity();
        entity.setName("rolled-back");
        entity.setOwner(actor);
        ownedEntities.persistAndFlush(entity);
        actorUuid = actor.getUuid();
        entityUuid = entity.getUuid();
      } finally {
        transaction.rollback();
      }

      transaction.begin();
      try {
        assertTrue(actors.findByUuid(actorUuid).isEmpty(), "rolled-back actor was committed");
        assertTrue(
            ownedEntities.findByUuid(entityUuid).isEmpty(), "rolled-back entity was committed");
      } finally {
        transaction.rollback();
      }
    }
  }

  @Test
  void unscopedPersistenceAndLockingFailClosed() {
    QuarkusTenantResolver resolver = new QuarkusTenantResolver(tenantScope);
    assertEquals(TenantDatabase.UNBOUND_IDENTIFIER, resolver.getDefaultTenantId());
    assertThrows(IllegalStateException.class, resolver::resolveTenantId);
    assertThrows(RuntimeException.class, actors::count);
    assertThrows(
        jakarta.transaction.TransactionalException.class,
        () -> systemLocks.acquireLock("contract-lock"));
  }

  @Test
  void resolvesTheExplicitTenantScopeForHibernate() {
    QuarkusTenantResolver resolver = new QuarkusTenantResolver(tenantScope);
    try (TenantScope.Scope ignored = tenantScope.open(QuarkusPostgreSqlResource.TENANT_ID)) {
      assertEquals(QuarkusPostgreSqlResource.TENANT_ID.toString(), resolver.resolveTenantId());
    }
  }

  @Test
  void servicesOwnTransactionsWhileLocksRequireACallerTransaction() {
    try (TenantScope.Scope ignored = tenantScope.open(QuarkusPostgreSqlResource.TENANT_ID)) {
      assertTrue(actorService.count() >= 0L);
      assertThrows(
          jakarta.transaction.TransactionalException.class,
          () -> systemLocks.acquireLock("contract-lock"));
    }
  }

  @Test
  void tenantConnectionUsesTheFixedFunctionalSchemaNotATenantDerivedOne() throws Exception {
    var provider = tenantConnections.resolve(QuarkusPostgreSqlResource.TENANT_ID.toString());
    var tenantConnection = provider.getConnection();
    try {
      assertEquals(QuarkusPostgreSqlResource.SCHEMA.schemaName(), tenantConnection.getSchema());
    } finally {
      provider.closeConnection(tenantConnection);
    }
  }

  @Test
  void cachedProviderRejectsNewConnectionsAfterDeactivation() throws Exception {
    var provider = tenantConnections.resolve(QuarkusPostgreSqlResource.TENANT_ID.toString());
    provider.closeConnection(provider.getConnection());
    try {
      setTenantStatus("DEPROVISIONING");
      var rejection =
          assertThrows(
              io.quarkus.narayana.jta.QuarkusTransactionException.class, provider::getConnection);
      org.junit.jupiter.api.Assertions.assertInstanceOf(
          IllegalStateException.class, rejection.getCause());
      setTenantStatus("ACTIVE");
      provider.closeConnection(provider.getConnection());
    } finally {
      setTenantStatus("ACTIVE");
    }
  }

  private void setTenantStatus(String status) throws Exception {
    try (var connection = dataSource.getConnection();
        var update =
            connection.prepareStatement(
                "UPDATE tenant_registry SET status = ? WHERE tenant_id = ?")) {
      update.setString(1, status);
      update.setObject(2, QuarkusPostgreSqlResource.TENANT_ID.value());
      assertEquals(1, update.executeUpdate());
    }
  }

  /**
   * A snapshot (as execution management's Quarkus binding opens one) on an enlisted tenant
   * connection: PostgreSQL runs it repeatable read and read only in the tenant's functional schema,
   * it keeps its first view while another connection commits a change, and it refuses a write.
   * Rolled back, it leaves its pooled connection as every ordinary transaction expects it.
   */
  @Test
  void aRolledBackSnapshotIsRepeatableReadReadOnlyAndLeavesItsConnectionOrdinary()
      throws Exception {
    java.util.UUID actorUuid = committedActor("snapshot-rolled-back", "first@example.test");
    var provider = tenantConnections.resolve(QuarkusPostgreSqlResource.TENANT_ID.toString());
    int backend;
    try (var ignored =
        com.forwardmeasure.jpa.datasource.TransactionIsolationScope.open(
            java.sql.Connection.TRANSACTION_REPEATABLE_READ, true)) {
      transaction.begin();
      try {
        var reader = provider.getConnection();
        try {
          assertEquals("repeatable read", setting(reader, "transaction_isolation"));
          assertEquals("on", setting(reader, "transaction_read_only"));
          assertEquals(QuarkusPostgreSqlResource.SCHEMA.schemaName(), currentSchema(reader));
          backend = backend(reader);
          assertEquals("first@example.test", email(reader, actorUuid));

          // Hibernate under JTA may give a connection back and take it again within one
          // transaction: a checkout after the first query asks for the same characteristics,
          // which PostgreSQL accepts, and stays in the same snapshot.
          var again = provider.getConnection();
          try {
            assertEquals("repeatable read", setting(again, "transaction_isolation"));
            assertEquals("on", setting(again, "transaction_read_only"));
            assertEquals("first@example.test", email(again, actorUuid));
          } finally {
            provider.closeConnection(again);
          }

          commitEmailElsewhere(provider, actorUuid, "second@example.test");
          assertEquals(
              "first@example.test", email(reader, actorUuid), "the snapshot keeps its first view");

          var refused =
              assertThrows(
                  java.sql.SQLException.class,
                  () -> updateEmail(reader, actorUuid, "refused@example.test"));
          assertEquals("25006", refused.getSQLState(), refused::getMessage);
        } finally {
          provider.closeConnection(reader);
        }
      } finally {
        transaction.rollback();
      }
    }
    assertAnOrdinaryTransactionReuses(provider, backend, actorUuid, "second@example.test");
  }

  /** A committed snapshot leaves its pooled connection as every ordinary transaction expects it. */
  @Test
  void aCommittedSnapshotLeavesItsConnectionOrdinary() throws Exception {
    java.util.UUID actorUuid = committedActor("snapshot-committed", "kept@example.test");
    var provider = tenantConnections.resolve(QuarkusPostgreSqlResource.TENANT_ID.toString());
    int backend;
    try (var ignored =
        com.forwardmeasure.jpa.datasource.TransactionIsolationScope.open(
            java.sql.Connection.TRANSACTION_REPEATABLE_READ, true)) {
      transaction.begin();
      try {
        var reader = provider.getConnection();
        try {
          assertEquals("on", setting(reader, "transaction_read_only"));
          backend = backend(reader);
          assertEquals("kept@example.test", email(reader, actorUuid));
        } finally {
          provider.closeConnection(reader);
        }
        transaction.commit();
      } catch (Exception | Error failure) {
        transaction.rollback();
        throw failure;
      }
    }
    assertAnOrdinaryTransactionReuses(provider, backend, actorUuid, "kept@example.test");
  }

  /**
   * In an ordinary transaction on the same thread, the pool hands back the snapshot's backend
   * (Agroal keeps a thread's last connection for it): read committed, writable, in the tenant's
   * schema, and it sees what other transactions committed.
   */
  private void assertAnOrdinaryTransactionReuses(
      org.hibernate.engine.jdbc.connections.spi.ConnectionProvider provider,
      int snapshotBackend,
      java.util.UUID actorUuid,
      String committedEmail)
      throws Exception {
    transaction.begin();
    try {
      var connection = provider.getConnection();
      try {
        assertEquals(snapshotBackend, backend(connection), "the snapshot's backend is reused");
        assertEquals("read committed", setting(connection, "transaction_isolation"));
        assertEquals("off", setting(connection, "transaction_read_only"));
        assertEquals(QuarkusPostgreSqlResource.SCHEMA.schemaName(), currentSchema(connection));
        assertEquals(committedEmail, email(connection, actorUuid));
        assertEquals(1, updateEmail(connection, actorUuid, "written@example.test"));
      } finally {
        provider.closeConnection(connection);
      }
      transaction.commit();
    } catch (Exception | Error failure) {
      transaction.rollback();
      throw failure;
    }
  }

  private java.util.UUID committedActor(String subject, String email) throws Exception {
    try (TenantScope.Scope ignored = tenantScope.open(QuarkusPostgreSqlResource.TENANT_ID)) {
      transaction.begin();
      try {
        var actor = new com.forwardmeasure.jpa.identity.entity.Actor();
        actor.setSubjectIdentifier(subject);
        actor.setIdentityProvider("contract-idp");
        actor.setType(com.forwardmeasure.jpa.identity.entity.IdentityType.HUMAN);
        actor.setEmail(email);
        actors.persist(actor);
        transaction.commit();
        return actor.getUuid();
      } catch (Exception | Error failure) {
        transaction.rollback();
        throw failure;
      }
    }
  }

  /**
   * Commits a change from another thread, which has neither the snapshot's transaction nor its
   * isolation scope, so its connection is an ordinary autocommit one.
   */
  private static void commitEmailElsewhere(
      org.hibernate.engine.jdbc.connections.spi.ConnectionProvider provider,
      java.util.UUID actorUuid,
      String email)
      throws Exception {
    var writer =
        java.util.concurrent.CompletableFuture.supplyAsync(
            () -> {
              try {
                var connection = provider.getConnection();
                try {
                  return updateEmail(connection, actorUuid, email);
                } finally {
                  provider.closeConnection(connection);
                }
              } catch (java.sql.SQLException failure) {
                throw new IllegalStateException(failure);
              }
            },
            runnable -> new Thread(runnable, "snapshot-writer").start());
    assertEquals(1, writer.get(30, java.util.concurrent.TimeUnit.SECONDS));
  }

  private static String setting(java.sql.Connection connection, String name) throws Exception {
    try (var statement = connection.prepareStatement("SELECT current_setting(?)")) {
      statement.setString(1, name);
      try (var result = statement.executeQuery()) {
        assertTrue(result.next());
        return result.getString(1);
      }
    }
  }

  private static String currentSchema(java.sql.Connection connection) throws Exception {
    try (var statement = connection.prepareStatement("SELECT current_schema()");
        var result = statement.executeQuery()) {
      assertTrue(result.next());
      return result.getString(1);
    }
  }

  private static int backend(java.sql.Connection connection) throws Exception {
    try (var statement = connection.prepareStatement("SELECT pg_backend_pid()");
        var result = statement.executeQuery()) {
      assertTrue(result.next());
      return result.getInt(1);
    }
  }

  private static String email(java.sql.Connection connection, java.util.UUID actorUuid)
      throws Exception {
    try (var statement =
        connection.prepareStatement("SELECT email FROM identity.actor WHERE uuid = ?")) {
      statement.setObject(1, actorUuid);
      try (var result = statement.executeQuery()) {
        assertTrue(result.next(), "actor " + actorUuid);
        return result.getString(1);
      }
    }
  }

  private static int updateEmail(
      java.sql.Connection connection, java.util.UUID actorUuid, String email)
      throws java.sql.SQLException {
    try (var statement =
        connection.prepareStatement("UPDATE identity.actor SET email = ? WHERE uuid = ?")) {
      statement.setString(1, email);
      statement.setObject(2, actorUuid);
      return statement.executeUpdate();
    }
  }

  @Test
  void frameworkManagedDataSourceRemainsUsableForBootstrapPurposes() throws Exception {
    try (var connection = dataSource.getConnection()) {
      assertTrue(connection.isValid(2));
    }
  }
}
