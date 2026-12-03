CREATE TABLE public.event_records (
    event_id UUID NOT NULL REFERENCES public.events (id) ON DELETE CASCADE,
    kind TEXT NOT NULL,
    id UUID NOT NULL,
    body TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (event_id, kind, id)
);

CREATE UNIQUE INDEX uq_expense_submission ON public.event_records (id) WHERE kind = 'expense';

CREATE TABLE public.document_chunks (
    event_id UUID NOT NULL REFERENCES public.events (id) ON DELETE CASCADE,
    document_id UUID NOT NULL,
    part INTEGER NOT NULL CHECK (part >= 0),
    bytes BYTEA NOT NULL CHECK (octet_length(bytes) BETWEEN 1 AND 262144),
    PRIMARY KEY (event_id, document_id, part)
);

CREATE TABLE public.feed_outbox (
    id UUID PRIMARY KEY,
    event_id UUID NOT NULL REFERENCES public.events (id) ON DELETE CASCADE,
    body TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

CREATE INDEX idx_feed_outbox_created_at ON public.feed_outbox (created_at, id);
