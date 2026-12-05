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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.micronaut.context.BeanLocator;
import io.micronaut.core.type.Argument;
import io.micronaut.data.connection.ConnectionDefinition;
import io.micronaut.data.connection.ConnectionStatus;
import io.micronaut.data.connection.support.AbstractConnectionOperations;
import io.micronaut.transaction.exceptions.IllegalTransactionStateException;
import io.micronaut.transaction.exceptions.TransactionUsageException;
import io.micronaut.transaction.impl.DefaultTransactionStatus;
import io.micronaut.transaction.support.AbstractDefaultTransactionOperations;
import jakarta.transaction.Transactional;
import jakarta.transaction.Transactional.TxType;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.hibernate.Session;
import org.hibernate.Transaction;
import org.junit.jupiter.api.Test;

/**
 * The proxy's propagation on Micronaut's own transaction engine ({@link
 * AbstractDefaultTransactionOperations}, the base of Micronaut's Hibernate transaction manager),
 * over stand-in sessions that only record whether a transaction was begun on them. No database:
 * what is under test is how the proxy asks Micronaut for each Jakarta {@link TxType}.
 *
 * <p>Micronaut runs NEVER, SUPPORTS and NOT_SUPPORTED work under a "no transaction" status, and a
 * REQUIRED call nested in one joins it instead of beginning a transaction. A unit of work that
 * refuses its caller's transaction (NEVER) and hands off to a REQUIRED service then ran with no
 * transaction; these tests hold the proxy to Jakarta's semantics.
 */
class MicronautTransactionalServiceProxyTest {

  /** Stand-in Hibernate sessions: each records the transactions begun and committed on it. */
  static final class StandInSessions extends AbstractConnectionOperations<Session> {
    final AtomicInteger begun = new AtomicInteger();
    final AtomicInteger committed = new AtomicInteger();
    final AtomicInteger rolledBack = new AtomicInteger();

    @Override
    protected Session openConnection(ConnectionDefinition definition) {
      boolean[] joined = {false};
      Transaction transaction =
          (Transaction)
              Proxy.newProxyInstance(
                  Transaction.class.getClassLoader(),
                  new Class<?>[] {Transaction.class},
                  (proxy, method, arguments) ->
                      switch (method.getName()) {
                        case "commit" -> {
                          joined[0] = false;
                          committed.incrementAndGet();
                          yield null;
                        }
                        case "rollback" -> {
                          joined[0] = false;
                          rolledBack.incrementAndGet();
                          yield null;
                        }
                        case "isActive" -> joined[0];
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == arguments[0];
                        case "toString" -> "stand-in transaction";
                        default -> throw new UnsupportedOperationException(method.toString());
                      });
      return (Session)
          Proxy.newProxyInstance(
              Session.class.getClassLoader(),
              new Class<?>[] {Session.class},
              (proxy, method, arguments) ->
                  switch (method.getName()) {
                    case "beginTransaction" -> {
                      joined[0] = true;
                      begun.incrementAndGet();
                      yield transaction;
                    }
                    case "getTransaction" -> transaction;
                    case "isJoinedToTransaction" -> joined[0];
                    case "isOpen" -> true;
                    case "close" -> null;
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == arguments[0];
                    case "toString" -> "stand-in session";
                    default ->
                        throw new UnsupportedOperationException(
                            method + " " + Arrays.toString(arguments));
                  });
    }

    @Override
    protected void setupConnection(ConnectionStatus<Session> status) {}

    @Override
    protected void closeConnection(ConnectionStatus<Session> status) {}
  }

  /**
   * Micronaut's transaction engine, beginning and ending Hibernate transactions as its own does.
   */
  static final class Transactions extends AbstractDefaultTransactionOperations<Session> {
    io.micronaut.transaction.TransactionDefinition lastDefinition;

    Transactions(StandInSessions sessions) {
      super(sessions, sessions);
    }

    @Override
    protected void doBegin(DefaultTransactionStatus<Session> status) {
      lastDefinition = status.getTransactionDefinition();
      status.setTransaction(status.getConnection().beginTransaction());
    }

    @Override
    protected void doCommit(DefaultTransactionStatus<Session> status) {
      ((Transaction) status.getTransaction()).commit();
    }

    @Override
    protected void doRollback(DefaultTransactionStatus<Session> status) {
      ((Transaction) status.getTransaction()).rollback();
    }

    @Override
    public Session getConnection() {
      return findTransactionStatus().orElseThrow().getConnection();
    }

    /** Whether the current session is joined to a transaction, as a repository checks. */
    boolean joined() {
      return findTransactionStatus()
          .map(status -> status.getConnection().isJoinedToTransaction())
          .orElse(false);
    }
  }

  public interface Work {
    <T> T run(Supplier<T> work);
  }

  @Transactional
  public static class Required implements Work {
    public <T> T run(Supplier<T> work) {
      return work.get();
    }
  }

  @Transactional(TxType.MANDATORY)
  public static class Mandatory implements Work {
    public <T> T run(Supplier<T> work) {
      return work.get();
    }
  }

  @Transactional(TxType.NEVER)
  public static class Never implements Work {
    public <T> T run(Supplier<T> work) {
      return work.get();
    }
  }

  @Transactional(TxType.SUPPORTS)
  public static class Supports implements Work {
    public <T> T run(Supplier<T> work) {
      return work.get();
    }
  }

