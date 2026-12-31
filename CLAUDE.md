# CLAUDE.md

Guidance for Claude Code (claude.ai/code) when working in this repository.

## Overview

Full-stack Kanban task board. **Backend**: Spring Boot 4.0.9 on Java 25 (`/backend`, Maven).
**Frontend**: React 19 + TypeScript + Vite + Zustand + Tailwind (`/frontend`).
Infrastructure: PostgreSQL, Redis (cache), RabbitMQ (event bus), STOMP WebSocket for live updates.

---

## Commands

### Backend (`/backend`)

```bash
docker-compose up -d              # Postgres, Redis, RabbitMQ (compose file lives in /backend)
./mvnw spring-boot:run            # mvnw.cmd on Windows
./mvnw test                       # full suite
./mvnw test -Dtest=BoardServiceTest
./mvnw clean package
```

`APP_JWT_SECRET` has no default — the app will not start without it (a shipped default would
mean every deployment that forgets to set it shares a public signing key).

Most tests run the `test` profile: H2 in-memory, `ddl-auto: create-drop`, Flyway **off**, Redis and
RabbitMQ listeners off, `spring.cache.type: none`. Tests that must exercise real PostgreSQL and the
actual migrations extend `support/PostgresIntegrationTest` (Testcontainers, `application-pgtest.properties`)
— so a migration bug will not show up in the default suite.

### Frontend (`/frontend`)

```bash
npm install
npm run dev       # Vite dev server on http://localhost:3000
npm run build     # tsc && vite build
npm run lint      # eslint, --max-warnings 0
```

Vite proxies `/api` → `localhost:8080`. It does **not** proxy `/ws`; `services/websocket.ts`
connects to `http://localhost:8080/ws` directly.

---

## Backend architecture

```
controller/     Thin REST endpoints; delegate to service
service/        Business logic; owns transactions and caching
repository/     Spring Data JPA
model/
  entity/       JPA entities — mutable Lombok classes, all Serializable (Redis)
  dto/request/  Inbound records, validated with Jakarta Validation
  dto/response/ Outbound records, Serializable
  event/        Sealed DomainEvent hierarchy (RabbitMQ payloads)
security/       JWT filter/provider, AuthorizationService, rate limiting, STOMP authorizer
config/         Security, Redis, RabbitMQ, WebSocket
messaging/
  producer/     OutboxRecorder → OutboxRelay → EventPublisher
  consumer/     Analytics, Notification, DeadLetter, ConsumedEventGuard
service/event/  In-process Spring application events (*AppEvent) + listeners
exception/      GlobalExceptionHandler, ErrorResponse
```

### Conventions that matter

**DTOs and events are records; entities stay Lombok classes** (JPA needs mutability). Records with
many components keep a Lombok `@Builder`; defaults and null-collection normalisation go in the
compact canonical constructor, which both the builder and Jackson route through.

**Entity → DTO conversion lives as static factory methods on the response record itself** — there is
no mapper package. `BoardDTO` is the canonical example: `from(board)`, `fromWithMembers(...)`,
`fromWithDetails(...)`. The overloads exist to make fetch depth explicit at the call site:
`spring.jpa.open-in-view` is off, so a factory that walks `board.getLists()` requires the caller to
have loaded the graph through a `JOIN FETCH` query first, or it is an N+1 / `LazyInitializationException`.
Pick the variant matching what you actually fetched. Board members are not a JPA association —
they live in their own `BoardMember` table and are loaded via `BoardMemberRepository` and passed in.

**`model/event` is a sealed `DomainEvent` hierarchy**, so consumers dispatch with an exhaustive
`switch` and a new event type becomes a compile error in every consumer that ignores it.
`EventPublisher` takes `DomainEvent`, not `Object`.

**Events go through a transactional outbox.** Services publish in-process `*AppEvent`s; listeners
record rows via `OutboxRecorder`; `OutboxRelay` polls (1s) and publishes with publisher confirms, so
a committed state change and its event cannot diverge. Rows are parked after
`taskboard.outbox.max-attempts` (10). Consumers deduplicate through `ConsumedEventGuard`.

**Caching is a service-layer concern** — never in controllers or repositories. TTLs come from
`taskboard.cache.*` (minutes): `default-ttl: 60`, `boards-ttl: 30`, `board-summaries-ttl: 2`, plus
`comments-ttl`, which `RedisConfig` reads with a `:10` fallback and `application.yml` does not
define — so the comments region silently runs on that default. An unregistered region inherits the
60-minute default. Board summaries are deliberately tiny because that region flushes `allEntries` on
every write, so a short TTL bounds how long a stale per-user board list can survive between flushes.
Everything reachable from a cached value must be `Serializable` — note that several response records
(`AuthResponse`, `NotificationDTO`, `UserDTO`, `RoleDTO`) are not, which is fine only as long as they
stay out of cached payloads. `BoardCacheEvictionTest` and `RedisCacheSerializationTest` are the real
guards, since caching is disabled in the default test profile.

