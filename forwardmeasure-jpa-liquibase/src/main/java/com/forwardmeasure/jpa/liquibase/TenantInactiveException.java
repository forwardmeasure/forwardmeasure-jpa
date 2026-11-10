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
package com.forwardmeasure.jpa.liquibase;

import com.forwardmeasure.platform.identifiers.TenantId;
import java.util.Objects;

/**
 * The tenant is not registered in the tenant registry, or is registered but not active: a refusal
 * of that tenant's request, not a server fault. It names the tenant, and is still an {@link
 * IllegalStateException}, so code that caught the generic one keeps working while consumers map
 * this type to their own refusal.
 */
public final class TenantInactiveException extends IllegalStateException {

  private static final long serialVersionUID = 1L;

  private final transient TenantId tenantId;

  public TenantInactiveException(TenantId tenantId) {
    super(
        "No active tenant registered for " + Objects.requireNonNull(tenantId, "tenantId").value());
    this.tenantId = tenantId;
  }

  /** The tenant that is not registered or not active. */
  public TenantId tenantId() {
    return tenantId;
  }
}
