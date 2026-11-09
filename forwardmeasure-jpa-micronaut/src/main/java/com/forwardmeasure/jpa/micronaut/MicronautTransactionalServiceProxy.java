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

import io.micronaut.context.BeanLocator;
import io.micronaut.core.type.Argument;
import io.micronaut.inject.qualifiers.Qualifiers;
import io.micronaut.transaction.TransactionDefinition;
import io.micronaut.transaction.TransactionOperations;
import io.micronaut.transaction.support.DefaultTransactionDefinition;
import jakarta.transaction.Transactional;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.Objects;
import org.hibernate.Session;

/**
 * Applies Jakarta Transaction semantics to precompiled portable services.
 *
 * <p>Micronaut normally generates transactional AOP at compilation time. The shared service
 * implementations are deliberately compiled without a Micronaut dependency, so the adapter supplies
 * one interface proxy instead of duplicating every domain service in the Micronaut module.
 *
 * <p>A binding passes the bean locator it is given, and the proxy finds the host's Hibernate
 * transaction manager itself: the default (tenant) unit's, or a named unit's ({@link
 * NamedPersistenceUnitConfiguration}). No binding handles a Hibernate type.
 */
public final class MicronautTransactionalServiceProxy {

  @SuppressWarnings({"rawtypes", "unchecked"})
  private static final Argument<TransactionOperations<Session>> SESSION_TRANSACTIONS =
      (Argument) Argument.of(TransactionOperations.class, Session.class);

  private MicronautTransactionalServiceProxy() {}

  /**
   * Wrap a portable service interface with the default persistence unit's transaction manager, the
   * one an unqualified {@code TransactionOperations<Session>} receives.
   */
  public static <S> S create(Class<S> serviceType, S target, BeanLocator beans) {
    Objects.requireNonNull(beans, "beans");
    return create(serviceType, target, beans.getBean(SESSION_TRANSACTIONS));
  }

  /**
   * Wrap a portable service interface with the transaction manager of the named persistence unit
   * {@code persistenceUnit} ({@code jpa.<name>} over {@code datasources.<name>}).
   */
  public static <S> S create(
      Class<S> serviceType, S target, BeanLocator beans, String persistenceUnit) {
    Objects.requireNonNull(beans, "beans");
    Objects.requireNonNull(persistenceUnit, "persistenceUnit");
    return create(
        serviceType,
        target,
        beans.getBean(SESSION_TRANSACTIONS, Qualifiers.byName(persistenceUnit)));
  }

  /**
   * Wrap a portable service interface with the injected framework transaction manager. Kept until
   * every binding passes its bean locator instead.
   */
  public static <S> S create(
      Class<S> serviceType, S target, TransactionOperations<Session> transactions) {
    Objects.requireNonNull(serviceType, "serviceType");
    Objects.requireNonNull(target, "target");
    Objects.requireNonNull(transactions, "transactions");
    if (!serviceType.isInterface()) {
      throw new IllegalArgumentException(
          "Transactional service type must be an interface: " + serviceType.getName());
    }

    Object proxy =
        Proxy.newProxyInstance(
            serviceType.getClassLoader(),
            new Class<?>[] {serviceType},
            (instance, method, arguments) ->
                method.getDeclaringClass() == Object.class
                    ? invokeObjectMethod(instance, serviceType, method, arguments)
                    : invoke(target, method, arguments, transactions));
    return serviceType.cast(proxy);
  }

  private static Object invokeObjectMethod(
      Object proxy, Class<?> serviceType, Method method, Object[] arguments) {
    return switch (method.getName()) {
      case "equals" -> proxy == arguments[0];
      case "hashCode" -> System.identityHashCode(proxy);
      case "toString" -> "MicronautTransactionalServiceProxy[" + serviceType.getName() + "]";
      default -> throw new IllegalStateException("Unsupported Object method: " + method);
    };
  }

  @SuppressWarnings("unchecked")
  private static Object invoke(
      Object target,
      Method serviceMethod,
      Object[] arguments,
      TransactionOperations<Session> transactions)
      throws Throwable {
    Method targetMethod =
        target.getClass().getMethod(serviceMethod.getName(), serviceMethod.getParameterTypes());
    Transactional transactional = targetMethod.getAnnotation(Transactional.class);
    if (transactional == null) {
      transactional = target.getClass().getAnnotation(Transactional.class);
    }
    if (transactional == null) {
      return invokeTarget(target, targetMethod, arguments);
    }

    DefaultTransactionDefinition definition =
        new DefaultTransactionDefinition(
            TransactionDefinition.Propagation.valueOf(transactional.value().name()));
    definition.setRollbackOn(Arrays.asList(transactional.rollbackOn()));
    definition.setDontRollbackOn(Arrays.asList(transactional.dontRollbackOn()));
    return transactions.execute(
        definition, status -> invokeTarget(target, targetMethod, arguments));
  }

  private static Object invokeTarget(Object target, Method method, Object[] arguments)
      throws Exception {
    try {
      return method.invoke(target, arguments);
    } catch (InvocationTargetException failure) {
      Throwable cause = failure.getCause();
      if (cause instanceof Error error) {
        throw error;
      }
      if (cause instanceof Exception exception) {
        throw exception;
      }
      throw new IllegalStateException(cause);
    }
  }
}
