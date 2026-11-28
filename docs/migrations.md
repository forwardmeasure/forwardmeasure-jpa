# Migration Ownership

## Rule

Exactly one deployment component owns database migration. Runtime services
must not race one another by automatically applying the same changelog.

Every changelog is written as it should exist from scratch: one clean create
per table, with no patch changesets (no ALTERs, data moves or backfills layered
on earlier changesets). Constraint or sequence-ownership SQL that Liquibase OSS
cannot express as a tag lives inside the same create changeset.

**Frozen since 2026-11-28 (owner):** deployed installations are no longer reset
on every schema change. The changesets they have run are recorded in
`forwardmeasure-platform/scripts/deployed-changesets.json` and are never edited
or removed. Until the next planned data reset, a schema change is a new
changeset appended after them, and it may alter or backfill. Each such
changeset, and any code that copes with rows written before it, is listed in
`forwardmeasure-platform/docs/schema-fold-ledger.md` with how it folds back into
the creates. At that reset the ledger is applied, so the rule above holds again.
`python3 scripts/check-migration-baselines.py` (forwardmeasure-platform) checks
both.

`forwardmeasure-jpa-liquibase` is a library. It supplies:

- `db/changelog/forwardmeasure-jpa-identity.xml`, the tenant's identity schema;
- `TenantIdentityMigrator`, which creates and migrates the identity schema in a
  tenant database and grants roles access to it; and
- `TenantSchemaMigrator` for applying a product's changelog to one validated
  tenant schema.

`TenantSchemaMigrator` is deliberately a thin adapter over the independent
`forwardmeasure-database-migrations` API and Liquibase provider. The generic
project owns connection acquisition, target restoration, validation, status,
contexts, labels, parameters and provider execution. This JPA project owns only
its stable changelog fragments and the conversion from `TenantSchema` to an
explicit database target.

`forwardmeasure-jpa-locking` independently packages
`db/changelog/forwardmeasure-jpa-locking.xml`. Consumers include it only when
they use named transaction-scoped locks. Application changelogs own the lock
row seed data because lock names are domain contracts, not foundation data.

The platform migration application remains responsible for discovering
tenants, ordering platform and application changelogs, recording operational
status, and handling retry policy.

## The Identity Schema

Each tenant database has exactly one actor table, `identity.actor`
(`IdentitySchema.NAME`), shared by every product in that tenant. An actor is
one person or service account with access to the tenant, identified by
`(identity_provider, subject_identifier)`; both are required.

- Actors are provisioned deliberately when tenant access is granted, and
  disabled (`disabled_at`), never deleted, when it is removed. Nothing creates
  an actor on first sight; an unknown or disabled actor is refused.
- Tenant provisioning runs `TenantIdentityMigrator.migrate()` before migrating
  any product's functional schema. It is idempotent and safe to run from every
  product's provisioning.
- Products' runtime roles get `TenantIdentityMigrator.grantRead(role)`: they
  read actors and nothing else in the identity schema. Only the tenant-access
  provisioning identity gets `grantProvisioning(role)`, which can create and
  disable actors but not delete them.
- No product changelog creates an actor table.

## New Consumer Tables

A consumer owns its concrete entity tables and changelogs in its own
functional schema. A table extending `OwnedEntity` must include:

- its primary key and sequence or other chosen ID generator;
- `version`, `uuid`, `created_at`, and `updated_at`;
- a non-null `owner_id`;
- a uniquely named foreign key from `owner_id` to `identity.actor(id)`
  (`referencedTableSchemaName="identity"`); and
- a unique constraint on `uuid`.

Any other column that records who did something (an audit or lifecycle
actor) is likewise a foreign key to `identity.actor(id)`.

## Platform baseline audit — 2026-10-26

The user chose fresh databases and a new tenant, with no legacy-data migration. The full
compatibility reactor was inventoried, including its optional Itineris profile: **23 production
changelog resources, 106 changesets**. A clean baseline keeps one table creation with its final
columns, indexes and constraints; it does not require combining unrelated tables into one large
changeset or renumbering existing creation IDs.

