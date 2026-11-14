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
package com.forwardmeasure.jpa.core.service;

import com.forwardmeasure.jpa.core.entity.AbstractBaseEntity;
import com.forwardmeasure.jpa.core.query.JpaSpecification;
import com.forwardmeasure.jpa.core.query.KeysetPage;
import com.forwardmeasure.jpa.core.query.KeysetPageRequest;
import com.forwardmeasure.jpa.core.query.Page;
import com.forwardmeasure.jpa.core.query.PageRequest;
import jakarta.persistence.LockModeType;
import java.io.Serializable;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

@SuppressWarnings("unchecked")
public interface AbstractBaseService<T extends AbstractBaseEntity<I>, I extends Serializable> {

  void persist(T entity);

  void persistAndFlush(T entity);

  T merge(T entity);

  void delete(T entity);

  boolean isPersistent(T entity);

  T findById(I id);

  T findById(I id, LockModeType lockMode);

  Optional<T> findByIdOptional(I id);

  Optional<T> findByIdOptional(I id, LockModeType lockMode);

  List<T> listAll();

  Stream<T> streamAll();

  Page<T> page(PageRequest request);

  Page<T> page(PageRequest request, JpaSpecification<T> specification);

  /**
   * A keyset page of every row ({@link
   * com.forwardmeasure.jpa.core.repository.AbstractBaseRepository#keysetPage}). {@code
   * AbstractBaseServiceImpl} reads it through its repository; the default exists only so that a
   * hand-written stand-in for a service need not implement it.
   */
  default KeysetPage<T> keysetPage(KeysetPageRequest request) {
    return keysetPage(request, null);
  }

  /**
   * A keyset page of the rows the specification selects; see {@link
   * #keysetPage(KeysetPageRequest)}.
   */
  default KeysetPage<T> keysetPage(KeysetPageRequest request, JpaSpecification<T> specification) {
    throw new UnsupportedOperationException(
        getClass().getName() + " does not read keyset pages; extend AbstractBaseServiceImpl");
  }

  long count();

  void persist(Iterable<T> entities);

  void persist(T first, T... remaining);

  long deleteAll();

  boolean deleteById(I id);

  void flush();

  void detach(T entity);

  /**
   * Detaches every managed entity, emptying the persistence context. Use between steps of a
   * multi-step operation that must re-read already-committed state through a fresh context - e.g.
   * before a step pessimistically re-reads (refreshes/locks) rows that an earlier,
   * already-committed step left managed in a request-scoped context.
   */
  void clear();
}
