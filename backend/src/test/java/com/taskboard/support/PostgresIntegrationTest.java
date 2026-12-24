package com.taskboard.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Base class for tests that need the real schema.
 *
 * <p>The default test profile runs on H2 with {@code ddl-auto: create-drop} and Flyway disabled,
 * which means the schema under test is generated from the entity annotations and the migrations
 * are never executed. Anything Postgres-specific — {@code FOR UPDATE SKIP LOCKED}, the partial
 * outbox index, the {@code JSONB} metadata column, {@code ON DELETE CASCADE} on comments — is
 * therefore untested there, and the two schemas can drift apart silently.
 *
 * <p>This runs the migrations against a real Postgres, so V1–V16 are exercised and the mapping is
 * checked against the schema the application actually deploys. The Testcontainers dependencies were
 * already declared in {@code pom.xml} for this purpose and were previously unused.
 *
 * <p>The container is {@code static}, so it starts once and is shared by every subclass rather than
 * per test class.
 *
 * <p><strong>Skipping:</strong> {@code disabledWithoutDocker} keeps the suite runnable on a machine
 * with no Docker daemon. That also means a green local run does not imply these ran — CI must
 * provide Docker, or this coverage is silently absent.
 */
@SpringBootTest
@ActiveProfiles({"test", "pgtest"})
@Testcontainers(disabledWithoutDocker = true)
public abstract class PostgresIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:15-alpine");
}
