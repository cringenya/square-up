CREATE TABLE public.events (
    id UUID NOT NULL,
    name TEXT NOT NULL,
    CONSTRAINT pk_events PRIMARY KEY (id),
    CONSTRAINT ck_events_name CHECK (btrim(name) <> '')
);

CREATE TABLE public.event_participants (
    event_id UUID NOT NULL,
    participant_id UUID NOT NULL,
    active BOOLEAN NOT NULL,
    CONSTRAINT pk_event_participants PRIMARY KEY (event_id, participant_id),
    CONSTRAINT fk_event_participants_event FOREIGN KEY (event_id)
        REFERENCES public.events (id) ON DELETE RESTRICT,
    CONSTRAINT fk_event_participants_participant FOREIGN KEY (participant_id)
        REFERENCES public.participants (id) ON DELETE RESTRICT
);

CREATE INDEX idx_event_participants_participant_id ON public.event_participants (participant_id);
