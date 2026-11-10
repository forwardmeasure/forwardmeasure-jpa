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

import com.forwardmeasure.jpa.core.query.Page;
import com.forwardmeasure.jpa.core.query.PageRequest;
import com.forwardmeasure.jpa.core.query.SortDirection;
import com.forwardmeasure.jpa.core.query.SortOrder;
import com.forwardmeasure.jpa.core.repository.AbstractBaseRepository;
import com.forwardmeasure.jpa.identity.entity.Actor;
import com.forwardmeasure.jpa.identity.entity.ActorDids;
import com.forwardmeasure.jpa.identity.entity.Actor_;
import com.forwardmeasure.jpa.identity.entity.IdentityType;
import jakarta.inject.Singleton;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

/** Standard-JPA repository for actor identities. */
@Singleton
public class ActorRepository extends AbstractBaseRepository<Actor, Long> {

  /** The escape character of the name-prefix LIKE patterns. */
  private static final char LIKE_ESCAPE = '\\';

  /** People are listed by name, and by id among people of the same name, so pages are stable. */
  private static final List<SortOrder> BY_NAME =
      List.of(
          new SortOrder(Actor_.DISPLAY_NAME, SortDirection.ASCENDING),
          new SortOrder(Actor_.ID, SortDirection.ASCENDING));

  public Optional<Actor> findByUuid(UUID uuid) {
    Objects.requireNonNull(uuid, "uuid");
    CriteriaBuilder builder = criteriaBuilder();
    CriteriaQuery<Actor> query = builder.createQuery(Actor.class);
    Root<Actor> actor = query.from(Actor.class);
    query.select(actor).where(builder.equal(actor.get(Actor_.uuid), uuid));
    return entityManager().createQuery(query).setMaxResults(1).getResultList().stream().findFirst();
  }

  public Optional<Actor> findByIdentity(String identityProvider, String subjectIdentifier) {
    CriteriaBuilder builder = criteriaBuilder();
    CriteriaQuery<Actor> query = builder.createQuery(Actor.class);
    Root<Actor> actor = query.from(Actor.class);
    query
        .select(actor)
        .where(identityPredicate(builder, actor, identityProvider, subjectIdentifier));
    return entityManager().createQuery(query).setMaxResults(1).getResultList().stream().findFirst();
  }

  /** The actor with this identity, only if it is provisioned and not disabled. */
  public Optional<Actor> findEnabledByIdentity(String identityProvider, String subjectIdentifier) {
    CriteriaBuilder builder = criteriaBuilder();
    CriteriaQuery<Actor> query = builder.createQuery(Actor.class);
    Root<Actor> actor = query.from(Actor.class);
    query
        .select(actor)
        .where(
            identityPredicate(builder, actor, identityProvider, subjectIdentifier),
            builder.isNull(actor.get(Actor_.disabledAt)));
    return entityManager().createQuery(query).setMaxResults(1).getResultList().stream().findFirst();
  }

  /**
   * The actors with any of {@code identities}, read in one query whatever their number; an identity
   * with no actor is absent from the result, and the result is in no particular order.
   */
  public List<Actor> findByIdentities(Collection<ActorDids.ActorIdentity> identities) {
    Objects.requireNonNull(identities, "identities");
    Map<String, Set<String>> subjectsByProvider = new TreeMap<>();
    for (ActorDids.ActorIdentity identity : identities) {
      Objects.requireNonNull(identity, "identity");
      subjectsByProvider
          .computeIfAbsent(identity.identityProvider(), provider -> new TreeSet<>())
          .add(identity.subjectIdentifier());
    }
    if (subjectsByProvider.isEmpty()) {
      return List.of();
    }
    CriteriaBuilder builder = criteriaBuilder();
    CriteriaQuery<Actor> query = builder.createQuery(Actor.class);
    Root<Actor> actor = query.from(Actor.class);
    List<Predicate> byProvider = new ArrayList<>();
    subjectsByProvider.forEach(
        (provider, subjects) ->
            byProvider.add(
                builder.and(
                    builder.equal(actor.get(Actor_.identityProvider), provider),
                    actor.get(Actor_.subjectIdentifier).in(subjects))));
    query.select(actor).where(builder.or(byProvider.toArray(Predicate[]::new)));
    return List.copyOf(entityManager().createQuery(query).getResultList());
  }

