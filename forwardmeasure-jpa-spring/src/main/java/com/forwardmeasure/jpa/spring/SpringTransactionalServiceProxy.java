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

import java.util.Objects;
import org.aopalliance.intercept.MethodInterceptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.orm.jpa.EntityManagerFactoryInfo;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

/**
 * A portable service behind its interface, with the Jakarta {@code @Transactional} its
 * implementation declares run by one given transaction manager instead of Spring's default one.
 *
 * <p>Spring's own {@code @Transactional} support always uses the default (tenant) transaction
 * manager, and Jakarta's annotation names none. A service of a named persistence unit ({@code
 * forwardmeasure.jpa.persistence-units}) is therefore exposed only through this proxy, made with
 * that unit's {@code @Qualifier("<name>") PlatformTransactionManager}; its interface carries no
 * annotation Spring's auto-proxying would act on. The Spring counterpart of {@code
 * MicronautTransactionalServiceProxy}.
 */
public final class SpringTransactionalServiceProxy {

  private static final Logger LOG = LoggerFactory.getLogger(SpringTransactionalServiceProxy.class);

  private SpringTransactionalServiceProxy() {}

  /** Wrap a portable service interface with the given transaction manager. */
  public static <S> S create(
      Class<S> serviceType, S target, PlatformTransactionManager transactions) {
    Objects.requireNonNull(serviceType, "serviceType");
    Objects.requireNonNull(target, "target");
    Objects.requireNonNull(transactions, "transactions");
    if (!serviceType.isInterface()) {
      throw new IllegalArgumentException(
          "Transactional service type must be an interface: " + serviceType.getName());
    }
    var factory = new ProxyFactory(target);
    factory.setInterfaces(serviceType);
    // The service's own failure reaches its caller and its handler as it is. Anything else failed
    // in the transaction itself (begin, flush at commit, commit, or rollback), and is logged here
    // with the unit, since no later handler knows it.
    ThreadLocal<Throwable> workFailure = new ThreadLocal<>();
    factory.addAdvice(
        (MethodInterceptor)
            invocation -> {
              Throwable outer = workFailure.get();
              workFailure.remove();
              try {
                return invocation.proceed();
              } catch (Throwable failure) {
                if (failure != workFailure.get()) {
                  LOG.warn(
                      "Transaction of {}.{} failed in persistence unit {}: {}",
                      serviceType.getSimpleName(),
                      invocation.getMethod().getName(),
                      unitName(transactions),
                      failure.toString());
                }
                throw failure;
              } finally {
                if (outer == null) workFailure.remove();
                else workFailure.set(outer);
              }
            });
    factory.addAdvice(
        new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
    factory.addAdvice(
        (MethodInterceptor)
            invocation -> {
              try {
                return invocation.proceed();
              } catch (Throwable failure) {
                workFailure.set(failure);
                throw failure;
              }
            });
    return serviceType.cast(factory.getProxy(serviceType.getClassLoader()));
  }

  private static String unitName(PlatformTransactionManager transactions) {
    if (transactions instanceof JpaTransactionManager jpa) {
      if (jpa.getPersistenceUnitName() != null) return jpa.getPersistenceUnitName();
      if (jpa.getEntityManagerFactory() instanceof EntityManagerFactoryInfo info
          && info.getPersistenceUnitName() != null) return info.getPersistenceUnitName();
    }
    return "of " + transactions;
  }
}
