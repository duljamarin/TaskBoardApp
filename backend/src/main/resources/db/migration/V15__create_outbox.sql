-- Transactional outbox: integration events are written in the same transaction as the business
-- change that produced them, then relayed to RabbitMQ by a background sweep. Publishing directly
-- after commit lost the event whenever the broker was briefly unreachable.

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
