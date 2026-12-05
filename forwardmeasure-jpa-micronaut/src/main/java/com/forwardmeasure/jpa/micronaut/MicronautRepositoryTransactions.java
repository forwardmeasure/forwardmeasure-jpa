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
package com.forwardmeasure.jpa.micronaut;

import com.forwardmeasure.jpa.tenancy.TenantScope;
import io.micronaut.transaction.TransactionOperations;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import org.hibernate.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Framework transaction adapter; consumers never handle Hibernate sessions. */
@Singleton
public final class MicronautRepositoryTransactions {
  private static final Logger LOG = LoggerFactory.getLogger(MicronautRepositoryTransactions.class);

  private final TransactionOperations<Session> transactions;
  private final Optional<TenantScope> tenants;

  public MicronautRepositoryTransactions(TransactionOperations<Session> transactions) {
    this.transactions = Objects.requireNonNull(transactions, "transactions");
    this.tenants = Optional.empty();
  }

  /** The tenant scope only names the tenant when a transaction itself fails. */
  @Inject
  public MicronautRepositoryTransactions(
      TransactionOperations<Session> transactions, TenantScope tenants) {
    this.transactions = Objects.requireNonNull(transactions, "transactions");
    this.tenants = Optional.of(Objects.requireNonNull(tenants, "tenants"));
  }

  public <T> T execute(Supplier<T> work) {
    return execute(work, false);
  }

  /** A new, read-only transaction on the tenant connection at repeatable-read isolation. */
  public <T> T readSnapshot(Supplier<T> work) {
    return execute(work, true);
  }

  private <T> T execute(Supplier<T> work, boolean snapshot) {
    Objects.requireNonNull(work, "work");
    var definition =
        new io.micronaut.transaction.support.DefaultTransactionDefinition(
            io.micronaut.transaction.TransactionDefinition.Propagation.REQUIRES_NEW);
    if (snapshot) {
      definition.setIsolationLevel(
          io.micronaut.transaction.TransactionDefinition.Isolation.REPEATABLE_READ);
      definition.setReadOnly(true);
    }
    RuntimeException[] workFailure = new RuntimeException[1];
    try {
      return transactions.execute(
          definition,
          status -> {
            try {
              return work.get();
            } catch (RuntimeException failure) {
              workFailure[0] = failure;
              throw failure;
            }
          });
    } catch (RuntimeException failure) {
      // The work's own failure reaches the caller as it is; anything else failed in the
      // transaction itself (begin, flush at commit, commit, or rollback).
      if (failure != workFailure[0]) {
        LOG.warn(
            "A new transaction in the tenant persistence unit ({}) failed: {}",
            tenants
                .flatMap(TenantScope::current)
                .map(tenant -> "tenant " + tenant)
                .orElse("no tenant bound"),
            failure.toString());
      }
      throw failure;
    }
  }
}
