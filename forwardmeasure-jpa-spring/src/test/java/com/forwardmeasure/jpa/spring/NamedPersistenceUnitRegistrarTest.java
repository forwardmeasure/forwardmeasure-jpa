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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.forwardmeasure.jpa.core.repository.JpaRepositoryContext;
import jakarta.persistence.EntityManagerFactory;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.support.AbstractBeanDefinition;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;

class NamedPersistenceUnitRegistrarTest {

  @Test
  void registersNothingWhenNoUnitIsDeclared() {
    var registry = new DefaultListableBeanFactory();

    register(new MockEnvironment(), registry);

    assertEquals(0, registry.getBeanDefinitionCount());
  }

  @Test
  void registersEachDeclaredUnitQualifiedAndNeverADefaultCandidate() {
    var registry = new DefaultListableBeanFactory();
    var environment =
        new MockEnvironment()
            .withProperty(
                "forwardmeasure.jpa.persistence-units.billing.packages[0]",
                "com.example.billing.entity")
            .withProperty(
                "forwardmeasure.jpa.persistence-units.billing.properties.hibernate.jdbc.batch_size",
                "50");

    register(environment, registry);

    assertEquals(
        List.of(
            "billingEntityManagerFactory", "billingTransactionManager", "billingRepositoryContext"),
        List.of(registry.getBeanDefinitionNames()));
    assertUnitBean(
        registry, "billingEntityManagerFactory", LocalContainerEntityManagerFactoryBean.class);
    assertUnitBean(registry, "billingTransactionManager", JpaTransactionManager.class);
    assertUnitBean(registry, "billingRepositoryContext", JpaRepositoryContext.class);
    assertEquals(
        EntityManagerFactory.class,
        registry
            .getBeanDefinition("billingEntityManagerFactory")
            .getAttribute(FactoryBean.OBJECT_TYPE_ATTRIBUTE));
  }

  @Test
  void bindsTheDeclaredPackagesAndProperties() {
    var units =
        NamedPersistenceUnitRegistrar.declaredUnits(
            new MockEnvironment()
                .withProperty(
                    "forwardmeasure.jpa.persistence-units.billing.packages",
                    "com.example.billing.entity,com.example.billing.more")
                .withProperty(
                    "forwardmeasure.jpa.persistence-units.billing.properties.hibernate.jdbc.batch_size",
                    "50"));

    var billing = units.get("billing");
    assertTrue(billing.enabled());
    assertEquals(
        List.of("com.example.billing.entity", "com.example.billing.more"), billing.packages());
    assertEquals("50", billing.properties().get("hibernate.jdbc.batch_size"));
  }

  @Test
  void leavesADisabledUnitUnbuilt() {
    var registry = new DefaultListableBeanFactory();

    register(
        new MockEnvironment()
            .withProperty("forwardmeasure.jpa.persistence-units.billing.enabled", "false")
            .withProperty(
                "forwardmeasure.jpa.persistence-units.billing.packages", "com.example.billing"),
        registry);

    assertEquals(0, registry.getBeanDefinitionCount());
  }

  @Test
  void refusesTheDefaultUnitAndAUnitWithoutPackages() {
    assertThrows(
        IllegalStateException.class,
        () ->
            register(
                new MockEnvironment()
                    .withProperty(
                        "forwardmeasure.jpa.persistence-units.default.packages", "com.example"),
                new DefaultListableBeanFactory()));
    assertThrows(
        IllegalStateException.class,
        () ->
            register(
                new MockEnvironment()
                    .withProperty("forwardmeasure.jpa.persistence-units.billing.enabled", "true"),
                new DefaultListableBeanFactory()));
  }

  @Test
  void refusesToReplaceABeanOfTheSameName() {
    var registry = new DefaultListableBeanFactory();
    registry.registerBeanDefinition(
        "billingTransactionManager", new RootBeanDefinition(Object.class));

    assertThrows(
        IllegalStateException.class,
        () ->
            register(
                new MockEnvironment()
                    .withProperty(
                        "forwardmeasure.jpa.persistence-units.billing.packages", "com.example"),
                registry));
  }

  private static void register(MockEnvironment environment, DefaultListableBeanFactory registry) {
    new NamedPersistenceUnitRegistrar(environment, registry)
        .registerBeanDefinitions(null, registry);
  }

  private static void assertUnitBean(
      DefaultListableBeanFactory registry, String name, Class<?> type) {
    var definition = (AbstractBeanDefinition) registry.getBeanDefinition(name);
    assertEquals(type.getName(), definition.getBeanClassName());
    assertFalse(definition.isDefaultCandidate(), name + " is a default candidate");
    assertTrue(definition.isAutowireCandidate(), name + " is not injectable by qualifier");
    var qualifier = definition.getQualifier(Qualifier.class.getName());
    assertEquals("billing", qualifier.getAttribute("value"));
  }
}
