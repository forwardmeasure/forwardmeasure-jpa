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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class KeysetCursorTest {

  private static final List<String> KEY =
      List.of(
          "2026-11-14T06:12:44.123456Z",
          "Ünïcødé, with: separators|",
          UUID.randomUUID().toString());

  @Test
  void aCursorCarriesItsKeyUnderItsScope() {
    String cursor = KeysetCursor.encode("investigations|status=OPEN", KEY);

    assertEquals(KEY, KeysetCursor.decode("investigations|status=OPEN", cursor));
    assertTrue(cursor.matches("[A-Za-z0-9_-]+"), () -> "base64url without padding: " + cursor);
    assertTrue(cursor.length() <= KeysetCursor.MAXIMUM_LENGTH);
  }

  @Test
  void theLastPageHasNoCursorAndNoCursorIsTheFirstPage() {
    assertNull(KeysetCursor.encode("investigations", null));
    assertNull(KeysetCursor.decode("investigations", null));
  }

  @Test
  void aCursorIsRefusedUnderAnotherListOrOtherFilters() {
    String cursor = KeysetCursor.encode("investigations|status=OPEN", KEY);

    assertThrows(
        InvalidKeysetCursorException.class,
        () -> KeysetCursor.decode("investigations|status=CLOSED", cursor));
    assertThrows(InvalidKeysetCursorException.class, () -> KeysetCursor.decode("dossiers", cursor));
  }

  @Test
  void anythingThatIsNotACursorIsRefused() {
    String valid = KeysetCursor.encode("dossiers", KEY);
    byte[] bytes = Base64.getUrlDecoder().decode(valid);
    byte[] truncated = java.util.Arrays.copyOf(bytes, bytes.length - 3);
    byte[] otherVersion = bytes.clone();
    otherVersion[0] = 2;
    byte[] trailing = java.util.Arrays.copyOf(bytes, bytes.length + 1);
    for (String cursor :
        List.of(
            "",
            "not*base64",
            "x".repeat(KeysetCursor.MAXIMUM_LENGTH + 1),
            encoded(truncated),
            encoded(otherVersion),
            encoded(trailing),
            encoded("plain text".getBytes(StandardCharsets.UTF_8)))) {
      assertThrows(
          InvalidKeysetCursorException.class,
          () -> KeysetCursor.decode("dossiers", cursor),
          () -> "refused: " + cursor);
    }
  }

  @Test
  void aKeyTooLongForPagingV1IsAProgrammingErrorNotACursor() {
    IllegalStateException refused =
        assertThrows(
            IllegalStateException.class,
            () -> KeysetCursor.encode("documents", List.of("n".repeat(900), "id")));
    assertTrue(refused.getMessage().contains("over paging-v1's 1024"), refused.getMessage());
  }

  @Test
  void keyValuesRoundTripThroughTheirAttributeTypes() {
    Instant at = Instant.parse("2026-11-14T06:12:44.123456Z");
    UUID id = UUID.randomUUID();
    assertEquals(at, KeysetValues.parse(Instant.class, KeysetValues.format(at), "createdAt"));
    assertEquals(id, KeysetValues.parse(UUID.class, KeysetValues.format(id), "uuid"));
    assertEquals(42L, KeysetValues.parse(long.class, KeysetValues.format(42L), "id"));
    assertEquals(
        SortDirection.DESCENDING,
        KeysetValues.parse(
            SortDirection.class, KeysetValues.format(SortDirection.DESCENDING), "direction"));
    assertEquals(Boolean.TRUE, KeysetValues.parse(Boolean.class, "true", "active"));
  }

  @Test
  void aValueThatIsNotOfItsAttributesTypeIsAnInvalidCursor() {
    for (Class<?> type :
        List.of(UUID.class, Instant.class, Long.class, SortDirection.class, Boolean.class)) {
      InvalidKeysetCursorException refused =
          assertThrows(
              InvalidKeysetCursorException.class,
              () -> KeysetValues.parse(type, "nonsense", "key"));
      assertTrue(
          refused.getMessage().startsWith("The cursor's value for key"), refused.getMessage());
    }
  }

  @Test
  void aRequestNeedsAPositiveLimitAndTakesAnyLarger() {
    assertThrows(IllegalArgumentException.class, () -> KeysetPageRequest.first(List.of(), 0));
    assertEquals(1_001, KeysetPageRequest.first(List.of(), 1_001).limit());
    assertEquals(Integer.MAX_VALUE, KeysetPageRequest.first(List.of(), Integer.MAX_VALUE).limit());
    assertNull(KeysetPageRequest.first(List.of(), 10).after());
    assertThrows(
        IllegalArgumentException.class,
        () -> new KeysetPageRequest(List.of(), List.of("1"), "1", 10));
    assertEquals("7", KeysetPageRequest.afterRow(List.of(), "7", 10).afterRow());
  }

  @Test
  void aPagesNextRowIsTheIdentifierItsKeyEndsWith() {
    assertEquals("42", new KeysetPage<>(List.of("a"), List.of("alpha", "42")).nextRow());
    assertNull(new KeysetPage<>(List.of("a"), null).nextRow());
  }

  private static String encoded(byte[] bytes) {
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }
}
