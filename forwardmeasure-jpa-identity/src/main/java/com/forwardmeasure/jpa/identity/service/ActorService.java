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
package com.forwardmeasure.jpa.identity.service;

import com.forwardmeasure.jpa.core.query.Page;
import com.forwardmeasure.jpa.core.service.AbstractBaseService;
import com.forwardmeasure.jpa.identity.entity.Actor;
import com.forwardmeasure.jpa.identity.entity.ActorDids;
import com.forwardmeasure.jpa.identity.entity.IdentityType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Application-facing actor identity persistence operations. */
public interface ActorService extends AbstractBaseService<Actor, Long> {

  /**
   * Creates and persists an enabled actor with its display name ({@link
   * Actor#normalizeDisplayName}: stripped, {@code null} when blank).
   *
   * @throws IllegalArgumentException when the display name is longer than {@link
   *     Actor#DISPLAY_NAME_MAX_LENGTH}
   */
  Actor create(
      String identityProvider,
      String subjectIdentifier,
      IdentityType type,
      String email,
      String displayName);

  /**
   * Sets the display name ({@link Actor#normalizeDisplayName}) of the actor with this identity.
   *
   * @return the actor, or empty when no actor has this identity
   * @throws IllegalArgumentException when the display name is longer than {@link
   *     Actor#DISPLAY_NAME_MAX_LENGTH}
   */
  Optional<Actor> updateDisplayName(
      String identityProvider, String subjectIdentifier, String displayName);

  /**
   * Provisions the actor with this identity as tenant access grants it: creates it enabled when it
   * does not exist; otherwise re-enables it if it was disabled and refreshes its email and display
   * name ({@link Actor#normalizeDisplayName}) when they differ. Its type is set only when it is
   * created. Idempotent.
   *
   * @return whether anything changed
   */
  boolean provision(
      String identityProvider,
      String subjectIdentifier,
      IdentityType type,
      String email,
      String displayName);

  /**
   * Disables the enabled actor with this identity, never deleting it.
   *
   * @return whether an enabled actor was disabled
   */
  boolean disable(String identityProvider, String subjectIdentifier);

  /**
   * Disables every enabled actor of {@code identityProvider} whose subject is none of {@code
   * subjects}, never deleting one.
   *
   * @return how many actors were disabled
   */
  int disableAllExcept(String identityProvider, Collection<String> subjects);

  /** See {@link com.forwardmeasure.jpa.identity.repository.ActorRepository#findByIdentities}. */
  List<Actor> findByIdentities(Collection<ActorDids.ActorIdentity> identities);

  /**
   * See {@link com.forwardmeasure.jpa.identity.repository.ActorRepository#findPeopleByNamePrefix}.
   */
  Page<Actor> findPeopleByNamePrefix(String namePrefix, int offset, int limit);

  Optional<Actor> findByUuid(UUID uuid);

  Optional<Actor> findByIdentity(String identityProvider, String subjectIdentifier);

  /** The actor with this identity, only if it is provisioned and not disabled. */
  Optional<Actor> findEnabledByIdentity(String identityProvider, String subjectIdentifier);

  List<Actor> findByEmail(String email);

  List<Actor> findByType(IdentityType type);

  boolean existsByIdentity(String identityProvider, String subjectIdentifier);
}
