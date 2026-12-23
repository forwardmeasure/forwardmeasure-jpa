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
package com.forwardmeasure.jpa.spring;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.forwardmeasure.database.migration.api.DatabaseTarget;
import com.forwardmeasure.database.migration.api.MigrationPlan;
import com.forwardmeasure.database.migration.api.MigrationRequest;
import com.forwardmeasure.database.migration.liquibase.LiquibaseMigrationEngine;
import com.forwardmeasure.jpa.asynctask.entity.AsyncTask;
import com.forwardmeasure.jpa.asynctask.service.TaskStatusHandler;
import com.forwardmeasure.jpa.contract.JpaPersistenceContract;
import com.forwardmeasure.jpa.contract.JpaServiceContract;
import com.forwardmeasure.jpa.contract.entity.ContractOwnedEntity;
import com.forwardmeasure.jpa.contract.repository.ContractOwnedEntityRepository;
import com.forwardmeasure.jpa.contract.service.ContractOwnedEntityService;
import com.forwardmeasure.jpa.identity.entity.Actor;
import com.forwardmeasure.jpa.identity.repository.ActorRepository;
import com.forwardmeasure.jpa.identity.service.ActorService;
import com.forwardmeasure.jpa.locking.entity.SystemLock;
import com.forwardmeasure.jpa.locking.service.SystemLockService;
import com.forwardmeasure.jpa.tenancy.FunctionalSchema;
import com.forwardmeasure.jpa.tenancy.TenantDatabase;
import com.forwardmeasure.jpa.tenancy.TenantScope;
import com.forwardmeasure.platform.api.JsonTrees;
import com.forwardmeasure.testcontainers.postgresql.PostgreSqlContainerConfiguration;
import com.forwardmeasure.testcontainers.postgresql.PostgreSqlTestContainer;
import java.util.List;
import java.util.Optional;
import org.hibernate.engine.jdbc.connections.spi.MultiTenantConnectionProvider;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(classes = SpringJpaContractTest.TestApplication.class)
class SpringJpaContractTest {

  // Routing is resolved through the real tenant registry at connection acquisition.
  private static final TenantDatabase TENANT_DATABASE = TenantDatabase.forAlias("contracttest");
  static final com.forwardmeasure.platform.identifiers.Did TENANT_DID =
      com.forwardmeasure.platform.identifiers.Did.parse("did:fwmtest:tenant:contracttest");
  static final com.forwardmeasure.platform.identifiers.TenantId TENANT_ID =
      com.forwardmeasure.platform.identifiers.TenantId.forDid(TENANT_DID);
  private static final FunctionalSchema SCHEMA = FunctionalSchema.of("openworkflow");

  private static final PostgreSqlTestContainer DATABASE =
      new PostgreSqlTestContainer(
              new PostgreSqlContainerConfiguration(
                  PostgreSqlContainerConfiguration.DEFAULT_IMAGE,
                  TENANT_DATABASE.value(),
                  "forwardmeasure",
                  "forwardmeasure-test-only",
                  Optional.empty(),
                  List.of(),
                  PostgreSqlContainerConfiguration.DEFAULT_MEMORY_BYTES,
                  PostgreSqlContainerConfiguration.DEFAULT_MEMORY_SWAP_BYTES))
          .start();

  static {
    DATABASE.createSchema(SCHEMA.schemaName());
    var registry = new com.forwardmeasure.jpa.liquibase.TenantRegistry(DATABASE.dataSource());
    registry.migrate();
    registry.register(TENANT_DID, "contracttest", TENANT_DATABASE);
    new com.forwardmeasure.jpa.liquibase.TenantIdentityMigrator(
            DATABASE.dataSource(), SpringJpaContractTest.class.getClassLoader())
        .migrate();
    new LiquibaseMigrationEngine(SpringJpaContractTest.class.getClassLoader())
        .migrate(
            new MigrationRequest(
                DATABASE.dataSource(),
                DatabaseTarget.schema(SCHEMA.schemaName()),
                MigrationPlan.liquibase(
                    "forwardmeasure-jpa", "db/changelog/forwardmeasure-jpa-contract-tests.xml")));
  }

