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
package com.forwardmeasure.jpa.micronaut;

import io.micronaut.context.annotation.EachProperty;
import io.micronaut.context.annotation.Parameter;
import io.micronaut.core.util.Toggleable;

/**
 * A named persistence unit outside tenant routing, declared as {@code
 * forwardmeasure.jpa.persistence-units.<name>}. Micronaut builds the unit itself from {@code
 * jpa.<name>} over {@code datasources.<name>}; the declaration tells this adapter to keep the
 * tenant routing off it and to hand its entity manager to repositories as {@code @Named("<name>")
 * JpaRepositoryContext}. A unit is declared by setting {@code enabled: true} (or any other of its
 * properties); {@code enabled: false} leaves it a tenant unit like every undeclared one.
 */
@EachProperty(NamedPersistenceUnitConfiguration.PREFIX)
public class NamedPersistenceUnitConfiguration implements Toggleable {

  /** Where the named units are declared. */
  public static final String PREFIX = "forwardmeasure.jpa.persistence-units";

  private final String name;
  private boolean enabled = true;

  public NamedPersistenceUnitConfiguration(@Parameter String name) {
    if (name.isBlank() || name.equals("default")) {
      throw new IllegalStateException(
          PREFIX + " declares a unit named '" + name + "'; the default unit is the tenant unit");
    }
    this.name = name;
  }

  /** The unit's name: its {@code jpa.*} and {@code datasources.*} entry. */
  public String getName() {
    return name;
  }

  @Override
  public boolean isEnabled() {
    return enabled;
  }

  public void setEnabled(boolean enabled) {
    this.enabled = enabled;
  }
}
