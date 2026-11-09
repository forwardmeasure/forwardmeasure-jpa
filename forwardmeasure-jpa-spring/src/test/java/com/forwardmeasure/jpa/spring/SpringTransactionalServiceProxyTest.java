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
import static org.junit.jupiter.api.Assertions.assertThrows;

import jakarta.transaction.Transactional;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

class SpringTransactionalServiceProxyTest {

  interface Ledger {
    String record(String entry);

    String read();
  }

  static final class LedgerImpl implements Ledger {
    @Override
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public String record(String entry) {
      return entry;
    }

    @Override
    public String read() {
      return "read";
    }
  }

  /** A transaction manager that only records what it was asked to do. */
  static final class RecordingTransactions extends AbstractPlatformTransactionManager {
    final List<String> events = new ArrayList<>();

    @Override
    protected Object doGetTransaction() {
      return new Object();
    }

    @Override
    protected void doBegin(Object transaction, TransactionDefinition definition) {
      events.add("begin propagation=" + definition.getPropagationBehavior());
    }

    @Override
    protected void doCommit(DefaultTransactionStatus status) {
      events.add("commit");
    }

    @Override
    protected void doRollback(DefaultTransactionStatus status) {
      events.add("rollback");
    }
  }

  @Test
  void runsTheJakartaTransactionalMethodsInTheGivenTransactionManager() {
    var transactions = new RecordingTransactions();
    Ledger ledger =
        SpringTransactionalServiceProxy.create(Ledger.class, new LedgerImpl(), transactions);

    assertEquals("entry", ledger.record("entry"));
    assertEquals("read", ledger.read());

    assertEquals(
        List.of("begin propagation=" + TransactionDefinition.PROPAGATION_REQUIRES_NEW, "commit"),
        transactions.events);
  }

  @Test
  void acceptsOnlyAnInterface() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            SpringTransactionalServiceProxy.create(
                LedgerImpl.class, new LedgerImpl(), new RecordingTransactions()));
  }
}
