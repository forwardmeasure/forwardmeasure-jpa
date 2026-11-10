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
package com.forwardmeasure.jpa.contract;

import com.forwardmeasure.jpa.contract.entity.ContractOwnedEntity;
import com.forwardmeasure.jpa.contract.entity.ContractOwnedEntity_;
import com.forwardmeasure.jpa.core.query.JpaSpecification;
import com.forwardmeasure.jpa.core.query.PageRequest;
import com.forwardmeasure.jpa.identity.entity.Actor;
import com.forwardmeasure.jpa.identity.entity.ActorDids;
import com.forwardmeasure.jpa.identity.entity.IdentityType;
import com.forwardmeasure.jpa.identity.service.ActorService;
import com.forwardmeasure.jpa.identity.service.OwnedEntityService;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Shared service assertions executed by every supported framework. */
public final class JpaServiceContract {

  private JpaServiceContract() {}

  public static ContractResult verify(
      ActorService actors, OwnedEntityService<ContractOwnedEntity, Long> owned) {
    Objects.requireNonNull(actors, "actors");
    Objects.requireNonNull(owned, "owned");

    // identity.actor is shared by every schema in a tenant database: each run uses its own
    // identity so repeated or concurrent contract runs never collide.
    String run = UUID.randomUUID().toString();
    String serviceSubject = "service-contract-user-" + run;
    String serviceEmail = "service-contract-" + run + "@example.test";
    Actor actor = new Actor();
    actor.setSubjectIdentifier(serviceSubject);
    actor.setIdentityProvider("service-contract-idp");
    actor.setType(IdentityType.SERVICE);
    actor.setEmail(serviceEmail);
    actors.persistAndFlush(actor);

    ContractOwnedEntity entity = new ContractOwnedEntity();
    entity.setName("service-first");
    entity.setOwner(actor);
    owned.persistAndFlush(entity);

    require(actor.getId() != null, "Service did not persist actor");
    require(entity.getId() != null, "Service did not persist owned entity");
    require(actors.findByIdOptional(actor.getId()).isPresent(), "Actor service id lookup failed");
    require(actors.findByUuid(actor.getUuid()).isPresent(), "Actor service UUID lookup failed");
    require(
        actors.findByIdentity("service-contract-idp", serviceSubject).isPresent(),
        "Actor service identity lookup failed");
    require(
        actors.existsByIdentity("service-contract-idp", serviceSubject),
        "Actor service identity existence failed");
    require(actors.findByEmail(serviceEmail).size() == 1, "Actor service email lookup failed");
    List<Actor> services = actors.findByType(IdentityType.SERVICE);
    require(
        services.stream().anyMatch(found -> found.getId().equals(actor.getId()))
            && services.stream().allMatch(found -> found.getType() == IdentityType.SERVICE),
        "Actor service type lookup failed");
    verifyDisplayNames(actors, run);
    verifyProvisioning(actors, run);
    require(owned.findByIdOptional(entity.getId()).isPresent(), "Owned service id lookup failed");
    require(owned.findByUuid(entity.getUuid()).isPresent(), "Owned service UUID lookup failed");
    require(
        owned.findByUuids(List.of(entity.getUuid())).size() == 1,
        "Owned service bulk UUID lookup failed");
    require(owned.existsByUuid(entity.getUuid()), "Owned service UUID existence failed");
    require(owned.findByOwnerId(actor.getId()).size() == 1, "Owned service owner lookup failed");
    require(owned.countByOwnerId(actor.getId()) == 1, "Owned service owner count failed");
    require(
        owned.existsByUuidAndOwnerSubjectIdentifier(entity.getUuid(), serviceSubject),
        "Owned service owner-subject lookup failed");

    var page =
        owned.page(
            new PageRequest(0, 10, List.of()),
            (JpaSpecification<ContractOwnedEntity>)
                (root, query, builder) ->
                    builder.equal(root.get(ContractOwnedEntity_.name), "service-first"));
    require(
        page.items().size() == 1 && page.totalItems() == 1, "Service specification paging failed");

    ContractOwnedEntity disposable = new ContractOwnedEntity();
    disposable.setName("service-disposable");
    disposable.setOwner(actor);
    owned.persistAndFlush(disposable);
    require(owned.deleteByUuid(disposable.getUuid()), "Service UUID deletion failed");
    owned.flush();
    require(!owned.existsByUuid(disposable.getUuid()), "Service deletion remained visible");

    return new ContractResult(
        actor.getId(), actor.getUuid(), entity.getId(), entity.getUuid(), entity.getVersion());
  }

