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
package com.forwardmeasure.jpa.tenancy;

/**
 * The one platform-owned schema inside every {@link TenantDatabase} that holds the tenant's actors:
 * each person or service account with access to the tenant, once, shared by every product.
 *
 * <p>Unlike a {@link FunctionalSchema}, it belongs to no product. It is created and migrated before
 * any product's own schema, and products reference {@code identity.actor} by foreign key from their
 * own schemas (a cross-schema foreign key inside one PostgreSQL database). Products' runtime roles
 * may only read actors; only tenant-access provisioning writes them.
 *
 * <p>It also holds the subject registry, {@code identity.subject}: one row per business object a
 * product owns (an investigation, for one), keyed by its DID. The owning product alone registers
 * and removes its subjects; every other product's record about one holds a foreign key to it,
 * {@code ON DELETE RESTRICT}.
 */
public final class IdentitySchema {

  /** The schema name; a compile-time constant so JPA mappings can use it in annotations. */
  public static final String NAME = "identity";

  /**
   * The named lock ({@code identity.system_lock}, a {@code forwardmeasure-jpa-locking} lock row)
   * every writer of the tenant's actors holds for its whole transaction, so provisioning writers -
   * a grant, a revoke, a reconciliation - never interleave in one tenant database. Readers of
   * actors never take it.
   */
  public static final String ACTOR_PROVISIONING_LOCK = "identity.actor-provisioning";

  private IdentitySchema() {}
}