**WebSocket fan-out does not come from the controller.** `WebSocketController` only acknowledges
subscriptions — board state is deliberately never broadcast from there, because echoing a
client-supplied move would let any member fabricate updates for everyone. Clients mutate over REST,
and `service/event/BoardEventListener` pushes to subscribers via `SimpMessagingTemplate` on
`@TransactionalEventListener` (AFTER_COMMIT), so nothing is broadcast that didn't commit. SUBSCRIBE
authorization happens in `WebSocketConfig`'s channel interceptor, since SUBSCRIBE frames never reach
the controller's `@MessageMapping` methods.

**RabbitMQ topology**: two `DirectExchange`s (`taskboard.card.events`, `taskboard.board.events`) fan
out to `taskboard.notifications` and `taskboard.analytics`, with a dead-letter exchange
(`taskboard.dlx` → `taskboard.dlq`). Exchange, queue and routing-key names live under
`taskboard.rabbitmq.*` in `application.yml` and are read by both `EventPublisher` and
`RabbitMQConfig`, so the two cannot drift apart.

**Security**: stateless JWT. Public: `/api/v1/auth/**`, `/ws/**`, `/actuator/health`.
Admin-only: `/api/v1/admin/**`, `/actuator/**`. Everything else authenticated.
`@EnableMethodSecurity` is on; per-resource rules are `@PreAuthorize("@authorizationService.canAccessBoard(#id)")`
and friends — `AuthorizationService` is the single place ownership and permission logic belongs.
Requests are rate limited by `RateLimitingFilter` (bucket4j, Redis-backed) keyed on `getRemoteAddr()`,
which is why `server.forward-headers-strategy: framework` is set.

**Migrations**: Flyway, `classpath:db/migration`, currently `V1__` … `V16__` — next is `V17__`.
`db/dev-migration` is a separate dev-only location (sample data, seeded users). A migration that is
already committed is immutable: fix it forward with a new version, never by editing it. Keep the JPA
entity and the migration in sync.

---

## Frontend architecture

```
src/
  api/          Axios instance + interceptors; one module per resource
  services/     websocket.ts — STOMP/SockJS client wrapper
  store/        authStore, boardStore, notificationStore (Zustand)
  components/   Feature folders: auth, boards, cards, lists, labels,
                analytics, admin, notifications, layout, common
  types/        Centralized TypeScript types
```

All HTTP goes through the single Axios instance in `api/axios.ts` (base URL `/api/v1`). JWTs live in
`localStorage` (`accessToken` / `refreshToken`); the interceptor attaches the token, performs silent
refresh, and redirects to `/login` when refresh fails. WebSocket subscriptions are keyed by
`boardId`; the inbound message `switch` is `handleWebSocketMessage` in
`components/boards/BoardView.tsx` — `boardStore` holds no message handling.

---

## Claude Code setup in this repo

- `.claude/agents/` — four subagents for parallel work: `backend`, `frontend`, `qa`, `code-review`
  (the last is read-only and reports findings rather than editing).
- `.claude/skills/` — `taskboard-endpoint`, `taskboard-migration`, `taskboard-domain-event`,
  `taskboard-caching`.
- `.claude/hooks/` — a Stop hook that refuses to finish while tests, lint, or the build are red, and
  a PreToolUse hook that blocks edits to an already-applied Flyway migration. Both are bash; the
  Stop hook needs a JDK 25 and notes when Testcontainers tests were skipped for want of Docker.

---

## Working agreements

- Verify library APIs against the real jar sources before writing against them. This stack is
  bleeding-edge (Spring Boot 4, Java 25) and plausible-looking signatures are frequently wrong.
- Don't finish with failing tests, and don't make lint pass by weakening rules or disabling checks.
- `backend/src/main/resources/openapi.yaml` describes the REST contract; keep it in step with the
  controllers when endpoints or response shapes change. It is written by hand on purpose — it
  records what no generator can infer (which endpoints reach 409/503, why an unknown board gives
  403 but an unknown list gives 404, that a card position is clamped rather than rejected).
  `contract/OpenApiContractTest` guards it: springdoc is on the **test** classpath only, builds a
  document from the live controllers, and diffs the operation set and per-operation parameters
  against the committed file. Status codes and prose are out of scope there, since that is the
  curated part. Add an endpoint without documenting it and that test fails.
