---
name: taskboard-domain-event
description: Add or change a domain event in the TaskBoardApp backend — the sealed DomainEvent hierarchy and DomainEventKind, the in-process *AppEvent listeners, the transactional-outbox path (OutboxRecorder → OutboxRelay → EventPublisher), consumer idempotency via ConsumedEventGuard, the taskboard.rabbitmq.* exchange/queue/routing-key wiring, the dead-letter path, and the WebSocket broadcast. Use this whenever work involves events, messaging, RabbitMQ, the outbox, a consumer, or real-time updates in this repo — including requests phrased as "notify when X happens", "publish an event for Y", "the frontend should update live when Z", "add a listener", or "why didn't the analytics counter move" — and use it when reviewing such a change, because a new event type that is not wired into every consumer, routing key and binding fails in ways the compiler catches only partly.
---

# Adding a domain event

## Two different kinds of event, and why

The codebase deliberately separates them. Confusing the two is the usual source of bugs here.

**In-process application events** — `service/event/*AppEvent`, published with
`ApplicationEventPublisher` inside the service transaction. These drive effects local to this JVM:
the WebSocket broadcast, and database side effects.

**Integration events** — `model/event/*Event`, implementing the sealed `DomainEvent`. These go on
the RabbitMQ bus for other consumers. They never get published directly; they are *recorded* in the
outbox table inside the originating transaction and relayed afterwards.

The bridge between them is `service/event/IntegrationEventSource`:

```java
public interface IntegrationEventSource {
    /** The integration event to publish on the bus. */
    DomainEvent toDomainEvent();
}
```

An `*AppEvent` that must also reach the bus implements it — see `CardMovedAppEvent`, which builds a
`CardMovedEvent` and stamps the timestamp. One that only drives a WebSocket push deliberately does
not: `CardUpdatedAppEvent` and `CardDeletedAppEvent` have no bus counterpart, so there is no event
type, no routing key, and no consumer to keep in step.

**Decide this first.** If the change only needs connected browsers to refresh, add an `*AppEvent`
and stop — you do not need a `DomainEvent`, a routing key, a binding, or a consumer branch.

## The sealed hierarchy

`model/event/DomainEvent.java`:

```java
public sealed interface DomainEvent extends Serializable
        permits BoardCreatedEvent, CardCreatedEvent, CardMovedEvent, CommentAddedEvent {

    Long boardId();
    LocalDateTime timestamp();
}
```

Sealed on purpose. Consumers dispatch with an exhaustive `switch` over the permitted subtypes, so
adding a subtype turns every consumer that has not been taught about it into a **compile error**
instead of a warning logged at 3am. That guarantee only holds if you let it: do not add a
`default ->` branch to a consumer switch to make the build go green. If a consumer genuinely does
not care about an event, write the explicit case and say so — `AnalyticsConsumer` does exactly that:

```java
case CommentAddedEvent e -> log.debug("Ignoring comment event {} in analytics", e.commentId());
```

`DomainEventKind` carries the stable name written to outbox rows and message headers, instead of a
fully-qualified class name, so renaming or moving an event class does not strand in-flight
messages. Its `of(DomainEvent)` is another exhaustive switch, so a permitted subtype that is not
registered there is also a compile error.

### Steps for a new integration event

1. `model/event/XxxEvent.java` — a `@Builder` record implementing `DomainEvent`, with `boardId()`
   and `timestamp()` components. Match `CardMovedEvent`'s shape: flat scalar fields, including the
   human-readable names (`fromListName`, `movedByUsername`), because a consumer composing a
   notification must not have to query the database for them.
2. Add it to the `permits` clause of `DomainEvent`.
3. Add a constant to `DomainEventKind` and a case to `DomainEventKind.of` — the compiler will
   demand this.
