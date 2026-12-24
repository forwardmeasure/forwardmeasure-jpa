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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.forwardmeasure.core.identifiers.Did;
import com.forwardmeasure.core.identifiers.TenantId;
import com.forwardmeasure.jpa.tenancy.TenantDatabase;
import com.forwardmeasure.testcontainers.junit.postgresql.WithPostgreSqlContainer;
import com.forwardmeasure.testcontainers.postgresql.PostgreSqlTestContainer;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;

/**
 * The injected {@link PostgreSqlTestContainer} database is shared across every test method in this
 * class (confirmed the hard way: a first version of this test asserted {@code list().size() == 1}
 * and used the literal alias {@code "lux"} in more than one method, and collided both on that
 * unique-constraint and on the row count once methods ran in a different order). Every test below
 * therefore uses an alias (and derived DID) unique to that test's own randomly generated tenant,
 * and never asserts an exact {@link TenantRegistry#list()} size - only that its own tenant's record
 * is present with the expected values.
 */
@WithPostgreSqlContainer(databaseName = "platform_registry_contract")
class TenantRegistryTest {

  @Test
  void registersResolvesAndListsTenants(PostgreSqlTestContainer database) {
    TenantRegistry registry = new TenantRegistry(database.dataSource());
    registry.migrate();

    String alias = randomAlias();
    Did tenantDid = didFor(alias);
    TenantId tenantId = TenantId.forDid(tenantDid);
    TenantDatabase tenantDatabase = TenantDatabase.forAlias(alias);

    assertEquals(Optional.empty(), registry.resolve(tenantId));
    assertEquals(Optional.empty(), registry.resolve(tenantDid));

    registry.register(tenantDid, alias, tenantDatabase, "default");

    assertEquals(Optional.of(tenantDatabase), registry.resolve(tenantId));
    assertEquals(Optional.of(tenantDatabase), registry.resolve(tenantDid));

    TenantRegistry.TenantRecord record = recordFor(registry, tenantId);
    assertEquals(tenantId, record.tenantId());
    assertEquals(tenantDid, record.tenantDid());
    assertEquals(alias, record.alias());
    assertEquals(tenantDatabase, record.database());
    assertEquals(TenantRegistry.Status.ACTIVE, record.status());
    assertEquals("default", record.cell());
  }

  /**
   * A tenant's Keycloak Organization is recorded once by provisioning and read back for the active
   * tenant; recording it again is a no-op, another one is refused, and an unregistered tenant is
   * refused.
   */
  @Test
  void recordsTheTenantsOrganizationOnceAndReadsItBack(PostgreSqlTestContainer database) {
    TenantRegistry registry = new TenantRegistry(database.dataSource());
    registry.migrate();
    String alias = randomAlias();
    Did tenantDid = didFor(alias);
    TenantId tenantId = TenantId.forDid(tenantDid);
    registry.register(tenantDid, alias, TenantDatabase.forAlias(alias), "default");

    assertEquals(Optional.empty(), registry.organization(tenantId), "Not recorded yet");
    registry.recordOrganization(tenantId, "organization-1");
    assertEquals(Optional.of("organization-1"), registry.organization(tenantId));
    registry.recordOrganization(tenantId, "organization-1");
    assertThrows(
        TenantRegistryException.class,
        () -> registry.recordOrganization(tenantId, "organization-2"));
    assertEquals(Optional.of("organization-1"), registry.organization(tenantId));
    TenantId unregistered = TenantId.forDid(didFor(randomAlias()));
    assertThrows(
        TenantRegistryException.class,
        () -> registry.recordOrganization(unregistered, "organization-1"));
  }

  @Test
  void reRegisteringTheSameTenantIsIdempotentAndUpdatesInPlace(PostgreSqlTestContainer database) {
    TenantRegistry registry = new TenantRegistry(database.dataSource());
    registry.migrate();

    String alias = randomAlias();
    Did tenantDid = didFor(alias);
    TenantId tenantId = TenantId.forDid(tenantDid);
    TenantDatabase tenantDatabase = TenantDatabase.forAlias(alias);
    String renamedAlias = alias + "-renamed";
    registry.register(tenantDid, alias, tenantDatabase, "default");
    registry.register(tenantDid, renamedAlias, tenantDatabase, "default");

    List<TenantRegistry.TenantRecord> matching =
        registry.list().stream().filter(record -> record.tenantId().equals(tenantId)).toList();
    assertEquals(
        1, matching.size(), "re-registering must update the same row, not insert a second one");
    assertEquals(renamedAlias, matching.get(0).alias());
    assertEquals(tenantDid, matching.get(0).tenantDid());
  }

