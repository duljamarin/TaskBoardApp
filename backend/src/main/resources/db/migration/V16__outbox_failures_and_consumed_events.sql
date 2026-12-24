-- Two gaps in event delivery.
--
-- 1. A poison outbox row — one whose payload no longer deserializes — was retried every second
--    forever, logging an error each sweep and occupying a slot in every batch. It now gets parked
--    once `attempts` passes the configured cap.
--
-- 2. Delivery is at-least-once by design (the relay can republish a row if it crashes between the
--    broker accepting the message and the row being marked). Nothing deduplicated on the consumer
--    side, so a replay inserted a second notification row and double-counted analytics, because
--    Redis INCR is not idempotent. `consumed_events` gives each consumer a claim it must win
--    before handling an event.

ALTER TABLE outbox_events
    ADD COLUMN IF NOT EXISTS failed_at TIMESTAMP WITH TIME ZONE;

-- The relay's pending query must skip parked rows as well as delivered ones, so the partial index
-- it walks is rebuilt over the same predicate.
DROP INDEX IF EXISTS idx_outbox_pending;

CREATE INDEX idx_outbox_pending
    ON outbox_events (created_at)
    WHERE published_at IS NULL AND failed_at IS NULL;

CREATE TABLE consumed_events (
    consumer    VARCHAR(100) NOT NULL,
    event_id    VARCHAR(100) NOT NULL,
    consumed_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    PRIMARY KEY (consumer, event_id)
);

-- Lets the retention sweep drop old claims without scanning the whole table.
CREATE INDEX idx_consumed_events_consumed_at ON consumed_events (consumed_at);
