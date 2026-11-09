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

import com.forwardmeasure.jpa.core.repository.JpaRepositoryContext;
import jakarta.persistence.EntityManagerFactory;
import java.util.HashMap;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.beans.factory.config.RuntimeBeanReference;
import org.springframework.beans.factory.support.AutowireCandidateQualifier;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.ImportBeanDefinitionRegistrar;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotationMetadata;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.support.SharedEntityManagerBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;

/**
 * Builds each persistence unit {@code forwardmeasure.jpa.persistence-units.<name>} declares: a unit
 * over the application's own {@code DataSource} (the control-plane database), with the declared
 * packages' entities only, never routed to a tenant. Each unit gets three beans, all qualified
 * {@code @Qualifier("<name>")} and none a default candidate, so Spring Boot's tenant unit, its
 * transaction manager, and this adapter's unqualified repository context remain what every
 * unqualified injection point receives and what Boot's auto-configuration backs off for:
 *
 * <ul>
 *   <li>{@code <name>EntityManagerFactory}, a {@link LocalContainerEntityManagerFactoryBean};
 *   <li>{@code <name>TransactionManager}, a {@link JpaTransactionManager} over that factory;
 *   <li>{@code <name>RepositoryContext}, the {@link JpaRepositoryContext} the unit's repositories
 *       are made over: its transaction-bound shared entity manager.
 * </ul>
 *
 * <p>Boot's {@code HibernatePropertiesCustomizer}s, the tenant routing among them, apply to Boot's
 * own unit only. A service of a named unit runs in that unit's transactions through {@link
 * SpringTransactionalServiceProxy}.
 */
final class NamedPersistenceUnitRegistrar implements ImportBeanDefinitionRegistrar {

  /** Where the named units are declared. */
  static final String PREFIX = "forwardmeasure.jpa.persistence-units";

  private final Environment environment;
  private final BeanFactory beanFactory;

  NamedPersistenceUnitRegistrar(Environment environment, BeanFactory beanFactory) {
    this.environment = environment;
    this.beanFactory = beanFactory;
  }

  /** The declared units by name, enabled or not. */
  static Map<String, NamedPersistenceUnitProperties> declaredUnits(Environment environment) {
    return Binder.get(environment)
        .bind(PREFIX, Bindable.mapOf(String.class, NamedPersistenceUnitProperties.class))
        .orElse(Map.of());
  }

  @Override
  public void registerBeanDefinitions(
      AnnotationMetadata importingClassMetadata, BeanDefinitionRegistry registry) {
    declaredUnits(environment)
        .forEach(
            (name, unit) -> {
              if (unit.enabled()) {
                register(registry, name, unit);
              }
            });
  }

  private void register(
      BeanDefinitionRegistry registry, String name, NamedPersistenceUnitProperties unit) {
    if (name.isBlank() || name.equals("default")) {
      throw new IllegalStateException(
          PREFIX + " declares a unit named '" + name + "'; the default unit is the tenant unit");
    }
    if (unit.packages().isEmpty()) {
      throw new IllegalStateException(PREFIX + '.' + name + ".packages names no entity packages");
    }
    String factoryName = name + "EntityManagerFactory";

    var factory = new RootBeanDefinition(LocalContainerEntityManagerFactoryBean.class);
    factory.setInstanceSupplier(() -> entityManagerFactory(name, factoryName, unit));
    factory.setAttribute(FactoryBean.OBJECT_TYPE_ATTRIBUTE, EntityManagerFactory.class);
    registerQualified(registry, factoryName, factory, name);

    var transactions = new RootBeanDefinition(JpaTransactionManager.class);
    transactions
        .getPropertyValues()
        .add("entityManagerFactory", new RuntimeBeanReference(factoryName));
    registerQualified(registry, name + "TransactionManager", transactions, name);

    var sharedEntityManager = new RootBeanDefinition(SharedEntityManagerBean.class);
    sharedEntityManager
        .getPropertyValues()
        .add("entityManagerFactory", new RuntimeBeanReference(factoryName));
    var context = new RootBeanDefinition(JpaRepositoryContext.class);
    context.getConstructorArgumentValues().addIndexedArgumentValue(0, sharedEntityManager);
    registerQualified(registry, name + "RepositoryContext", context, name);
  }

  private LocalContainerEntityManagerFactoryBean entityManagerFactory(
      String name, String factoryName, NamedPersistenceUnitProperties unit) {
    var dataSource = ((AutowireCapableBeanFactory) beanFactory).resolveNamedBean(DataSource.class);
    // Closed before the data source it draws its connections from.
    ((ConfigurableBeanFactory) beanFactory)
        .registerDependentBean(dataSource.getBeanName(), factoryName);
    Map<String, Object> properties = new HashMap<>();
    // Liquibase owns every schema; a unit turns generation on only by saying so.
    properties.put("hibernate.hbm2ddl.auto", "none");
    properties.putAll(unit.properties());

    var factory = new LocalContainerEntityManagerFactoryBean();
    factory.setPersistenceUnitName(name);
    factory.setDataSource(dataSource.getBeanInstance());
    factory.setPackagesToScan(unit.packages().toArray(String[]::new));
    factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
    factory.setJpaPropertyMap(properties);
    return factory;
  }

  private static void registerQualified(
      BeanDefinitionRegistry registry,
      String beanName,
      RootBeanDefinition definition,
      String unitName) {
    if (registry.containsBeanDefinition(beanName)) {
      throw new IllegalStateException(
          "Bean '"
              + beanName
              + "' already exists; forwardmeasure-jpa-spring builds persistence unit '"
              + unitName
              + "' from "
              + PREFIX);
    }
    definition.addQualifier(new AutowireCandidateQualifier(Qualifier.class, unitName));
    definition.setDefaultCandidate(false);
    registry.registerBeanDefinition(beanName, definition);
  }
}
