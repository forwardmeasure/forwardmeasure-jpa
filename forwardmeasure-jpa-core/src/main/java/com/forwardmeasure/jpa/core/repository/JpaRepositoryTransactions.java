/*
 * Licensed to the Apache Software Foundation (ASF) under one or more contributor license
 * agreements. See the NOTICE file distributed with this work for additional information regarding
 * copyright ownership. The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with the License. You may obtain a
 * copy of the License at https://www.apache.org/licenses/LICENSE-2.0 Unless required by applicable
 * law or agreed to in writing, software distributed under the License is distributed on an "AS IS"
 * BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and limitations under the License.
 */
package com.forwardmeasure.jpa.core.repository;

import jakarta.persistence.EntityManagerFactory;
import java.util.Objects;
import java.util.function.Function;
import org.hibernate.SessionFactory;
import org.hibernate.Transaction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Independent tenant transactions for asynchronous repository work outside request transactions.
 */
public final class JpaRepositoryTransactions {
  private static final Logger LOG = LoggerFactory.getLogger(JpaRepositoryTransactions.class);

  private final SessionFactory sessions;

  public JpaRepositoryTransactions(EntityManagerFactory factory) {
    sessions = Objects.requireNonNull(factory, "factory").unwrap(SessionFactory.class);
  }

  /**
   * Runs {@code work} in its own transaction on tenant {@code tenantId}'s session of the tenant
   * persistence unit. A failure is rethrown as it is, after a log line that names the tenant and
   * whether the work, the commit, or the rollback failed.
   */
  public <T> T execute(String tenantId, Function<JpaRepositoryContext, T> work) {
    Objects.requireNonNull(tenantId, "tenantId");
    Objects.requireNonNull(work, "work");
    try (var session = sessions.withOptions().tenantIdentifier((Object) tenantId).openSession()) {
      Transaction transaction;
      try {
        transaction = session.beginTransaction();
      } catch (RuntimeException | Error failure) {
        LOG.warn(
            "Could not begin tenant {}'s transaction in the tenant persistence unit: {}",
            tenantId,
            failure.toString());
        throw failure;
      }
      T result;
      try {
        result = work.apply(new JpaRepositoryContext(session));
      } catch (RuntimeException | Error failure) {
        LOG.warn(
            "Rolling back tenant {}'s transaction in the tenant persistence unit: the work failed"
                + " with {}",
            tenantId,
            failure.toString());
        rollback(tenantId, transaction, failure);
        throw failure;
      }
      try {
        transaction.commit();
      } catch (RuntimeException | Error failure) {
        LOG.warn(
            "Could not commit tenant {}'s transaction in the tenant persistence unit: {}",
            tenantId,
            failure.toString());
        rollback(tenantId, transaction, failure);
        throw failure;
      }
      return result;
    }
  }

  private static void rollback(String tenantId, Transaction transaction, Throwable failure) {
    try {
      if (transaction.isActive()) transaction.rollback();
    } catch (RuntimeException rollbackFailure) {
      LOG.error(
          "Could not roll back tenant {}'s transaction in the tenant persistence unit",
          tenantId,
          rollbackFailure);
      failure.addSuppressed(rollbackFailure);
    }
  }
}
