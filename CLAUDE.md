# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

Full-stack Kanban task management app: Spring Boot 4 backend (Java 25) + React 19 / TypeScript frontend. Real-time updates via WebSocket (STOMP), Redis caching, RabbitMQ event bus, PostgreSQL database.

---

## Commands

### Backend (`/backend`)

```bash
# Start infrastructure (PostgreSQL, Redis, RabbitMQ)
docker-compose up -d

# Run application
./mvnw spring-boot:run          # Linux/Mac
mvnw.cmd spring-boot:run        # Windows

# Run all tests
./mvnw test

# Run a single test class
./mvnw test -Dtest=BoardServiceTest

# Build
./mvnw clean package
```

Tests use H2 in-memory DB with the `test` Spring profile (`application-test.yml`). Redis and RabbitMQ are disabled in tests; Spring caching is set to `none`.

### Frontend (`/frontend`)

```bash
npm install
npm run dev         # Dev server on http://localhost:5173
npm run build       # TypeScript compile + Vite build
npm run lint        # ESLint (max-warnings 0)
npm run preview     # Preview production build
```

---

## Architecture

### Backend layers

```
controller/     REST endpoints — thin, delegates to service
service/        Business logic; owns caching (@Cacheable / @CacheEvict)
repository/     Spring Data JPA interfaces
model/
  entity/       JPA entities (Serializable for Redis) — mutable classes, as JPA requires
  dto/
    request/    Inbound request records (validated with Jakarta Validation)
    response/   Outbound response records (Serializable for Redis)
  mapper/       Static final entity -> response-DTO mappers
  event/        RabbitMQ event payloads; sealed `DomainEvent` hierarchy
security/       JWT filter, UserDetailsService, AuthorizationService
config/         SecurityConfig, RedisConfig, RabbitMQConfig, WebSocketConfig
messaging/
  producer/     EventPublisher — sends card/board events to RabbitMQ
  consumer/     AnalyticsConsumer, NotificationConsumer
exception/      Global exception handling
```

**Cache TTLs** (Spring Cache / Redis): boards 30 min, cards 15 min, lists 20 min.

**RabbitMQ topology**: two `DirectExchange`s (`taskboard.card.events`, `taskboard.board.events`) fan out to `taskboard.notifications` and `taskboard.analytics` queues, with a dead-letter exchange (`taskboard.dlx` → `taskboard.dlq`).

**WebSocket**: STOMP over SockJS at `/ws`. Clients subscribe per-board; the backend broadcasts via `WebSocketController` after mutations.

**Security**: stateless JWT. Public routes: `/api/v1/auth/**`, `/ws/**`, `/actuator/health`. Admin-only: `/api/v1/admin/**`, `/actuator/**`. Method-level security is enabled (`@EnableMethodSecurity`). `AuthorizationService` is the central helper for ownership/permission checks.

**Database migrations**: Flyway, `classpath:db/migration`, `V1__` through `V8__`. Add new migrations as `V9__...sql`, etc.

### Frontend layers

```
src/
  api/          Axios instance + interceptors (JWT attach, token refresh, logout on 401)
  services/     websocket.ts — STOMP client wrapper
  store/        authStore.ts, boardStore.ts (Zustand)
  components/   Feature folders: auth, boards, cards, lists, labels, analytics, admin, layout, common
  types/        Centralized TypeScript type definitions
```

All API calls go through the single Axios instance in `api/axios.ts`. Base URL is `/api/v1` (proxied by Vite in dev). JWTs are stored in `localStorage` (`accessToken` / `refreshToken`); the interceptor handles silent refresh and redirects to `/login` on failure.

WebSocket connects to `http://localhost:8080/ws` (hardcoded in `services/websocket.ts`). Subscriptions are keyed by `boardId`; the `boardStore` wires up callbacks.

---

## Key conventions

- **DTOs and events are records.** Entities stay as Lombok classes (JPA needs mutability). Records
  carrying more than a handful of components keep a Lombok `@Builder`; defaults and null-collection
  normalisation go in the compact canonical constructor, which both the builder and Jackson route
  through.
- **Mapping is hand-written**, one `final` class with static methods per aggregate in
  `model/mapper` (no MapStruct despite the dependency being on the IDE's annotation-processor path).
  Services must not declare their own private `toDTO` — add it to the mapper.
- `model/event` is a **sealed** `DomainEvent` hierarchy, so consumers dispatch with an exhaustive
  `switch` and a new event type becomes a compile error in every consumer that ignores it.
  `EventPublisher` takes `DomainEvent`, not `Object`.
- **Lombok** is used heavily (`@Builder`, `@Getter/@Setter`, `@RequiredArgsConstructor`, `@Slf4j`).
- All JPA entities implement `Serializable` (required for Redis serialization).
- Spring profile `test` activates `application-test.yml` which swaps to H2 and disables external dependencies.
- Frontend Vite proxy is configured in `vite.config.ts` to forward `/api` and `/ws` to `localhost:8080`.