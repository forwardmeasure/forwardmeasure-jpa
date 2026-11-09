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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.quarkus.hibernate.orm.PersistenceUnit;
import jakarta.enterprise.inject.spi.Annotated;
import jakarta.enterprise.inject.spi.Bean;
import jakarta.enterprise.inject.spi.InjectionPoint;
import java.lang.annotation.Annotation;
import java.lang.reflect.Member;
import java.lang.reflect.Type;
import java.util.Set;
import org.junit.jupiter.api.Test;

class NamedPersistenceUnitTest {

  @Test
  void namesTheUnitTheInjectionPointAsksFor() {
    assertEquals(
        "billing",
        QuarkusRepositoryContextProducer.unitName(
            injectionPoint(new NamedPersistenceUnit.Literal("billing"))));
  }

  @Test
  void refusesTheDefaultUnitAndABlankName() {
    assertThrows(
        IllegalStateException.class,
        () ->
            QuarkusRepositoryContextProducer.unitName(
                injectionPoint(new NamedPersistenceUnit.Literal(PersistenceUnit.DEFAULT))));
    assertThrows(
        IllegalStateException.class,
        () ->
            QuarkusRepositoryContextProducer.unitName(
                injectionPoint(new NamedPersistenceUnit.Literal(" "))));
  }

  private static InjectionPoint injectionPoint(Annotation qualifier) {
    return new InjectionPoint() {
      @Override
      public Type getType() {
        return Object.class;
      }

      @Override
      public Set<Annotation> getQualifiers() {
        return Set.of(qualifier);
      }

      @Override
      public Bean<?> getBean() {
        return null;
      }

      @Override
      public Member getMember() {
        return null;
      }

      @Override
      public Annotated getAnnotated() {
        return null;
      }

      @Override
      public boolean isDelegate() {
        return false;
      }

      @Override
      public boolean isTransient() {
        return false;
      }
    };
  }
}
