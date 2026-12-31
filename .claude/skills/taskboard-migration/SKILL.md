---
name: taskboard-migration
description: Add a Flyway migration to the TaskBoardApp backend — next version number, which of the two migration locations to use, keeping the JPA entity and the schema in sync, and actually exercising it with the Testcontainers/Postgres profile rather than the H2 default. Use this whenever a change touches the database schema or a JPA entity's mapping: a new column, table, index, constraint, enum value, or nullability change, and whenever a request mentions "add a field to Card", "store X", "a migration", or an entity annotation change — and use it before editing anything under db/migration, because an already-applied migration must never be edited and that rule is easy to break by reflex.
---

# Adding a Flyway migration

## Where migrations live

```
backend/src/main/resources/db/migration/       V1__ … V16__   the real schema  ← next is V17__
backend/src/main/resources/db/dev-migration/   V3__, V5__, V8__  dev-only seed data
```

Only `classpath:db/migration` is configured in `application.yml`
(`spring.flyway.locations`). `db/dev-migration` holds sample boards and seeded admin/moderator
users; it is a separate location precisely so that seed data is never applied to a real
deployment. Note that its version numbers overlap with the real schema's — they are not a single
sequence, so do not read `V8__create_admin_and_moderator_users.sql` as "the eighth migration".

**The next schema migration is `V17__<snake_case_description>.sql`.** Check the directory before
you name a file; if someone has added one since this skill was written, take the next free number.

## An applied migration is immutable

Never edit, rename or renumber a migration that is already committed. Flyway records a checksum
per applied version in `flyway_schema_history`; changing the file makes that checksum disagree with
the recorded one. Every environment that already ran it then either fails validation or — worse
here, because `validate-on-migrate: false` is set in `application.yml` — carries on with a schema
that silently no longer matches what the file says. Developer machines, CI and production would
each have a different schema, and nothing would report it.

So: to change something a previous migration created, **add a new version that alters it**. V16 is
the model — it reshapes V15's `idx_outbox_pending` by dropping and recreating it in a new file
rather than editing V15:

```sql
-- The relay's pending query must skip parked rows as well as delivered ones, so the partial index
-- it walks is rebuilt over the same predicate.
DROP INDEX IF EXISTS idx_outbox_pending;

CREATE INDEX idx_outbox_pending
    ON outbox_events (created_at)
    WHERE published_at IS NULL AND failed_at IS NULL;
```

A `PreToolUse` hook enforces this: `.claude/hooks/block-applied-migration-edit.mjs`, wired to
`Edit|MultiEdit|Write|NotebookEdit` in `.claude/settings.json`. It denies writes to a versioned
`V<n>__*.sql` under either `db/migration` or `db/dev-migration` when the file is **committed in git
HEAD**, or when its version appears in `flyway_schema_history` in the local `taskboard-postgres`
container. An uncommitted, never-applied migration stays editable — that is the point of writing
one — and `R__`/unversioned files are not checked, since they are not checksum-frozen the same way.

Treat a refusal as the rule working, not an obstacle to route around: add a new version instead.
The denial message names the next free version for you. If a migration genuinely has not run
anywhere and the author intends to rewrite it, say so explicitly and let the human revert it from
git first; do not quietly rewrite applied history.

## Write the migration and the entity together

The schema and the JPA mapping are two statements of the same fact, and they are only checked
against each other when the Postgres profile runs (see below). Keep three things aligned:

1. **Nullability.** `V14__enforce_not_null_flags.sql` exists because boolean flags are mapped as
   Java primitives (`boolean archived`), and a `NULL` row cannot be loaded into one at all. If your
   new column maps to a primitive or to a `@Version` field, it needs `NOT NULL`. Follow V14's
   shape — backfill first, then constrain, because `SET NOT NULL` fails on an existing `NULL`:

   ```sql
   UPDATE boards SET archived = false WHERE archived IS NULL;
   ALTER TABLE boards ALTER COLUMN archived SET DEFAULT false;
   ALTER TABLE boards ALTER COLUMN archived SET NOT NULL;
   ```

   V14 also fixes the `@Version` columns V13 added as nullable: a `NULL` version makes Hibernate
   treat a loaded row as transient, so optimistic locking stops protecting anything. If you add a
   version column, give it `NOT NULL DEFAULT 0` from the start.

