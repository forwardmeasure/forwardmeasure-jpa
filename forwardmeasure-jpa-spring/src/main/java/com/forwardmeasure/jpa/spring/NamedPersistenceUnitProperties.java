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
package com.forwardmeasure.jpa.spring;

import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * One named persistence unit outside tenant routing, as {@code
 * forwardmeasure.jpa.persistence-units.<name>} declares it.
 *
 * @param enabled whether the unit is built; a declared unit is, unless this is false
 * @param packages the packages whose entities belong to the unit, and only to it
 * @param properties further Hibernate properties for the unit; schema generation is off unless
 *     these turn it on
 */
public record NamedPersistenceUnitProperties(
    @DefaultValue("true") boolean enabled, List<String> packages, Map<String, String> properties) {

  public NamedPersistenceUnitProperties {
    packages = packages == null ? List.of() : List.copyOf(packages);
    properties = properties == null ? Map.of() : Map.copyOf(properties);
  }
}
