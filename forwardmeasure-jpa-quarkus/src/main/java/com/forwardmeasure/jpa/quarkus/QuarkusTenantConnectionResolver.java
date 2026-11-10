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

import com.forwardmeasure.jpa.datasource.TenantConnections;
import com.forwardmeasure.jpa.datasource.TenantDataSourceRegistry;
import com.forwardmeasure.jpa.liquibase.TenantDatabaseResolver;
import com.forwardmeasure.jpa.tenancy.FunctionalSchema;
import com.forwardmeasure.jpa.tenancy.TenantDatabase;
import com.forwardmeasure.jpa.tenancy.TenantScope;
import com.forwardmeasure.platform.identifiers.TenantId;
import io.quarkus.arc.Unremovable;
import io.quarkus.hibernate.orm.PersistenceUnitExtension;
import io.quarkus.hibernate.orm.runtime.tenant.TenantConnectionResolver;
import io.quarkus.narayana.jta.QuarkusTransaction;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.hibernate.engine.jdbc.connections.spi.ConnectionProvider;

/** Resolves a trusted tenant ID through the registry before acquiring its database connection. */
@PersistenceUnitExtension
@ApplicationScoped
@Unremovable
public class QuarkusTenantConnectionResolver implements TenantConnectionResolver {

  @Inject TenantDataSourceRegistry registry;
  @Inject TenantDatabaseResolver resolver;
  @Inject FunctionalSchema functionalSchema;

  /**
   * The app's own default Agroal-managed {@code DataSource} (from {@code quarkus.datasource.*}) -
   * used only when {@code tenantId} is {@link TenantScope#UNBOUND_IDENTIFIER} ({@link
   * QuarkusTenantResolver#getDefaultTenantId()}'s sentinel for "no tenant scope open yet", e.g.
   * Hibernate's own boot-time dialect/version check). Unlike Hibernate's {@code
   * MultiTenantConnectionProvider} SPI (used by the Spring/Micronaut integrations, which get a
   * dedicated {@code getAnyConnection()} method for exactly this case, bypassing tenant resolution
   * entirely), Quarkus's {@link TenantConnectionResolver} SPI only exposes {@link #resolve(String)}
   * - real, confirmed live 2026-09-22: with no special case here, {@code
   * resolve(UNBOUND_IDENTIFIER)} tried to construct a real {@link TenantDatabase} from the
   * sentinel, which always throws (the sentinel deliberately never satisfies {@link
   * TenantDatabase}'s own validation - see its compact constructor), crashing every Quarkus
   * deployment's very first Hibernate bootstrap connection attempt. Injected as {@link Instance}
   * rather than directly, mirroring {@code QuarkusTenantDataSourceProducer#tenantRegistry}'s own
   * reasoning: not every consumer of this module configures a datasource, and {@link Instance}
   * stays resolvable at CDI build-time validation regardless - only actually evaluated the first
   * time this sentinel is really seen, which cannot happen for a deployment with no persistence
   * unit (and therefore no datasource) at all, since this class only activates as a {@link
   * PersistenceUnitExtension}.
   */
  @Inject Instance<DataSource> bootstrapDataSource;

  @Override
  public ConnectionProvider resolve(String tenantId) {
    if (TenantScope.UNBOUND_IDENTIFIER.equals(tenantId)) {
      return new PlainConnectionProvider(bootstrapDataSource.get());
    }
    // Hibernate caches providers. Resolve lifecycle status when the cached provider acquires
    // each connection, not just when Hibernate first creates the provider.
    TenantId trustedTenant;
    try {
      trustedTenant = TenantId.parse(tenantId);
    } catch (IllegalArgumentException failure) {
      throw new IllegalArgumentException(
          "Hibernate asked the "
              + functionalSchema
              + " tenant unit for a connection with tenant identifier '"
              + tenantId
              + "', which is not a tenant id",
          failure);
    }
    return new SchemaConnectionProvider(
        tenantId,
        () -> {
          // The control-plane query must not enlist in the tenant database transaction.
          TenantDatabase database =
              QuarkusTransaction.suspendingExisting().call(() -> resolver.resolve(trustedTenant));
          return registry.dataSourceFor(database);
        },
        functionalSchema);
  }

  private static final class PlainConnectionProvider implements ConnectionProvider {

    private static final long serialVersionUID = 1L;

    private final DataSource dataSource;

    private PlainConnectionProvider(DataSource dataSource) {
      this.dataSource = dataSource;
    }

    @Override
    public Connection getConnection() throws SQLException {
      return dataSource.getConnection();
    }

    @Override
    public void closeConnection(Connection connection) throws SQLException {
      if (connection == null || connection.isClosed()) {
        return;
      }
      connection.close();
    }

    @Override
    public boolean supportsAggressiveRelease() {
      return false;
    }

    @Override
    public boolean isUnwrappableAs(Class<?> unwrapType) {
      return unwrapType.isInstance(this);
    }

    @Override
    public <T> T unwrap(Class<T> unwrapType) {
      if (isUnwrappableAs(unwrapType)) {
        return unwrapType.cast(this);
      }
      throw new IllegalArgumentException("Unsupported unwrap type " + unwrapType.getName());
    }
  }

  private static final class SchemaConnectionProvider implements ConnectionProvider {

    private static final long serialVersionUID = 1L;

    private final String tenantId;
    private final java.util.function.Supplier<DataSource> dataSource;
    private final FunctionalSchema schema;

    private SchemaConnectionProvider(
        String tenantId,
        java.util.function.Supplier<DataSource> dataSource,
        FunctionalSchema schema) {
      this.tenantId = tenantId;
      this.dataSource = dataSource;
      this.schema = schema;
    }

    @Override
    public Connection getConnection() throws SQLException {
      return TenantConnections.open(tenantId, schema, dataSource);
    }

    @Override
    public void closeConnection(Connection connection) throws SQLException {
      if (connection == null || connection.isClosed()) {
        return;
      }
      connection.close();
    }

    @Override
    public boolean supportsAggressiveRelease() {
      return false;
    }

    @Override
    public boolean isUnwrappableAs(Class<?> unwrapType) {
      return unwrapType.isInstance(this);
    }

    @Override
    public <T> T unwrap(Class<T> unwrapType) {
      if (isUnwrappableAs(unwrapType)) {
        return unwrapType.cast(this);
      }
      throw new IllegalArgumentException("Unsupported unwrap type " + unwrapType.getName());
    }
  }
}