  /**
   * An actor is created with its display name and renamed in place; the actors a response names are
   * read in one lookup by identity; people are found by a word of their name, never a service.
   */
  private static void verifyDisplayNames(ActorService actors, String run) {
    String provider = "service-contract-names-idp";
    // The run's own word, so people found by it are only this run's (identity.actor is shared).
    String word = "Run" + run.replace("-", "").substring(0, 12);
    Actor ada =
        actors.create(provider, "ada-" + run, IdentityType.HUMAN, null, "  Ada " + word + "  ");
    Actor grace =
        actors.create(provider, "grace-" + run, IdentityType.HUMAN, null, "Grace " + word);
    Actor unnamed = actors.create(provider, "unnamed-" + run, IdentityType.HUMAN, null, " ");
    Actor service =
        actors.create(provider, "service-" + run, IdentityType.SERVICE, null, word + " Service");

    require(ada.getId() != null, "Actor service create did not persist the actor");
    require(
        ("Ada " + word).equals(ada.getDisplayName()),
        "Actor service create did not keep the stripped display name");
    require(unnamed.getDisplayName() == null, "A blank display name was not stored as no name");
    require(
        actors
            .findByIdentity(provider, "ada-" + run)
            .map(Actor::getDisplayName)
            .filter(("Ada " + word)::equals)
            .isPresent(),
        "Actor display name was not persisted");

    Actor renamed =
        actors
            .updateDisplayName(provider, "ada-" + run, "Ada King " + word)
            .orElseThrow(() -> new AssertionError("Actor service rename found no actor"));
    require(
        ("Ada King " + word).equals(renamed.getDisplayName()),
        "Actor service rename did not change the display name");
    require(
        actors.updateDisplayName(provider, "nobody-" + run, "Nobody").isEmpty(),
        "Actor service rename of an unknown identity found an actor");

    List<Actor> named =
        actors.findByIdentities(
            List.of(
                new ActorDids.ActorIdentity(provider, "ada-" + run),
                new ActorDids.ActorIdentity(provider, "grace-" + run),
                new ActorDids.ActorIdentity(provider, "ada-" + run),
                new ActorDids.ActorIdentity(provider, "nobody-" + run)));
    require(
        named.size() == 2
            && named.stream()
                .map(Actor::getDisplayName)
                .collect(Collectors.toSet())
                .equals(Set.of("Ada King " + word, "Grace " + word)),
        "Actor service identity batch lookup failed");
    require(actors.findByIdentities(List.of()).isEmpty(), "An empty identity lookup found actors");

    var people = actors.findPeopleByNamePrefix(word.toLowerCase(Locale.ROOT), 0, 10);
    require(
        people.totalItems() == 2
            && people.items().stream()
                .map(Actor::getId)
                .toList()
                .equals(List.of(ada.getId(), grace.getId())),
        "People were not found by a word of their name, by name, without services or the unnamed");
    var secondPage = actors.findPeopleByNamePrefix(word, 1, 1);
    require(
        secondPage.items().size() == 1 && secondPage.items().get(0).getId().equals(grace.getId()),
        "People paging failed");
    require(
        actors.findPeopleByNamePrefix("King " + word, 0, 10).items().stream()
                .anyMatch(found -> found.getId().equals(ada.getId()))
            && actors.findPeopleByNamePrefix("ing " + word, 0, 10).items().stream()
                .noneMatch(found -> found.getId().equals(ada.getId())),
        "People were not found by the start of a word, or were found by its middle");
    require(
        actors.findPeopleByNamePrefix(word.substring(0, 4) + "%", 0, 10).items().isEmpty(),
        "A LIKE wildcard in a name prefix was not matched literally");
    require(service.getId() != null && unnamed.getId() != null, "Actor service create failed");
  }

  /**
   * Provisioning is idempotent: it creates an actor once, renames and re-enables it in place, and
   * disables - never deletes - the actors that lost access.
   */
  private static void verifyProvisioning(ActorService actors, String run) {
    String provider = "service-contract-provisioning-idp-" + run;
    require(
        actors.provision(provider, "ada", IdentityType.HUMAN, "ada@example.test", "Ada Lovelace"),
        "Provisioning did not create the actor");
    Actor ada = actors.findByIdentity(provider, "ada").orElseThrow();
    require(ada.isEnabled() && ada.getCreatedAt() != null, "A provisioned actor is not enabled");
    require(
        !actors.provision(
            provider, "ada", IdentityType.HUMAN, "ada@example.test", " Ada Lovelace "),
        "A repeated provisioning changed the actor");
    require(
        actors.provision(provider, "ada", IdentityType.HUMAN, "ada@example.test", "Ada King"),
        "A new name was not a change");
    Actor renamed = actors.findByIdentity(provider, "ada").orElseThrow();
    require(
        renamed.getId().equals(ada.getId()) && "Ada King".equals(renamed.getDisplayName()),
        "Renaming did not keep the same actor");
    require(
        actors.provision(provider, "ada", IdentityType.HUMAN, " ", "Ada King")
            && actors.findByIdentity(provider, "ada").orElseThrow().getEmail() == null,
        "A blank email was not stored as none");

    require(
        actors.provision(provider, "grace", IdentityType.HUMAN, null, "Grace Hopper"),
        "Provisioning did not create the second actor");
    require(actors.disable(provider, "ada"), "Disabling an enabled actor reported no change");
    require(!actors.disable(provider, "ada"), "Disabling twice reported a change");
    require(
        !actors.findByIdentity(provider, "ada").orElseThrow().isEnabled(),
        "The actor was not disabled");
    require(
        actors.provision(provider, "ada", IdentityType.HUMAN, null, "Ada King")
            && actors.findByIdentity(provider, "ada").orElseThrow().isEnabled()
            && actors.findByIdentity(provider, "ada").orElseThrow().getId().equals(ada.getId()),
        "Provisioning again did not re-enable the same actor");

    require(
        actors.disableAllExcept(provider, List.of("grace")) == 1
            && !actors.findByIdentity(provider, "ada").orElseThrow().isEnabled()
            && actors.findByIdentity(provider, "grace").orElseThrow().isEnabled(),
        "Disabling all but the members failed");
    require(
        actors.disableAllExcept(provider, List.of("grace")) == 0,
        "Disabling all but the members was not idempotent");
    require(
        actors.disableAllExcept(provider, List.of()) == 1
            && !actors.findByIdentity(provider, "grace").orElseThrow().isEnabled(),
        "Disabling with no members left did not disable everyone");
  }

  private static void require(boolean condition, String message) {
    if (!condition) {
      throw new AssertionError(message);
    }
  }
}