  @DynamicPropertySource
  static void databaseProperties(DynamicPropertyRegistry properties) {
    properties.add("spring.datasource.url", DATABASE::hostJdbcUrl);
    properties.add("spring.datasource.username", DATABASE::username);
    properties.add("spring.datasource.password", DATABASE::password);
    properties.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    properties.add("spring.jpa.hibernate.ddl-auto", () -> "none");
    properties.add("spring.jpa.open-in-view", () -> "false");
    properties.add("forwardmeasure.jpa.functional-schema", SCHEMA::schemaName);
    properties.add("forwardmeasure.jpa.tenant-database.host", DATABASE::host);
    properties.add(
        "forwardmeasure.jpa.tenant-database.port", () -> String.valueOf(DATABASE.mappedPort()));
    properties.add("forwardmeasure.jpa.tenant-database.username", DATABASE::username);
    properties.add("forwardmeasure.jpa.tenant-database.password", DATABASE::password);
  }

  @Autowired TenantScope tenantScope;

  @Autowired TransactionTemplate transactions;

  @Autowired ActorRepository actors;

  @Autowired ActorService actorService;

  @Autowired ContractOwnedEntityRepository ownedEntities;

  @Autowired ContractOwnedEntityService ownedEntityService;

  @Autowired SystemLockService systemLocks;

  @Autowired TaskStatusHandler taskStatusHandler;

  @Autowired MultiTenantConnectionProvider<String> tenantConnections;

  @Test
  void executesTheSameRepositoriesAndServicesThroughSpring() {
    try (TenantScope.Scope ignored = tenantScope.open(TENANT_ID)) {
      var result =
          transactions.execute(
              status -> {
                assertNotNull(taskStatusHandler);
                var repositoryResult = JpaPersistenceContract.verify(actors, ownedEntities);
                var serviceResult = JpaServiceContract.verify(actorService, ownedEntityService);
                systemLocks.acquireLock("contract-lock");
                assertTrue(actorService.findByUuid(serviceResult.actorUuid()).isPresent());
                return repositoryResult;
              });
      boolean present =
          transactions.execute(status -> actors.findByUuid(result.actorUuid()).isPresent());
      assertTrue(present);
    }
  }

  @Test
  void unscopedPersistenceAndLockingFailClosed() {
    assertThrows(RuntimeException.class, actors::count);
    assertThrows(
        org.springframework.transaction.IllegalTransactionStateException.class,
        () -> systemLocks.acquireLock("contract-lock"));
  }

  @Test
  void servicesOwnTransactionsWhileLocksRequireACallerTransaction() {
    try (TenantScope.Scope ignored = tenantScope.open(TENANT_ID)) {
      assertTrue(actorService.count() >= 0L);
      assertThrows(
          org.springframework.transaction.IllegalTransactionStateException.class,
          () -> systemLocks.acquireLock("contract-lock"));
    }
  }

  @Test
  void tenantConnectionUsesTheFixedFunctionalSchemaNotATenantDerivedOne() throws Exception {
    var tenantConnection = tenantConnections.getConnection(TENANT_ID.toString());
    try {
      assertEquals(SCHEMA.schemaName(), tenantConnection.getSchema());
    } finally {
      tenantConnections.releaseConnection(TENANT_ID.toString(), tenantConnection);
    }
  }

  @Test
  void anyConnectionIsUsableForHibernatesTenantAgnosticOperations() throws Exception {
    var connection = tenantConnections.getAnyConnection();
    try {
      assertTrue(connection.isValid(2));
    } finally {
      tenantConnections.releaseAnyConnection(connection);
    }
  }

  @Test
  void tenantConnectionProviderCannotBeUnwrappedToBypassRouting() {
    assertTrue(tenantConnections.isUnwrappableAs(MultiTenantConnectionProvider.class));
    assertSame(tenantConnections, tenantConnections.unwrap(MultiTenantConnectionProvider.class));
    assertFalse(tenantConnections.isUnwrappableAs(javax.sql.DataSource.class));
    assertThrows(
        IllegalArgumentException.class, () -> tenantConnections.unwrap(javax.sql.DataSource.class));
  }

  @AfterAll
  static void stopDatabase() {
    DATABASE.close();
  }

  @SpringBootConfiguration
  @EnableAutoConfiguration
  @EntityScan(
      basePackageClasses = {
        Actor.class,
        SystemLock.class,
        AsyncTask.class,
        ContractOwnedEntity.class
      })
  @Import({ContractOwnedEntityRepository.class, ContractOwnedEntityService.class})
  static class TestApplication {

    @Bean
    ObjectMapper objectMapper() {
      return JsonTrees.mapper();
    }
  }
}