2. **Timestamps.** Use `TIMESTAMP WITH TIME ZONE`. V14's last statement exists only because
   `board_members.created_at` was the one column created without it. Hibernate is configured with
   `hibernate.jdbc.time_zone: UTC`, so a naive column stores whatever the server's zone was.

3. **Column and table names.** Hibernate's default naming strategy maps `createdAt` →
   `created_at`, `BoardList` → `board_list`; the entities override the table where it differs
   (`board_lists`). Check the `@Table`/`@Column` on the entity rather than assuming.

For a *new* table, V15 is the reference — explicit types, `NOT NULL` where the entity demands it,
and a comment explaining why the table exists:

```sql
CREATE TABLE outbox_events (
    id            BIGSERIAL    PRIMARY KEY,
    event_kind    VARCHAR(50)  NOT NULL,
    payload       TEXT         NOT NULL,
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    published_at  TIMESTAMP WITH TIME ZONE,
    attempts      INTEGER      NOT NULL DEFAULT 0,
    last_error    TEXT
);

-- The relay's only query: the oldest unpublished rows. Partial, so published history does not
-- grow the index the sweep walks.
CREATE INDEX idx_outbox_pending
    ON outbox_events (created_at)
    WHERE published_at IS NULL;
```

Comments in these files explain the *why*, not the DDL — read V15 and V16 before writing a new one
and match that register. A reader six months out needs to know which query an index serves.

## The default test profile does not run your migration

This is the trap. `src/test/resources/application-test.yml` sets:

```yaml
spring:
  jpa:
    hibernate:
      ddl-auto: create-drop
  flyway:
    enabled: false
```

So under the `test` profile the schema is **generated from the entity annotations** and the
migrations never execute. A green `./mvnw test` therefore proves nothing about your SQL: a typo, a
missing backfill, a `NOT NULL` that fails on existing rows, or outright drift between entity and
schema all pass. H2 also accepts a different SQL dialect than Postgres, so Postgres-specific
constructs used in this repo — `FOR UPDATE SKIP LOCKED`, the partial outbox index, `JSONB`
columns, `ON DELETE CASCADE` on comments — are untested there by construction.

What actually runs migrations is `src/test/java/com/taskboard/support/PostgresIntegrationTest.java`:

```java
@SpringBootTest
@ActiveProfiles({"test", "pgtest"})
@Testcontainers(disabledWithoutDocker = true)
public abstract class PostgresIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:15-alpine");
}
```

`src/test/resources/application-pgtest.properties` layers over the `test` profile to re-enable
Flyway, set `ddl-auto=none` so the migrations own the schema, and — importantly — undo the pinned
H2 dialect, which Testcontainers does not touch because it only replaces the connection.

Extend that class for anything that depends on the real schema. `OutboxDeliveryIntegrationTest` and
`CardMovePositionConcurrencyTest` already do. The container is `static`, so it starts once and is
shared across subclasses.

`disabledWithoutDocker = true` means these tests **silently skip** on a machine with no Docker
daemon. A green local run does not prove your migration applies. Start Docker (`docker-compose up -d`
brings up the infra stack) and confirm the Postgres tests actually ran before claiming the
migration works.

## Checklist

1. Next free number in `db/migration`, named `V17__<what_it_does>.sql`.
2. Entity change in `model/entity/` that matches it — and remember every entity here implements
   `Serializable` for Redis.
3. If a response DTO now carries the new field, update the DTO record, its static factory, and
   `frontend/src/types/index.ts`.
4. Run it for real:
   ```bash
   cd backend
   ./mvnw test -Dtest=OutboxDeliveryIntegrationTest     # or your new PostgresIntegrationTest subclass
   ./mvnw test                                          # the H2 suite, for the mapping
   ```
   Check the output for `Tests run`, not just `BUILD SUCCESS` — a skipped Testcontainers test still
   builds successfully.
5. Never edit the file you just added once it has been committed and applied anywhere.
