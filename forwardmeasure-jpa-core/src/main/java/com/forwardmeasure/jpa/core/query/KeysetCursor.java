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

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Objects;

/**
 * The opaque cursor a REST list hands out for a {@link KeysetPage#next()} key (the platform's
 * paging-v1 cursor): base64url, without padding, of a version, a digest of the list's scope, and
 * the key's values, each length a 32-bit integer, so a key of any size and any number of values
 * travels whole.
 *
 * <p>The scope names the list and the filters it was read with, for example {@code
 * "investigations|status=OPEN"}. A cursor decodes only under the scope it was issued for, so a
 * cursor from another list, or from the same list with other filters, is refused instead of
 * silently reading the wrong rows. A cursor is not secret and carries no authority: the list's own
 * filters still decide which rows the caller may see.
 */
public final class KeysetCursor {

  private static final byte VERSION = 2;
  private static final int SCOPE_DIGEST_BYTES = 8;

  private KeysetCursor() {}

  /** The cursor for this key under this scope; null when the key is null (the last page). */
  public static String encode(String scope, List<String> key) {
    Objects.requireNonNull(scope, "scope");
    if (key == null) {
      return null;
    }
    if (key.isEmpty()) {
      throw new IllegalArgumentException("A page key has at least the identifier");
    }
    List<byte[]> values = new ArrayList<>(key.size());
    long valueBytes = 0;
    for (String value : key) {
      byte[] bytes = Objects.requireNonNull(value, "key value").getBytes(StandardCharsets.UTF_8);
      values.add(bytes);
      valueBytes += bytes.length;
    }
    long headerBytes = 1L + SCOPE_DIGEST_BYTES + (1L + values.size()) * Integer.BYTES;
    ByteBuffer buffer = ByteBuffer.allocate(Math.toIntExact(headerBytes + valueBytes));
    buffer.put(VERSION).put(scopeDigest(scope));
    buffer.putInt(values.size());
    for (byte[] value : values) {
      buffer.putInt(value.length);
      buffer.put(value);
    }
    return Base64.getUrlEncoder().withoutPadding().encodeToString(buffer.array());
  }

  /** The key a cursor carries; null for a null cursor (the first page). */
  public static List<String> decode(String scope, String cursor) {
    Objects.requireNonNull(scope, "scope");
    if (cursor == null) {
      return null;
    }
    ByteBuffer buffer;
    try {
      buffer = ByteBuffer.wrap(Base64.getUrlDecoder().decode(cursor));
    } catch (IllegalArgumentException notBase64) {
      throw new InvalidKeysetCursorException("The cursor is not base64url", notBase64);
    }
    try {
      if (buffer.get() != VERSION) {
        throw new InvalidKeysetCursorException("The cursor version is unknown");
      }
      byte[] digest = new byte[SCOPE_DIGEST_BYTES];
      buffer.get(digest);
      if (!MessageDigest.isEqual(digest, scopeDigest(scope))) {
        throw new InvalidKeysetCursorException(
            "The cursor was issued for another list or other filters than " + scope);
      }
      int count = buffer.getInt();
      if (count <= 0 || count > buffer.remaining() / Integer.BYTES) {
        throw new InvalidKeysetCursorException("The cursor carries an invalid key count");
      }
      List<String> key = new ArrayList<>(count);
      var decoder =
          StandardCharsets.UTF_8
              .newDecoder()
              .onMalformedInput(CodingErrorAction.REPORT)
              .onUnmappableCharacter(CodingErrorAction.REPORT);
      for (int index = 0; index < count; index++) {
        int length = buffer.getInt();
        if (length < 0 || length > buffer.remaining()) {
          throw new InvalidKeysetCursorException("The cursor carries an invalid key length");
        }
        key.add(decoder.decode(buffer.slice(buffer.position(), length)).toString());
        buffer.position(buffer.position() + length);
      }
      if (buffer.hasRemaining()) {
        throw new InvalidKeysetCursorException("The cursor has bytes after its key");
      }
      return List.copyOf(key);
    } catch (java.nio.BufferUnderflowException truncated) {
      throw new InvalidKeysetCursorException("The cursor is truncated", truncated);
    } catch (CharacterCodingException notUtf8) {
      throw new InvalidKeysetCursorException("The cursor's key is not UTF-8", notUtf8);
    }
  }

  private static byte[] scopeDigest(String scope) {
    try {
      return Arrays.copyOf(
          MessageDigest.getInstance("SHA-256").digest(scope.getBytes(StandardCharsets.UTF_8)),
          SCOPE_DIGEST_BYTES);
    } catch (NoSuchAlgorithmException missing) {
      throw new IllegalStateException("SHA-256 is required of every Java runtime", missing);
    }
  }
}