  /**
   * One page of the tenant's people - {@link IdentityType#HUMAN} actors with a display name,
   * whether or not their tenant access was removed - whose display name has a word that begins with
   * {@code namePrefix}, ignoring case: "lov" finds "Ada Lovelace". A {@code null} or blank prefix
   * finds every person. Ordered by display name, then id.
   *
   * @param offset how many matching people to skip
   * @param limit at most this many people (1 to {@link PageRequest#MAXIMUM_LIMIT})
   */
  public Page<Actor> findPeopleByNamePrefix(String namePrefix, int offset, int limit) {
    String prefix = namePrefix == null ? "" : namePrefix.strip().toLowerCase(Locale.ROOT);
    return page(
        new PageRequest(offset, limit, BY_NAME),
        (actor, query, builder) -> {
          List<Predicate> predicates = new ArrayList<>();
          predicates.add(builder.equal(actor.get(Actor_.type), IdentityType.HUMAN));
          predicates.add(builder.isNotNull(actor.get(Actor_.displayName)));
          if (!prefix.isEmpty()) {
            Expression<String> name = builder.lower(actor.get(Actor_.displayName));
            String literal = escapeLike(prefix);
            predicates.add(
                builder.or(
                    builder.like(name, literal + "%", LIKE_ESCAPE),
                    builder.like(name, "% " + literal + "%", LIKE_ESCAPE)));
          }
          return builder.and(predicates.toArray(Predicate[]::new));
        });
  }

  /**
   * The enabled actors of {@code identityProvider} whose subject is none of {@code subjects}: the
   * actors a reconciliation disables because they are no longer members.
   */
  public List<Actor> findEnabledOfProviderExcept(
      String identityProvider, Collection<String> subjects) {
    Objects.requireNonNull(identityProvider, "identityProvider");
    Set<String> kept = Set.copyOf(Objects.requireNonNull(subjects, "subjects"));
    CriteriaBuilder builder = criteriaBuilder();
    CriteriaQuery<Actor> query = builder.createQuery(Actor.class);
    Root<Actor> actor = query.from(Actor.class);
    List<Predicate> predicates = new ArrayList<>();
    predicates.add(builder.equal(actor.get(Actor_.identityProvider), identityProvider));
    predicates.add(builder.isNull(actor.get(Actor_.disabledAt)));
    if (!kept.isEmpty()) {
      predicates.add(builder.not(actor.get(Actor_.subjectIdentifier).in(kept)));
    }
    query.select(actor).where(predicates.toArray(Predicate[]::new));
    return List.copyOf(entityManager().createQuery(query).getResultList());
  }

  public List<Actor> findByEmail(String email) {
    return findBy(Actor_.email, Objects.requireNonNull(email, "email"));
  }

  public List<Actor> findByType(IdentityType type) {
    return findBy(Actor_.type, Objects.requireNonNull(type, "type"));
  }

  public boolean existsByIdentity(String identityProvider, String subjectIdentifier) {
    CriteriaBuilder builder = criteriaBuilder();
    CriteriaQuery<Long> query = builder.createQuery(Long.class);
    Root<Actor> actor = query.from(Actor.class);
    query
        .select(builder.count(actor))
        .where(identityPredicate(builder, actor, identityProvider, subjectIdentifier));
    return entityManager().createQuery(query).getSingleResult() > 0L;
  }

  private <V> List<Actor> findBy(
      jakarta.persistence.metamodel.SingularAttribute<Actor, V> attribute, V value) {
    CriteriaBuilder builder = criteriaBuilder();
    CriteriaQuery<Actor> query = builder.createQuery(Actor.class);
    Root<Actor> actor = query.from(Actor.class);
    query.select(actor).where(builder.equal(actor.get(attribute), value));
    return List.copyOf(entityManager().createQuery(query).getResultList());
  }

  /** {@code value} matched literally inside a LIKE pattern: its wildcards and escapes escaped. */
  private static String escapeLike(String value) {
    StringBuilder escaped = new StringBuilder(value.length());
    for (char character : value.toCharArray()) {
      if (character == LIKE_ESCAPE || character == '%' || character == '_') {
        escaped.append(LIKE_ESCAPE);
      }
      escaped.append(character);
    }
    return escaped.toString();
  }

  private static Predicate identityPredicate(
      CriteriaBuilder builder,
      Root<Actor> actor,
      String identityProvider,
      String subjectIdentifier) {
    Objects.requireNonNull(identityProvider, "identityProvider");
    Objects.requireNonNull(subjectIdentifier, "subjectIdentifier");
    return builder.and(
        builder.equal(actor.get(Actor_.identityProvider), identityProvider),
        builder.equal(actor.get(Actor_.subjectIdentifier), subjectIdentifier));
  }
}
