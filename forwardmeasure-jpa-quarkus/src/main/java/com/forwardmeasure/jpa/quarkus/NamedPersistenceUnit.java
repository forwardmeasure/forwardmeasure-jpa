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
package com.forwardmeasure.jpa.quarkus;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.METHOD;
import static java.lang.annotation.ElementType.PARAMETER;
import static java.lang.annotation.ElementType.TYPE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import jakarta.enterprise.util.AnnotationLiteral;
import jakarta.enterprise.util.Nonbinding;
import jakarta.inject.Qualifier;
import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.Target;

/**
 * Selects the repository context of a named Quarkus persistence unit outside tenant routing:
 * {@code @NamedPersistenceUnit("billing") JpaRepositoryContext} is made over {@code
 * quarkus.hibernate-orm.billing}'s entity manager. The value is not binding, so one producer
 * ({@link QuarkusRepositoryContextProducer}) serves every unit the application configures.
 *
 * <p>Only the default unit is tenant-routed: this adapter's tenant resolver and connection resolver
 * are persistence-unit extensions of the default unit alone, and a named unit keeps Quarkus's
 * default of no multitenancy.
 */
@Qualifier
@Documented
@Retention(RUNTIME)
@Target({TYPE, METHOD, FIELD, PARAMETER})
public @interface NamedPersistenceUnit {

  /** The persistence unit's name, as {@code quarkus.hibernate-orm.<name>} configures it. */
  @Nonbinding
  String value();

  /** Supports inline instantiation of this qualifier. */
  final class Literal extends AnnotationLiteral<NamedPersistenceUnit>
      implements NamedPersistenceUnit {

    private static final long serialVersionUID = 1L;

    private final String value;

    public Literal(String value) {
      this.value = value;
    }

    @Override
    public String value() {
      return value;
    }
  }
}