4. Add `routing-key.xxx` under `taskboard.rabbitmq` in `application.yml`.
5. Register the destination in `EventPublisher`'s constructor and add the `@Value` parameter.
6. Add the `Binding` bean(s) in `RabbitMQConfig` for every queue that should receive it.
7. Handle it in `NotificationConsumer` and `AnalyticsConsumer` — the compiler will demand this too.
8. Give the `*AppEvent` that produces it a `toDomainEvent()` by implementing `IntegrationEventSource`.

## Configuration is shared, so it cannot drift

Exchange, queue and routing-key names are read from `taskboard.rabbitmq.*` in `application.yml` by
**both** `EventPublisher` (when publishing) and `RabbitMQConfig` (when declaring bindings). That is
load-bearing: hardcoding a key on either side means publishing to a key nothing is bound to, and
`EventPublisher` then rejects the event as unroutable. Change the property, not the Java.

```yaml
taskboard:
  rabbitmq:
    exchange:
      card-events: taskboard.card.events
      board-events: taskboard.board.events
      dead-letter: taskboard.dlx
    queue:
      notifications: taskboard.notifications
      analytics: taskboard.analytics
      dead-letter: taskboard.dlq
    routing-key:
      card-moved: card.moved
      card-created: card.created
      board-created: board.created
      comment-added: comment.added
      dead-letter: dlq
```

Topology: two `DirectExchange`es fan out to `taskboard.notifications` and `taskboard.analytics`,
both declared with `x-dead-letter-exchange: taskboard.dlx` → `taskboard.dlq`. Not every event goes
to both queues — comments bind to notifications only, because they are not an analytics workflow
metric. Decide the bindings deliberately rather than copying all four.

## The outbox path

```
service method (@Transactional)
  └─ eventPublisher.publishEvent(XxxAppEvent)          Spring, in-transaction
       ├─ OutboxRecorder        @TransactionalEventListener(BEFORE_COMMIT)  → INSERT outbox_events
       ├─ BoardEventListener    @TransactionalEventListener (AFTER_COMMIT)  → STOMP broadcast
       └─ NotificationEventListener  AFTER_COMMIT + REQUIRES_NEW            → DB side effects
                    ⋮
       OutboxRelay  @Scheduled(PT1S)  claims rows FOR UPDATE SKIP LOCKED
         └─ EventPublisher.publish(event, outboxRowId)  → RabbitMQ, awaits publisher confirm
              └─ NotificationConsumer / AnalyticsConsumer  @RabbitListener
                   └─ ConsumedEventGuard.claim(consumer, messageId)
```

`OutboxRecorder` listens in **`BEFORE_COMMIT`** so the outbox row commits atomically with the
business change it describes. This replaced publishing straight to RabbitMQ in `AFTER_COMMIT`,
where a broker outage dropped the event with nothing left to retry from. If serialization or the
insert fails the exception propagates and the business transaction rolls back — a change whose
event cannot be recorded would leave consumers permanently out of step.

`OutboxRelay` sweeps pending rows every second, claiming them with `FOR UPDATE SKIP LOCKED` so
multiple instances do not double-publish. A row that fails keeps `published_at` null and is retried
with its attempt count recorded; after `taskboard.outbox.max-attempts` (10) it is **parked** by
setting `failed_at`, which drops it out of the pending query — a payload that can never deserialize
would otherwise be retried every second forever. Nothing retries a parked row; `purgeDelivered`
logs an ERROR naming the count so a human notices.

`EventPublisher.publish` waits for the broker's **publisher confirm** before returning, and treats
an acked-but-returned (unroutable) message as a failure. `convertAndSend` alone only hands the
message to the client library, so it succeeds even when the broker never accepts it — and the relay
needs a real answer before it marks a row delivered. Failures propagate rather than being logged
and swallowed; that is what made lost events invisible before.

## Delivery is at-least-once — make the consumer idempotent

A crash between the broker accepting a message and the row being marked republishes it, and
Rabbit's own retry can repeat it too. The `eventId` stamped on the message is the **outbox row id**,
not a fresh UUID per attempt — a republished row has to look like the same event to consumers, or
deduplication is defeated.

