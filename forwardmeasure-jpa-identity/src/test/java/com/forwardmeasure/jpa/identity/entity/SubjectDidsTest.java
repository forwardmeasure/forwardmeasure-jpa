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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class SubjectDidsTest {

  private static final UUID ID = UUID.fromString("5e1f5a3e-0000-4000-8000-00000000e001");

  @Test
  void namesAnInvestigationByKindAndUuid() {
    String did = SubjectDids.investigation(ID);
    assertEquals("did:fwm:investigation:5e1f5a3e-0000-4000-8000-00000000e001", did);
    assertEquals(SubjectDids.INVESTIGATION, SubjectDids.kind(did));
    assertEquals(ID, SubjectDids.id(did));
    assertTrue(SubjectDids.isSubjectDid(did));
    assertEquals("did:fwm:population:" + ID, SubjectDids.of("population", ID));
  }

  @Test
  void refusesWhatIsNoSubjectDid() {
    assertFalse(SubjectDids.isSubjectDid(null));
    assertFalse(SubjectDids.isSubjectDid("did:web:kriyagentic.com:actors:keycloak:" + ID));
    assertFalse(SubjectDids.isSubjectDid("did:fwm:investigation:INV-1"));
    assertFalse(SubjectDids.isSubjectDid("did:fwm:investigation:" + ID + ":extra"));
    assertFalse(SubjectDids.isSubjectDid("did:fwm:Investigation:" + ID));
    assertFalse(SubjectDids.isSubjectDid("did:fwm:investigation:" + ID.toString().toUpperCase()));
    assertThrows(IllegalArgumentException.class, () -> SubjectDids.id("did:fwm:investigation:x"));
    assertThrows(IllegalArgumentException.class, () -> SubjectDids.of("Investigation", ID));
    assertThrows(IllegalArgumentException.class, () -> SubjectDids.of("in_vestigation", ID));
    assertThrows(NullPointerException.class, () -> SubjectDids.of("investigation", null));
  }
}