  @Test
  void resolveIsEmptyForAnUnregisteredTenant(PostgreSqlTestContainer database) {
    TenantRegistry registry = new TenantRegistry(database.dataSource());
    registry.migrate();

    assertTrue(registry.resolve(new TenantId(UUID.randomUUID())).isEmpty());
    assertTrue(registry.resolve(didFor(randomAlias())).isEmpty());
  }

  @Test
  void registeringADifferentTenantWithAnAlreadyUsedAliasFailsCleanly(
      PostgreSqlTestContainer database) {
    TenantRegistry registry = new TenantRegistry(database.dataSource());
    registry.migrate();

    String alias = randomAlias();
    registry.register(didFor(alias), alias, TenantDatabase.forAlias(alias), "default");

    Did otherDid = didFor(alias + "-other");
    assertThrows(
        TenantRegistryException.class,
        () ->
            registry.register(
                otherDid, alias, TenantDatabase.forAlias(alias + "-other"), "default"),
        "a second, different tenant must not be able to claim an alias already in use - and the"
            + " unique-constraint violation must surface as a domain exception, not a raw SQL one");
  }

  @Test
  void registeringADifferentTenantWithAnAlreadyUsedDatabaseNameFailsCleanly(
      PostgreSqlTestContainer database) {
    TenantRegistry registry = new TenantRegistry(database.dataSource());
    registry.migrate();

    String alias = randomAlias();
    TenantDatabase sharedDatabase = TenantDatabase.forAlias(alias);
    registry.register(didFor(alias), alias, sharedDatabase, "default");

    String otherAlias = randomAlias();
    Did otherDid = didFor(otherAlias);
    assertThrows(
        TenantRegistryException.class,
        () -> registry.register(otherDid, otherAlias, sharedDatabase, "default"),
        "a second, different tenant must not be able to claim a database name already in use");
  }

  @Test
  void registerDefaultsCellWhenNotSpecified(PostgreSqlTestContainer database) {
    TenantRegistry registry = new TenantRegistry(database.dataSource());
    registry.migrate();

    String alias = randomAlias();
    registry.register(didFor(alias), alias, TenantDatabase.forAlias(alias));

    assertEquals(
        TenantRegistry.DEFAULT_CELL, recordFor(registry, TenantId.forDid(didFor(alias))).cell());
  }

  @Test
  void migrateIsIdempotent(PostgreSqlTestContainer database) {
    TenantRegistry registry = new TenantRegistry(database.dataSource());

    // The changelog may already have been applied by another test method sharing this database -
    // assert idempotency (a second call applies nothing) rather than assuming this is the first
    // migrate() call against it.
    registry.migrate();
    assertEquals(0L, registry.migrate().appliedChangeCount());
  }

  @Test
  void completeInventoryExcludesRegistryWritersAndRefusesRlsFilteredSessions(
      PostgreSqlTestContainer database) throws Exception {
    var registry = new TenantRegistry(database.dataSource());
    registry.migrate();
    String visible = randomAlias();
    String hidden = randomAlias();
    registry.register(didFor(visible), visible, TenantDatabase.forAlias(visible));
    registry.register(didFor(hidden), hidden, TenantDatabase.forAlias(hidden));
    String reader = randomAlias();
    try (var connection = database.dataSource().getConnection();
        var statement = connection.createStatement();
        var limit =
            connection.prepareStatement(
                "INSERT INTO public.tenant_registry_read_limit (role_name, alias) VALUES (?, ?)")) {
      statement.execute("CREATE ROLE " + reader + " LOGIN PASSWORD 'registry-test-password'");
      statement.execute("GRANT SELECT, UPDATE ON public.tenant_registry TO " + reader);
      limit.setString(1, reader);
      limit.setString(2, visible);
      limit.executeUpdate();
    }

    var restrictedDataSource = new PGSimpleDataSource();
    restrictedDataSource.setURL(database.hostJdbcUrl());
    restrictedDataSource.setUser(reader);
    restrictedDataSource.setPassword("registry-test-password");
    var restricted = new TenantRegistry(restrictedDataSource);
    assertEquals(
        List.of(visible),
        restricted.list().stream().map(TenantRegistry.TenantRecord::alias).toList());
    var refusal =
        assertThrows(
            TenantRegistryException.class,
            () ->
                restricted.withCompleteInventory(
                    ignored -> {
                      throw new AssertionError("partial inventory");
                    }));
    assertTrue(refusal.getMessage().contains("unfiltered"));

    try (var writer = database.dataSource().getConnection();
        var statement = writer.createStatement()) {
      writer.setAutoCommit(false);
      var inventory =
          registry.withCompleteInventory(
              rows -> {
                var blocked =
                    assertThrows(
                        SQLException.class,
                        () ->
                            statement.execute(
                                "LOCK TABLE public.tenant_registry IN ROW EXCLUSIVE MODE NOWAIT"));
                assertEquals("55P03", blocked.getSQLState());
                return rows.stream().map(TenantRegistry.TenantRecord::alias).toList();
              });
      assertTrue(inventory.containsAll(List.of(visible, hidden)));
      writer.rollback();
      assertFalse(
          statement.execute("LOCK TABLE public.tenant_registry IN ROW EXCLUSIVE MODE NOWAIT"));
      assertThrows(
          TenantRegistryException.class, () -> registry.withCompleteInventory(List::copyOf));
      writer.rollback();
    }
  }

