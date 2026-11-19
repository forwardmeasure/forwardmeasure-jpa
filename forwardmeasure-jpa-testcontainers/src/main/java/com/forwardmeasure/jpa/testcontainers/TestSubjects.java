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
package com.forwardmeasure.jpa.testcontainers;

import com.forwardmeasure.database.migration.api.DatabaseTarget;
import com.forwardmeasure.database.migration.api.MigrationException;
import com.forwardmeasure.database.migration.api.MigrationPlan;
import com.forwardmeasure.database.migration.api.MigrationRequest;
import com.forwardmeasure.database.migration.liquibase.LiquibaseMigrationEngine;
import com.forwardmeasure.jpa.identity.entity.SubjectDids;
import com.forwardmeasure.jpa.tenancy.TenantSchema;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;

/**
 * Registers subjects in a test database's subject registry ({@code identity.subject}) the way their
 * owning product does when it creates the object, for tests of a product that only refers to them:
 * every reference to a subject has a RESTRICT foreign key to its row, so a test's run, build,
 * extraction or open human task about an investigation needs the investigation registered first.
 * Seeded by a parameterized Liquibase changelog ({@value #CHANGELOG}), like the tests' actors; the
 * changelog table lives in the test's own schema.
 */
public final class TestSubjects {

  /** The fixture changelog: one subject per application. */
  public static final String CHANGELOG = "db/changelog/forwardmeasure-jpa-test-subjects.xml";

  /** The product that owns investigation subjects, as Entity Intelligence registers them. */
  public static final String INVESTIGATION_OWNER = "entity-intelligence";

  private TestSubjects() {}

  /**
   * Registers the Entity Intelligence investigation {@code investigation} as a subject of the
   * database {@code dataSource} reaches, recording the fixture in {@code schema}, and returns its
   * DID.
   */
  public static String registerInvestigation(
      DataSource dataSource, TenantSchema schema, UUID investigation) {
    String did = SubjectDids.investigation(investigation);
    register(dataSource, schema, did, SubjectDids.INVESTIGATION, INVESTIGATION_OWNER);
    return did;
  }

  /**
   * {@link #registerInvestigation(DataSource, TenantSchema, UUID)} for a tenant database whose
   * fixtures record themselves in the schema named {@code changelogSchema} (a product's functional
   * schema, for one).
   */
  public static String registerInvestigation(
      DataSource dataSource, String changelogSchema, UUID investigation) {
    String did = SubjectDids.investigation(investigation);
    register(dataSource, changelogSchema, did, SubjectDids.INVESTIGATION, INVESTIGATION_OWNER);
    return did;
  }

  /** Registers the subject {@code did} of {@code kind}, owned by {@code owner}. */
  public static void register(
      DataSource dataSource, TenantSchema schema, String did, String kind, String owner) {
    register(dataSource, Objects.requireNonNull(schema, "schema").value(), did, kind, owner);
  }

  /**
   * Registers the subject {@code did} of {@code kind}, owned by {@code owner}, recording the
   * fixture in the schema {@code changelogSchema}.
   */
  public static void register(
      DataSource dataSource, String changelogSchema, String did, String kind, String owner) {
    Objects.requireNonNull(dataSource, "dataSource");
    Objects.requireNonNull(changelogSchema, "changelogSchema");
    try {
      new LiquibaseMigrationEngine(TestSubjects.class.getClassLoader())
          .migrate(
              new MigrationRequest(
                  dataSource,
                  DatabaseTarget.schema(changelogSchema),
                  new MigrationPlan(
                      "forwardmeasure-jpa-test-subjects",
                      LiquibaseMigrationEngine.PROVIDER,
                      List.of(CHANGELOG),
                      Set.of(),
                      Set.of(),
                      Map.of(
                          "forwardmeasure.test.subject-did",
                          Objects.requireNonNull(did, "did"),
                          "forwardmeasure.test.subject-kind",
                          Objects.requireNonNull(kind, "kind"),
                          "forwardmeasure.test.subject-owner",
                          Objects.requireNonNull(owner, "owner")))));
    } catch (MigrationException failure) {
      throw new IllegalStateException("Could not register the test subject " + did, failure);
    }
  }
}
