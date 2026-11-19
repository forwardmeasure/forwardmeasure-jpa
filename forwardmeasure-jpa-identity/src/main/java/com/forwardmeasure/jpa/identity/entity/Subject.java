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
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;

/**
 * One business object a product owns - an investigation, and later an entity or a population -
 * registered once per tenant database in the {@link IdentitySchema}, so every other product's
 * record about it can hold a foreign key to it ({@code ON DELETE RESTRICT}).
 *
 * <p>The owning product registers a subject in the transaction that creates the object and removes
 * it in the transaction that deletes the object. The database refuses the removal while any run,
 * build, extraction or human task still names the subject: every holder cleans up through its own
 * logic first, and a missed step fails loudly instead of leaving an orphan.
 */
@Entity
@Table(schema = IdentitySchema.NAME, name = "subject")
@Getter
@Setter
@SuperBuilder
@NoArgsConstructor
@AllArgsConstructor(access = AccessLevel.PROTECTED)
public class Subject extends AbstractBaseEntity<String> {

  private static final long serialVersionUID = 1L;

  /** The maximum length of a subject DID: the {@code did} column's. */
  public static final int DID_MAX_LENGTH = 512;

  /** The subject's DID ({@link SubjectDids}), its primary key. */
  @Id
  @NotNull
  @Size(max = DID_MAX_LENGTH)
  @Column(name = "did", nullable = false, updatable = false, length = DID_MAX_LENGTH)
  private String did;

  /** What the subject is: {@link SubjectDids#INVESTIGATION}, for one. */
  @NotNull
  @Size(max = 64)
  @Column(name = "kind", nullable = false, updatable = false, length = 64)
  private String kind;

  /** The product that owns the subject and alone registers and removes it. */
  @NotNull
  @Size(max = 128)
  @Column(name = "owner", nullable = false, updatable = false, length = 128)
  private String owner;

  /** When the owner registered it. */
  @Column(name = "created_at", nullable = false, updatable = false)
  private OffsetDateTime createdAt;

  @Override
  public String getId() {
    return did;
  }

  @Override
  public void setId(String id) {
    this.did = id;
  }

  @PrePersist
  protected void initializeRegistration() {
    if (createdAt == null) {
      createdAt = OffsetDateTime.now();
    }
  }
}