  @Test
  void delegatedInventoryLocksEveryTenantWithoutGrantingTableAccess(
      PostgreSqlTestContainer database) throws Exception {
    var registry = new TenantRegistry(database.dataSource());
    registry.migrate();
    String visible = randomAlias();
    String hidden = randomAlias();
    registry.register(didFor(visible), visible, TenantDatabase.forAlias(visible));
    registry.register(didFor(hidden), hidden, TenantDatabase.forAlias(hidden));
    String role = randomAlias();
    var login = new PGSimpleDataSource();
    login.setURL(database.hostJdbcUrl());
    login.setUser(role);
    login.setPassword("maintenance-test-password");
    var maintenance = new TenantRegistry(login);

    try (var admin = database.dataSource().getConnection();
        var permissions = admin.createStatement()) {
      permissions.execute("CREATE ROLE " + role + " LOGIN PASSWORD 'maintenance-test-password'");
      var ungranted =
          assertThrows(
              TenantRegistryException.class,
              () -> maintenance.withMaintenanceInventory(List::copyOf));
      assertEquals(
          "42501", assertInstanceOf(SQLException.class, ungranted.getCause()).getSQLState());
      permissions.execute(
          "GRANT EXECUTE ON FUNCTION public.tenant_registry_maintenance_inventory() TO " + role);
      try (var connection = login.getConnection();
          var statement = connection.createStatement()) {
        assertEquals(
            "42501",
            assertThrows(
                    SQLException.class,
                    () -> statement.executeQuery("SELECT tenant_id FROM public.tenant_registry"))
                .getSQLState());
        assertEquals(
            "42501",
            assertThrows(
                    SQLException.class,
                    () ->
                        statement.executeUpdate(
                            "UPDATE public.tenant_registry SET status = status WHERE alias = '"
                                + visible
                                + "'"))
                .getSQLState());
      }

      admin.setAutoCommit(false);
      var rows =
          maintenance.withMaintenanceInventory(
              records -> {
                var blocked =
                    assertThrows(
                        SQLException.class,
                        () ->
                            permissions.execute(
                                "LOCK TABLE public.tenant_registry IN ROW EXCLUSIVE MODE NOWAIT"));
                assertEquals("55P03", blocked.getSQLState());
                return records.stream().map(TenantRegistry.TenantRecord::alias).toList();
              });
      assertTrue(rows.containsAll(List.of(visible, hidden)));
      admin.rollback();
      permissions.execute("LOCK TABLE public.tenant_registry IN ROW EXCLUSIVE MODE NOWAIT");
      var conflict =
          assertThrows(
              TenantRegistryException.class,
              () -> maintenance.withMaintenanceInventory(List::copyOf));
      assertEquals(
          "55P03", assertInstanceOf(SQLException.class, conflict.getCause()).getSQLState());
      admin.rollback();

      try (var limit =
          admin.prepareStatement(
              "INSERT INTO public.tenant_registry_read_limit (role_name, alias) VALUES (?, ?)")) {
        limit.setString(1, role);
        limit.setString(2, visible);
        limit.executeUpdate();
        admin.commit();
      }
      var refused =
          assertThrows(
              TenantRegistryException.class,
              () -> maintenance.withMaintenanceInventory(List::copyOf));
      assertEquals("42501", assertInstanceOf(SQLException.class, refused.getCause()).getSQLState());
    }
  }

  private TenantRegistry.TenantRecord recordFor(TenantRegistry registry, TenantId tenantId) {
    return registry.list().stream()
        .filter(record -> record.tenantId().equals(tenantId))
        .findFirst()
        .orElseThrow(() -> new AssertionError("no registry record for tenant " + tenantId));
  }

  private Did didFor(String alias) {
    return Did.parse("did:web:" + alias + ".kriyagentic.com");
  }

  /** Starts with a letter, alphanumeric only - always a valid {@link TenantDatabase} alias. */
  private String randomAlias() {
    return "lux" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
  }
}
