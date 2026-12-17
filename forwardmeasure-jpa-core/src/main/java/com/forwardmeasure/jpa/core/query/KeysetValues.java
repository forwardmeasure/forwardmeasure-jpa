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
package com.forwardmeasure.jpa.core.query;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.UUID;

/** A page key's values as strings, and back to their attributes' types. */
public final class KeysetValues {

  private KeysetValues() {}

  /** The string a key value travels as. */
  public static String format(Object value) {
    if (value instanceof Enum<?> constant) {
      return constant.name();
    }
    if (value instanceof BigDecimal decimal) {
      return decimal.toPlainString();
    }
    if (value instanceof String
        || value instanceof UUID
        || value instanceof Instant
        || value instanceof OffsetDateTime
        || value instanceof LocalDate
        || value instanceof LocalDateTime
        || value instanceof Long
        || value instanceof Integer
        || value instanceof Short
        || value instanceof BigInteger
        // Double and Float print the shortest digits that read back as the same value.
        || value instanceof Double
        || value instanceof Float
        || value instanceof Boolean) {
      return value.toString();
    }
    throw new IllegalStateException(
        "A keyset-paged list cannot sort by a "
            + value.getClass().getName()
            + "; sort by a string, UUID, time, number, boolean, or enum attribute");
  }

  /**
   * The value of an attribute of this type that a key's string names.
   *
   * @throws InvalidKeysetCursorException when the string is not a value of that type
   */
  @SuppressWarnings({"unchecked", "rawtypes"})
  public static Object parse(Class<?> type, String value, String attribute) {
    try {
      if (type == String.class) return value;
      if (type == UUID.class) return UUID.fromString(value);
      if (type == Instant.class) return Instant.parse(value);
      if (type == OffsetDateTime.class) return OffsetDateTime.parse(value);
      if (type == LocalDate.class) return LocalDate.parse(value);
      if (type == LocalDateTime.class) return LocalDateTime.parse(value);
      if (type == Long.class || type == long.class) return Long.valueOf(value);
      if (type == Integer.class || type == int.class) return Integer.valueOf(value);
      if (type == Short.class || type == short.class) return Short.valueOf(value);
      if (type == BigInteger.class) return new BigInteger(value);
      if (type == BigDecimal.class) return new BigDecimal(value);
      if (type == Double.class || type == double.class) return Double.valueOf(value);
      if (type == Float.class || type == float.class) return Float.valueOf(value);
      if (type == Boolean.class || type == boolean.class) {
        if (!"true".equals(value) && !"false".equals(value)) {
          throw new IllegalArgumentException("not true or false");
        }
        return Boolean.valueOf(value);
      }
      if (type.isEnum()) return Enum.valueOf((Class<? extends Enum>) type, value);
    } catch (IllegalArgumentException | DateTimeParseException invalid) {
      throw new InvalidKeysetCursorException(
          "The cursor's value for " + attribute + " is not a " + type.getSimpleName(), invalid);
    }
    throw new IllegalStateException(
        "A keyset-paged list cannot sort by " + attribute + ", a " + type.getName());
  }
}