  @Transactional(TxType.NOT_SUPPORTED)
  public static class NotSupported implements Work {
    public <T> T run(Supplier<T> work) {
      return work.get();
    }
  }

  private final StandInSessions sessions = new StandInSessions();
  private final Transactions transactions = new Transactions(sessions);
  private final BeanLocator beans = holding(transactions);

  private Work proxied(Work work) {
    return MicronautTransactionalServiceProxy.create(Work.class, work, beans);
  }

  @Test
  void aSnapshotUsesItsOwnReadOnlyRepeatableReadTransactionAndLeavesTheCallerUnchanged() {
    var adapter = new MicronautRepositoryTransactions(transactions);
    adapter.execute(
        () -> {
          var writer = transactions.getConnection();
          var writerDefinition = transactions.lastDefinition;
          var failure = new IllegalStateException("reader failed");
          assertEquals(
              failure,
              assertThrows(
                  IllegalStateException.class,
                  () ->
                      adapter.readSnapshot(
                          () -> {
                            org.junit.jupiter.api.Assertions.assertNotSame(
                                writer, transactions.getConnection());
                            var definition = transactions.lastDefinition;
                            assertEquals(
                                io.micronaut.transaction.TransactionDefinition.Propagation
                                    .REQUIRES_NEW,
                                definition.getPropagationBehavior());
                            assertEquals(
                                io.micronaut.transaction.TransactionDefinition.Isolation
                                    .REPEATABLE_READ,
                                definition.getIsolationLevel().orElseThrow());
                            assertTrue(definition.isReadOnly().orElseThrow());
                            throw failure;
                          })));
          org.junit.jupiter.api.Assertions.assertSame(writer, transactions.getConnection());
          assertFalse(writerDefinition.isReadOnly().orElse(false));
          return null;
        });
    assertEquals(2, sessions.begun.get());
    assertEquals(1, sessions.rolledBack.get());
    assertEquals(1, sessions.committed.get());
  }

  @Test
  void aRequiredServiceCalledFromWorkThatRefusedATransactionBeginsItsOwn() {
    var required = proxied(new Required());
    var never = proxied(new Never());
    assertTrue(never.run(() -> required.run(transactions::joined)));
    assertEquals(1, sessions.begun.get());
    assertEquals(1, sessions.committed.get());
  }

  @Test
  void aRequiredServiceCalledWithoutATransactionUnderSupportsOrNotSupportedBeginsItsOwn() {
    var required = proxied(new Required());
    assertTrue(proxied(new Supports()).run(() -> required.run(transactions::joined)));
    assertTrue(proxied(new NotSupported()).run(() -> required.run(transactions::joined)));
    assertEquals(2, sessions.committed.get());
  }

  @Test
  void workThatNeedsNoTransactionRunsWithoutOne() {
    assertFalse(proxied(new Never()).run(transactions::joined));
    assertFalse(proxied(new Supports()).run(transactions::joined));
    assertFalse(proxied(new NotSupported()).run(transactions::joined));
    assertEquals(0, sessions.begun.get());
  }

  @Test
  void aRequiredServiceJoinsTheTransactionItIsCalledIn() {
    var required = proxied(new Required());
    var supports = proxied(new Supports());
    assertTrue(required.run(() -> required.run(() -> supports.run(transactions::joined))));
    assertEquals(1, sessions.begun.get());
    assertEquals(1, sessions.committed.get());
  }

  @Test
  void notSupportedSuspendsTheCallersTransactionAndANestedRequiredBeginsAnother() {
    var required = proxied(new Required());
    var notSupported = proxied(new NotSupported());
    assertTrue(
        required.run(
            () -> {
              assertFalse(notSupported.run(transactions::joined));
              return notSupported.run(() -> required.run(transactions::joined));
            }));
    assertEquals(2, sessions.begun.get());
    assertEquals(2, sessions.committed.get());
  }

  @Test
  void aMandatoryServiceRefusesToRunWithoutATransactionEvenUnderNoTransactionWork() {
    var mandatory = proxied(new Mandatory());
    assertThrows(IllegalTransactionStateException.class, () -> mandatory.run(() -> true));
    assertThrows(
        IllegalTransactionStateException.class,
        () -> proxied(new Never()).run(() -> mandatory.run(() -> true)));
    assertTrue(proxied(new Required()).run(() -> mandatory.run(transactions::joined)));
  }

  @Test
  void workThatRefusesATransactionFailsInsideOneAndTheTransactionRollsBack() {
    var never = proxied(new Never());
    assertThrows(
        TransactionUsageException.class,
        () -> proxied(new Required()).run(() -> never.run(() -> true)));
    assertEquals(0, sessions.committed.get());
    assertEquals(1, sessions.rolledBack.get());
  }

  /** A bean locator holding only the default unit's transaction manager, all the proxy asks. */
  private static BeanLocator holding(Transactions manager) {
    return (BeanLocator)
        Proxy.newProxyInstance(
            BeanLocator.class.getClassLoader(),
            new Class<?>[] {BeanLocator.class},
            (locator, method, arguments) -> {
              if (method.getName().equals("getBean")
                  && arguments.length == 1
                  && arguments[0] instanceof Argument<?> type
                  && type.getType() == io.micronaut.transaction.TransactionOperations.class) {
                return manager;
              }
              throw new UnsupportedOperationException(method + " " + Arrays.toString(arguments));
            });
  }
}
