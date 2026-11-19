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

import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The DID of a business object a product owns - a {@link Subject} - as every product names it:
 * {@code did:fwm:<kind>:<uuid>}, for example {@code
 * did:fwm:investigation:5e1f5a3e-0000-4000-8000-00000000e001}.
 *
 * <p>The tenant is not part of it: a subject lives in its tenant's database, and its UUID is
 * already unique everywhere. That lets every holder - another product's run, build or extraction, a
 * human task - compute the DID from the identifier it already stores, with no lookup and no tenant
 * to thread through; the agent ensemble's schema derives it in a generated column.
 */
public final class SubjectDids {

  /** The subject kind of an Entity Intelligence investigation. */
  public static final String INVESTIGATION = "investigation";

  private static final String PREFIX = "did:fwm:";
  private static final Pattern KIND = Pattern.compile("[a-z][a-z0-9-]{0,62}");

  private SubjectDids() {}

  /** The DID of the subject of {@code kind} identified by {@code id}. */
  public static String of(String kind, UUID id) {
    requireKind(kind);
    Objects.requireNonNull(id, "id");
    return PREFIX + kind + ":" + id;
  }

  /** The DID of the investigation identified by {@code id}. */
  public static String investigation(UUID id) {
    return of(INVESTIGATION, id);
  }

  /**
   * The kind a subject DID names.
   *
   * @throws IllegalArgumentException when {@code did} is not a subject DID
   */
  public static String kind(String did) {
    return parse(did)[0];
  }

  /**
   * The identifier a subject DID names.
   *
   * @throws IllegalArgumentException when {@code did} is not a subject DID
   */
  public static UUID id(String did) {
    return UUID.fromString(parse(did)[1]);
  }

  /** Whether {@code did} is a subject DID: {@code did:fwm:<kind>:<uuid>}. */
  public static boolean isSubjectDid(String did) {
    try {
      parse(did);
      return true;
    } catch (IllegalArgumentException notOne) {
      return false;
    }
  }

  private static String[] parse(String did) {
    if (did == null || !did.startsWith(PREFIX)) {
      throw new IllegalArgumentException("Not a subject DID (did:fwm:<kind>:<uuid>): " + did);
    }
    String[] parts = did.substring(PREFIX.length()).split(":", -1);
    if (parts.length != 2 || !KIND.matcher(parts[0]).matches()) {
      throw new IllegalArgumentException("Not a subject DID (did:fwm:<kind>:<uuid>): " + did);
    }
    UUID id;
    try {
      id = UUID.fromString(parts[1]);
    } catch (IllegalArgumentException notAUuid) {
      throw new IllegalArgumentException(
          "Not a subject DID (did:fwm:<kind>:<uuid>), its identifier is no UUID: " + did, notAUuid);
    }
    if (!id.toString().equals(parts[1])) {
      throw new IllegalArgumentException(
          "Not a subject DID (did:fwm:<kind>:<uuid>), its UUID is not in canonical form: " + did);
    }
    return parts;
  }

  private static void requireKind(String kind) {
    if (kind == null || !KIND.matcher(kind).matches()) {
      throw new IllegalArgumentException(
          "A subject kind is lowercase letters, digits and '-', starting with a letter: " + kind);
    }
  }
}
