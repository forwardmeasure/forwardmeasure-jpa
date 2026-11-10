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
package com.forwardmeasure.jpa.identity.entity;

import com.forwardmeasure.jpa.core.entity.AbstractBaseEntity;
import com.forwardmeasure.jpa.tenancy.IdentitySchema;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;

/**
 * Root identity record: one person or service account with access to the tenant, held once per
 * tenant database in the {@link IdentitySchema} and referenced by every product. An actor is
 * intentionally not an {@code AuditedEntity} and is never owned by another actor. It is provisioned
 * when tenant access is granted and disabled, never deleted, when that access is removed.
 */
@Entity
@Table(
    schema = IdentitySchema.NAME,
    name = "actor",
    uniqueConstraints =
        @UniqueConstraint(
            name = "uk_actor_identity_provider_subject_identifier",
            columnNames = {"identity_provider", "subject_identifier"}))
@SequenceGenerator(
    name = "actor_id_generator",
    schema = IdentitySchema.NAME,
    sequenceName = "actor_id_seq",
    allocationSize = 1)
@Getter
@Setter
@SuperBuilder
@NoArgsConstructor
@AllArgsConstructor(access = AccessLevel.PROTECTED)
public class Actor extends AbstractBaseEntity<Long> {

  private static final long serialVersionUID = 1L;

  /** The maximum length of an actor's display name: the {@code display_name} column's. */
  public static final int DISPLAY_NAME_MAX_LENGTH = 512;

  @Id
  @GeneratedValue(generator = "actor_id_generator", strategy = GenerationType.SEQUENCE)
  @Column(name = "id")
  private Long id;

  @NotNull
  @Column(name = "uuid", nullable = false, updatable = false, unique = true)
  private UUID uuid;

  @NotNull
  @Column(name = "subject_identifier", nullable = false)
  private String subjectIdentifier;

  @NotNull
  @Enumerated(EnumType.STRING)
  @Column(name = "identity_type", nullable = false)
  private IdentityType type;

  @Column(name = "email")
  private String email;

  /**
   * The actor's name as people read it - a person's name, a runtime component's configured name -
   * set when the actor is provisioned and kept current by tenant-access reconciliation; {@code
   * null} until provisioning has named it.
   */
  @Size(max = DISPLAY_NAME_MAX_LENGTH)
  @Column(name = "display_name", length = DISPLAY_NAME_MAX_LENGTH)
  private String displayName;

  @NotNull
  @Column(name = "identity_provider", nullable = false)
  private String identityProvider;

  /** Set when the actor's tenant access is removed; an actor is disabled, never deleted. */
  @Column(name = "disabled_at")
  private OffsetDateTime disabledAt;

  /** When the actor was provisioned. */
  @Column(name = "created_at", nullable = false, updatable = false)
  private OffsetDateTime createdAt;

  /** When the actor last changed: provisioned, renamed, re-enabled or disabled. */
  @Column(name = "updated_at", nullable = false)
  private OffsetDateTime updatedAt;

  /**
   * {@code name} as an actor's display name: stripped of surrounding whitespace, and {@code null}
   * when it is {@code null} or blank (an actor with no name yet).
   *
   * @throws IllegalArgumentException when it is longer than {@link #DISPLAY_NAME_MAX_LENGTH}
   */
  public static String normalizeDisplayName(String name) {
    if (name == null || name.isBlank()) {
      return null;
    }
    String stripped = name.strip();
    if (stripped.length() > DISPLAY_NAME_MAX_LENGTH) {
      throw new IllegalArgumentException(
          "An actor's display name is at most "
              + DISPLAY_NAME_MAX_LENGTH
              + " characters, not "
              + stripped.length());
    }
    return stripped;
  }

  /** Whether this actor may act: provisioned and not disabled. */
  public boolean isEnabled() {
    return disabledAt == null;
  }

  @PrePersist
  protected void initializeIdentity() {
    if (uuid == null) {
      uuid = UUID.randomUUID();
    }
    OffsetDateTime now = OffsetDateTime.now();
    if (createdAt == null) {
      createdAt = now;
    }
    if (updatedAt == null) {
      updatedAt = now;
    }
  }

  @PreUpdate
  protected void recordChange() {
    updatedAt = OffsetDateTime.now();
  }
}
