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
package com.forwardmeasure.jpa.identity.service.impl;

import com.forwardmeasure.jpa.core.query.Page;
import com.forwardmeasure.jpa.core.service.impl.AbstractBaseServiceImpl;
import com.forwardmeasure.jpa.identity.entity.Actor;
import com.forwardmeasure.jpa.identity.entity.ActorDids;
import com.forwardmeasure.jpa.identity.entity.IdentityType;
import com.forwardmeasure.jpa.identity.repository.ActorRepository;
import com.forwardmeasure.jpa.identity.service.ActorService;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Standard-JPA actor service implementation shared by every application host. */
@Singleton
public class ActorServiceImpl extends AbstractBaseServiceImpl<Actor, Long, ActorRepository>
    implements ActorService {

  @Inject
  public ActorServiceImpl(ActorRepository repository) {
    super(repository);
  }

  @Override
  public Actor create(
      String identityProvider,
      String subjectIdentifier,
      IdentityType type,
      String email,
      String displayName) {
    Actor actor =
        Actor.builder()
            .identityProvider(Objects.requireNonNull(identityProvider, "identityProvider"))
            .subjectIdentifier(Objects.requireNonNull(subjectIdentifier, "subjectIdentifier"))
            .type(Objects.requireNonNull(type, "type"))
            .email(email)
            .displayName(Actor.normalizeDisplayName(displayName))
            .build();
    repository().persistAndFlush(actor);
    return actor;
  }

  @Override
  public Optional<Actor> updateDisplayName(
      String identityProvider, String subjectIdentifier, String displayName) {
    String name = Actor.normalizeDisplayName(displayName);
    Optional<Actor> actor = repository().findByIdentity(identityProvider, subjectIdentifier);
    actor.ifPresent(
        found -> {
          if (!Objects.equals(found.getDisplayName(), name)) {
            found.setDisplayName(name);
            repository().flush();
          }
        });
    return actor;
  }

  @Override
  public boolean provision(
      String identityProvider,
      String subjectIdentifier,
      IdentityType type,
      String email,
      String displayName) {
    String name = Actor.normalizeDisplayName(displayName);
    String address = email == null || email.isBlank() ? null : email;
    Optional<Actor> existing = repository().findByIdentity(identityProvider, subjectIdentifier);
    if (existing.isEmpty()) {
      create(identityProvider, subjectIdentifier, type, address, name);
      return true;
    }
    Actor actor = existing.orElseThrow();
    boolean changed = false;
    if (actor.getDisabledAt() != null) {
      actor.setDisabledAt(null);
      changed = true;
    }
    if (!Objects.equals(actor.getEmail(), address)) {
      actor.setEmail(address);
      changed = true;
    }
    if (!Objects.equals(actor.getDisplayName(), name)) {
      actor.setDisplayName(name);
      changed = true;
    }
    if (changed) {
      repository().flush();
    }
    return changed;
  }

  @Override
  public boolean disable(String identityProvider, String subjectIdentifier) {
    Optional<Actor> enabled =
        repository().findEnabledByIdentity(identityProvider, subjectIdentifier);
    enabled.ifPresent(
        actor -> {
          actor.setDisabledAt(OffsetDateTime.now());
          repository().flush();
        });
    return enabled.isPresent();
  }

  @Override
  public int disableAllExcept(String identityProvider, Collection<String> subjects) {
    List<Actor> leavers = repository().findEnabledOfProviderExcept(identityProvider, subjects);
    if (leavers.isEmpty()) {
      return 0;
    }
    OffsetDateTime now = OffsetDateTime.now();
    leavers.forEach(actor -> actor.setDisabledAt(now));
    repository().flush();
    return leavers.size();
  }

  @Override
  public List<Actor> findByIdentities(Collection<ActorDids.ActorIdentity> identities) {
    return repository().findByIdentities(identities);
  }

  @Override
  public Page<Actor> findPeopleByNamePrefix(String namePrefix, int offset, int limit) {
    return repository().findPeopleByNamePrefix(namePrefix, offset, limit);
  }

  @Override
  public Optional<Actor> findByUuid(UUID uuid) {
    return repository().findByUuid(uuid);
  }

  @Override
  public Optional<Actor> findByIdentity(String identityProvider, String subjectIdentifier) {
    return repository().findByIdentity(identityProvider, subjectIdentifier);
  }

  @Override
  public Optional<Actor> findEnabledByIdentity(String identityProvider, String subjectIdentifier) {
    return repository().findEnabledByIdentity(identityProvider, subjectIdentifier);
  }

  @Override
  public List<Actor> findByEmail(String email) {
    return repository().findByEmail(email);
  }

  @Override
  public List<Actor> findByType(IdentityType type) {
    return repository().findByType(type);
  }

  @Override
  public boolean existsByIdentity(String identityProvider, String subjectIdentifier) {
    return repository().existsByIdentity(identityProvider, subjectIdentifier);
  }
}