| Owner | Production files | Coverage and result |
| --- | ---: | --- |
| JPA foundation | 4 | Identity, platform tenant registry/lifecycle admission, async tasks, named locks. Removed the locking table's legacy `MARK_RAN` skip; repeat application uses Liquibase history. |
| OpenWorkflow | 8 | Tenant PostgreSQL schema, platform persistence, PostgreSQL master, Cassandra master/keyspaces/journal/snapshots/projections/application. Already baseline definitions, including native UUID request correlations. |
| AgentOS | 3 | Governance, execution and master. Already baseline definitions, including native UUID execution correlation. |
| Agent Ensemble / Indexical | 3 | Extraction, result/evidence/outbox tables and master. Already baseline definitions. |
| Data Streaming | 2 | PostgreSQL persistence and Cassandra keyspaces/journal/snapshots. Already baseline definitions. |
| Decision Engine | 1 | Ruleset versions and durable version counters. Removed the historical counter backfill; the repository allocates the initial counter atomically on first use. |
| Entity Intelligence | 1 | All domain tables, Selfsame decision records, admission checkpoints, lifecycle fields and required guard-config seed. Already baseline definitions after the preceding cleanup. |
| Itineris | 1 | Folded graph/analytics constraints, sequence ownership, reconciliation timestamp and reconciliation index into the three original table creations. Removed three patch changesets. |

All production include paths resolve. A normalized before/after comparison preserved final column
attributes, constraints, indexes, sequences and required seed data; only the historical counter
backfill and legacy table skip were intentionally removed. Cassandra bootstrap metadata and
Itineris graph-store creation code were also inspected: they create storage directly and have no
historical migration chain to consolidate. Helm migration jobs delegate to these resources.

Fixture-only changelogs, generic migration-provider test scenarios and third-party schemas are
outside the production baseline inventory. Selfsame implementation files were not changed in this
pass. Changelogs already following the baseline rule were retained rather than rewritten.

### Repeating the source audit

From `forwardmeasure-platform/`:

```bash
python3 scripts/check-migration-baselines.py
```

The script discovers repositories from `reactor.xml`, including optional profiles, and lists every
production changelog. It checks include resolution, duplicate changeset/table/column definitions,
patch operations, backfills, legacy skip conditions and misplaced constraints/indexes. This is
structural source validation, not SQL execution or verification against a running database.

### Deployment and verification

These are fresh-install baselines for **both tenant schemas and affected control-plane databases**.
An existing control-plane database is not made fresh merely by choosing a new tenant alias. Do not
reuse old Liquibase history, clear checksums to force compatibility, or import old workflow
queues/history into the new tenant. No live database, tenant or deployment was changed in this pass.

Source audit: **PASS**, all 23 production resources (`/tmp/platform-migration-baseline-audit.log`).
Full-reactor production/test-source compilation: **BUILD SUCCESS**, all **656 modules**, process
exit 0 (`/tmp/platform-all-migrations-baseline.log`). Tests were not executed, per the standing
verification directive in `forwardmeasure-openworkflow/AGENTS.md`. No live migrations were run.

Command, from `forwardmeasure-openworkflow/`:

```bash
FWD_BUILD_MEMORY_HIGH=12G FWD_BUILD_MEMORY_MAX=16G FWD_BUILD_SWAP_MAX=1G \
./scripts/build-bounded.sh \
  -f ../forwardmeasure-platform/reactor.xml \
  -T1 -B -ntp -fae \
  -Dmdep.skip=true -Dskip.npm -Dskip.installnodenpm \
  -DskipTests -DskipITs -Dmaven.test.skip=false \
  -Dmaven.build.cache.enabled=false test-compile \
  > /tmp/platform-all-migrations-baseline.log 2>&1
```
