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
package com.forwardmeasure.jpa.micronaut;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.forwardmeasure.jpa.core.repository.JpaRepositoryContext;
import io.micronaut.configuration.hibernate.jpa.JpaConfiguration;
import io.micronaut.configuration.hibernate.jpa.conf.serviceregistry.builder.configures.StandardServiceRegistryBuilderConfigurer;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.annotation.Factory;
import io.micronaut.context.annotation.Requires;
import io.micronaut.inject.qualifiers.Qualifiers;
import io.micronaut.transaction.TransactionCallback;
import io.micronaut.transaction.TransactionOperations;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.hibernate.Session;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.engine.jdbc.connections.spi.MultiTenantConnectionProvider;
import org.junit.jupiter.api.Test;

/**
 * The named persistence units outside tenant routing, without a database: the host's entity
 * managers and tenant connection provider are stand-ins that only say which unit they are.
 */
class NamedPersistenceUnitTest {

  static final String ENVIRONMENT = "named-persistence-unit-test";

  /** The units whose transaction manager ran a transaction, in order. */
  static final List<String> TRANSACTIONS = new ArrayList<>();

  interface Ledger {
    String record(String entry);
  }

  static final class LedgerImpl implements Ledger {
    @Override
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public String record(String entry) {
      return entry;
    }
  }

  @Factory
  @Requires(env = ENVIRONMENT)
  static class HostUnits {
    @Singleton
    @io.micronaut.context.annotation.Primary
    EntityManager defaultEntityManager() {
      return stub(EntityManager.class, "default");
    }

    @Singleton
    @Named("billing")
    EntityManager billingEntityManager() {
      return stub(EntityManager.class, "billing");
    }

    @Singleton
    @io.micronaut.context.annotation.Primary
    TransactionOperations<Session> defaultTransactions() {
      return transactions("default");
    }

    @Singleton
    @Named("billing")
    TransactionOperations<Session> billingTransactions() {
      return transactions("billing");
    }

    @Singleton
    @SuppressWarnings("unchecked")
    MultiTenantConnectionProvider<String> tenantConnectionProvider() {
      return stub(MultiTenantConnectionProvider.class, "tenants");
    }
  }

  @Test
  void anUnqualifiedContextStaysTheDefaultUnitsAndTheNamedUnitHasItsOwn() {
    try (ApplicationContext context =
        start(Map.of(NamedPersistenceUnitConfiguration.PREFIX + ".billing.enabled", "true"))) {
      assertEquals("default", unitOf(context.getBean(JpaRepositoryContext.class)));
      assertEquals(
          "billing",
          unitOf(context.getBean(JpaRepositoryContext.class, Qualifiers.byName("billing"))));
    }
  }

  @Test
  void withoutADeclarationThereIsOnlyTheDefaultUnitsContext() {
    try (ApplicationContext context = start(Map.of())) {
      assertEquals("default", unitOf(context.getBean(JpaRepositoryContext.class)));
      assertFalse(
          context.findBean(JpaRepositoryContext.class, Qualifiers.byName("billing")).isPresent());
    }
  }

  @Test
  void theTenantRoutingSkipsOnlyTheDeclaredUnits() {
    try (ApplicationContext context =
        start(Map.of(NamedPersistenceUnitConfiguration.PREFIX + ".billing.enabled", "true"))) {
      var configurer = context.getBean(StandardServiceRegistryBuilderConfigurer.class);

      assertTrue(routed(context, configurer, "default"));
      assertTrue(routed(context, configurer, "reporting"));
      assertFalse(routed(context, configurer, "billing"));
    }
  }

  @Test
  void aDisabledDeclarationLeavesTheUnitTenantRouted() {
    try (ApplicationContext context =
        start(Map.of(NamedPersistenceUnitConfiguration.PREFIX + ".billing.enabled", "false"))) {
      var configurer = context.getBean(StandardServiceRegistryBuilderConfigurer.class);

      assertTrue(routed(context, configurer, "billing"));
      assertFalse(
          context.findBean(JpaRepositoryContext.class, Qualifiers.byName("billing")).isPresent());
    }
  }

  @Test
  void theServiceProxyFindsTheDefaultOrTheNamedUnitsTransactionManagerItself() {
    try (ApplicationContext context = start(Map.of())) {
      TRANSACTIONS.clear();

      MicronautTransactionalServiceProxy.create(Ledger.class, new LedgerImpl(), context)
          .record("tenant");
      MicronautTransactionalServiceProxy.create(Ledger.class, new LedgerImpl(), context, "billing")
          .record("billing");

      assertEquals(List.of("default", "billing"), TRANSACTIONS);
    }
  }

  @SuppressWarnings("unchecked")
  private static TransactionOperations<Session> transactions(String unit) {
    return (TransactionOperations<Session>)
        Proxy.newProxyInstance(
            TransactionOperations.class.getClassLoader(),
            new Class<?>[] {TransactionOperations.class},
            (proxy, method, arguments) -> {
              // No transaction is active when each service is called: the proxy asks first.
              if (method.getName().equals("findTransactionStatus")) {
                return java.util.Optional.empty();
              }
              if (!method.getName().equals("execute")) {
                throw new UnsupportedOperationException(method.getName());
              }
              TRANSACTIONS.add(unit);
              return ((TransactionCallback<Session, ?>) arguments[1]).call(null);
            });
  }

  private static ApplicationContext start(Map<String, Object> properties) {
    return ApplicationContext.builder()
        .environments(ENVIRONMENT)
        .properties(new HashMap<>(properties))
        .start();
  }

  private static boolean routed(
      ApplicationContext context,
      StandardServiceRegistryBuilderConfigurer configurer,
      String unit) {
    var builder = new StandardServiceRegistryBuilder();
    configurer.configure(new JpaConfiguration(unit, context, null), builder);
    return builder.getSettings().containsKey(AvailableSettings.MULTI_TENANT_IDENTIFIER_RESOLVER);
  }

  private static String unitOf(JpaRepositoryContext context) {
    return context.create(EntityManager::toString);
  }

  private static <T> T stub(Class<T> type, String name) {
    return type.cast(
        Proxy.newProxyInstance(
            type.getClassLoader(),
            new Class<?>[] {type},
            (proxy, method, arguments) ->
                switch (method.getName()) {
                  case "toString" -> name;
                  case "hashCode" -> System.identityHashCode(proxy);
                  case "equals" -> proxy == arguments[0];
                  default -> throw new UnsupportedOperationException(method.getName());
                }));
  }
}