Every consumer claims the event before doing anything that is not idempotent:

```java
private static final String CONSUMER_NAME = "notifications";

@RabbitListener(queues = "${taskboard.rabbitmq.queue.notifications:taskboard.notifications}")
public void handleEvent(Message message) {
    Object payload = messageConverter.fromMessage(message);
    if (!(payload instanceof DomainEvent event)) { /* log and return */ }

    // Notifications are rows, not counters: without this, a redelivery gives the recipient the
    // same notification twice.
    if (!consumedEventGuard.claim(CONSUMER_NAME, message.getMessageProperties().getMessageId())) {
        return;
    }

    switch (event) {
        case CardMovedEvent e -> handleCardMoved(e);
        /* ... every permitted subtype ... */
    }
}
```

`ConsumedEventGuard.claim` inserts into `consumed_events` in `REQUIRES_NEW`, so winning the claim
does not depend on what the caller does next. Know the trade-off it makes: a consumer that wins the
claim and then fails will **not** retry, because the event is already recorded as handled. That is
right for notifications and Redis `INCR` counters, where a duplicate is worse than a miss. Work
that must not be dropped belongs in the outbox instead, not behind this guard.

`CONSUMER_NAME` is the claim namespace — changing the string replays every retained event once.

A message with no id is handled without deduplication rather than dropped. Dead-lettered messages
are not recovered; `DeadLetterConsumer` logs the ids so the original event can be found, keeping
card titles and descriptions out of the ERROR line that ships to log aggregation.

## The WebSocket broadcast

Real-time fan-out is **not** done from `WebSocketController`. It happens in
`service/event/BoardEventListener`, which uses `SimpMessagingTemplate` and
`@TransactionalEventListener` (defaulting to `AFTER_COMMIT`, so nothing is broadcast for a change
that rolled back):

```java
@TransactionalEventListener
public void onCardMoved(CardMovedAppEvent event) {
    sendBoardUpdate(event.boardId(), "CARD_MOVED", Map.of(
            "card", event.cardDTO(),
            "fromListId", event.fromListId(),
            "toListId", event.toListId()));
}
```

Destinations: `/topic/board/{boardId}`, `/topic/card/{cardId}`,
`/topic/notifications/{userId}`. Each message is `{type, data, timestamp}`.
`frontend/src/services/websocket.ts` is the STOMP wrapper (`subscribeToBoard`,
`subscribeToCard`, keyed by id); the `type` switch itself is in
`handleWebSocketMessage` in `frontend/src/components/boards/BoardView.tsx`, so a new broadcast type
means a new case there too.

`WebSocketController` handles only inbound STOMP frames, and deliberately never mutates or
broadcasts board state — a handler that echoed client-supplied moves back to the board topic would
let any member fabricate updates for everyone else. Clients mutate over REST; the server broadcasts
the committed result. SUBSCRIBE authorization happens in the inbound channel interceptor in
`WebSocketConfig`, not in the controller, because SUBSCRIBE frames never reach `@MessageMapping`
methods.

Note that `BoardEventListener` carries the `*AppEvent`'s `cardDTO` straight to subscribers — which
is why those app events carry a fully-built DTO, assembled inside the transaction where the lazy
associations were still reachable.

## Testing

Under the `test` profile the Rabbit listener container is stopped
(`rabbitmq.listener.simple.auto-startup: false`) and the outbox poll interval is stretched to
`PT1H`, so the relay does not hammer H2 and a dead broker during every `@SpringBootTest`. Tests
that exercise the relay drive it directly — see `OutboxDeliveryIntegrationTest`, which extends
`support/PostgresIntegrationTest` because the relay's `FOR UPDATE SKIP LOCKED` query and the
partial outbox index are Postgres-only and do not exist on H2.

```bash
cd backend
./mvnw test -Dtest=OutboxDeliveryIntegrationTest    # needs Docker; silently skips without it
```
