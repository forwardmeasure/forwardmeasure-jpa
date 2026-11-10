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

import com.forwardmeasure.jpa.tenancy.TenantScope;
import io.micronaut.context.BeanLocator;
import io.micronaut.core.type.Argument;
import io.micronaut.inject.qualifiers.Qualifiers;
import io.micronaut.transaction.TransactionDefinition;
import io.micronaut.transaction.TransactionOperations;
import io.micronaut.transaction.TransactionStatus;
import io.micronaut.transaction.exceptions.IllegalTransactionStateException;
import io.micronaut.transaction.support.DefaultTransactionDefinition;
import jakarta.transaction.Transactional;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.Supplier;
import org.hibernate.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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
 *
 * <p>Jakarta semantics, not Micronaut's, decide whether a transaction is active. Micronaut runs
 * {@code NEVER}, {@code SUPPORTS} and {@code NOT_SUPPORTED} work under a "no transaction" status,
 * and a {@code REQUIRED} or {@code MANDATORY} call nested in it joins that status instead of
 * beginning a transaction (or failing), so the nested work would run with no transaction at all.
 * The proxy therefore asks whether the current session is actually joined to a transaction, and
 * maps each {@link Transactional.TxType} onto Micronaut accordingly: work that needs no transaction
 * and finds none runs as it is, without a status; {@code REQUIRED} with none begins one ({@code
 * REQUIRES_NEW}); {@code MANDATORY} with none fails.
 */
public final class MicronautTransactionalServiceProxy {

  private static final Logger LOG =
      LoggerFactory.getLogger(MicronautTransactionalServiceProxy.class);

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
    return wrap(
        serviceType,
        target,
        beans.getBean(SESSION_TRANSACTIONS),
        "the tenant persistence unit",
        () -> currentTenant(beans));
  }

  /**
   * Wrap a portable service interface with the transaction manager of the named persistence unit
   * {@code persistenceUnit} ({@code jpa.<name>} over {@code datasources.<name>}).
   */
  public static <S> S create(
      Class<S> serviceType, S target, BeanLocator beans, String persistenceUnit) {
    Objects.requireNonNull(beans, "beans");
    Objects.requireNonNull(persistenceUnit, "persistenceUnit");
    return wrap(
        serviceType,
        target,
        beans.getBean(SESSION_TRANSACTIONS, Qualifiers.byName(persistenceUnit)),
        "persistence unit " + persistenceUnit,
        () -> "outside tenant routing");
  }

  /**
   * Names the bound tenant for a failure message. Describing a failure must never replace it, so a
   * lookup that fails says so instead.
   */
  private static String currentTenant(BeanLocator beans) {
    try {
      return beans
          .findBean(TenantScope.class)
          .flatMap(TenantScope::current)
          .map(tenant -> "tenant " + tenant)
          .orElse("no tenant bound");
    } catch (RuntimeException failure) {
      return "tenant unknown: " + failure;
    }
  }

  private static <S> S wrap(
      Class<S> serviceType,
      S target,
      TransactionOperations<Session> transactions,
      String unit,
      Supplier<String> tenant) {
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
                    : invoke(target, method, arguments, transactions, unit, tenant));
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
      TransactionOperations<Session> transactions,
      String unit,
      Supplier<String> tenant)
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

    boolean active = inTransaction(transactions);
    TransactionDefinition.Propagation propagation =
        switch (transactional.value()) {
          case REQUIRED ->
              active
                  ? TransactionDefinition.Propagation.REQUIRED
                  : TransactionDefinition.Propagation.REQUIRES_NEW;
          case REQUIRES_NEW -> TransactionDefinition.Propagation.REQUIRES_NEW;
          case MANDATORY -> {
            if (!active) {
              throw new IllegalTransactionStateException(
                  "No existing transaction found for transaction marked with propagation"
                      + " 'mandatory': "
                      + targetMethod
                      + " in "
                      + unit
                      + " ("
                      + tenant.get()
                      + ")");
            }
            yield TransactionDefinition.Propagation.MANDATORY;
          }
          case SUPPORTS -> active ? TransactionDefinition.Propagation.SUPPORTS : null;
          case NOT_SUPPORTED -> active ? TransactionDefinition.Propagation.NOT_SUPPORTED : null;
          case NEVER -> active ? TransactionDefinition.Propagation.NEVER : null;
        };
    if (propagation == null) {
      return invokeTarget(target, targetMethod, arguments);
    }
    DefaultTransactionDefinition definition = new DefaultTransactionDefinition(propagation);
    definition.setRollbackOn(Arrays.asList(transactional.rollbackOn()));
    definition.setDontRollbackOn(Arrays.asList(transactional.dontRollbackOn()));
    Throwable[] workFailure = new Throwable[1];
    try {
      return transactions.execute(
          definition,
          status -> {
            try {
              return invokeTarget(target, targetMethod, arguments);
            } catch (Exception | Error failure) {
              workFailure[0] = failure;
              throw failure;
            }
          });
    } catch (Throwable failure) {
      // The service's own failure reaches its caller and its handler as it is. Anything else
      // failed in the transaction itself (begin, flush at commit, commit, or rollback).
      if (failure != workFailure[0]) {
        LOG.warn(
            "Transaction {} of {}.{} failed in {} ({}): {}",
            propagation,
            targetMethod.getDeclaringClass().getSimpleName(),
            targetMethod.getName(),
            unit,
            tenant.get(),
            failure.toString());
      }
      throw failure;
    }
  }

  /**
   * Whether this unit's current session is joined to a transaction: Micronaut's current status may
   * be a "no transaction" one, which a nested call must not mistake for a transaction.
   */
  private static boolean inTransaction(TransactionOperations<Session> transactions) {
    return transactions
        .findTransactionStatus()
        .map(TransactionStatus::getConnection)
        .map(Session::isJoinedToTransaction)
        .orElse(false);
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
