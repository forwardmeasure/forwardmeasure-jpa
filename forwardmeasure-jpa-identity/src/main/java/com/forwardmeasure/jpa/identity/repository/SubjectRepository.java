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
package com.forwardmeasure.jpa.identity.repository;

import com.forwardmeasure.jpa.core.repository.AbstractBaseRepository;
import com.forwardmeasure.jpa.identity.entity.Subject;
import com.forwardmeasure.jpa.identity.entity.SubjectDids;
import com.forwardmeasure.jpa.identity.entity.Subject_;
import jakarta.inject.Singleton;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaDelete;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;
import java.util.Objects;
import java.util.UUID;

/**
 * Registers and removes the tenant's {@link Subject subjects}, each in the caller's transaction:
 * the transaction that creates or deletes the object the subject stands for.
 */
@Singleton
public class SubjectRepository extends AbstractBaseRepository<Subject, String> {

  /**
   * Registers the subject of {@code kind} identified by {@code id}, owned by {@code owner}, and
   * returns its DID. Flushed at once, so the row exists before the caller inserts the object that
   * refers to it (an insert-ordering persistence provider never puts it after). Registering a
   * subject twice is refused by the primary key.
   */
  public String register(String kind, UUID id, String owner) {
    Objects.requireNonNull(owner, "owner");
    if (owner.isBlank()) {
      throw new IllegalArgumentException("A subject's owner is required");
    }
    String did = SubjectDids.of(kind, id);
    persistAndFlush(Subject.builder().did(did).kind(kind).owner(owner).build());
    return did;
  }

  /** Whether the subject {@code did} is registered. */
  public boolean isRegistered(String did) {
    Objects.requireNonNull(did, "did");
    CriteriaBuilder builder = criteriaBuilder();
    CriteriaQuery<Long> query = builder.createQuery(Long.class);
    Root<Subject> subject = query.from(Subject.class);
    query.select(builder.count(subject)).where(builder.equal(subject.get(Subject_.did), did));
    return entityManager().createQuery(query).getSingleResult() > 0L;
  }

  /**
   * Removes the subject {@code did}, which {@code owner} owns, and says whether it was registered.
   * The caller's pending changes are flushed first, so the rows about the subject it deleted in
   * this transaction are gone; then the removal runs at once, so a holder that still names the
   * subject fails this call (its foreign key is {@code ON DELETE RESTRICT}) rather than the commit.
   *
   * @throws IllegalStateException when another product owns the subject
   */
  public boolean remove(String did, String owner) {
    Objects.requireNonNull(did, "did");
    Objects.requireNonNull(owner, "owner");
    flush();
    Subject subject = findById(did);
    if (subject == null) {
      return false;
    }
    if (!owner.equals(subject.getOwner())) {
      throw new IllegalStateException(
          "Subject " + did + " is owned by " + subject.getOwner() + ", not by " + owner);
    }
    entityManager().detach(subject);
    CriteriaBuilder builder = criteriaBuilder();
    CriteriaDelete<Subject> delete = builder.createCriteriaDelete(Subject.class);
    Root<Subject> removed = delete.from(Subject.class);
    delete.where(builder.equal(removed.get(Subject_.did), did));
    return entityManager().createQuery(delete).executeUpdate() == 1;
  }
}
