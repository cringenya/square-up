CREATE TABLE public.expenses (
    id UUID NOT NULL,
    event_id UUID NOT NULL,
    name TEXT NOT NULL,
    amount_kopecks BIGINT NOT NULL,
    payer_id UUID NOT NULL,
    author_id UUID NOT NULL,
    CONSTRAINT pk_expenses PRIMARY KEY (id),
    CONSTRAINT fk_expenses_event FOREIGN KEY (event_id)
        REFERENCES public.events (id) ON DELETE RESTRICT,
    CONSTRAINT fk_expenses_payer FOREIGN KEY (payer_id)
        REFERENCES public.participants (id) ON DELETE RESTRICT,
    CONSTRAINT fk_expenses_author FOREIGN KEY (author_id)
        REFERENCES public.participants (id) ON DELETE RESTRICT,
    CONSTRAINT ck_expenses_name CHECK (btrim(name) <> ''),
    CONSTRAINT ck_expenses_amount CHECK (amount_kopecks BETWEEN 1 AND 4294967295)
);

CREATE TABLE public.expense_shares (
    expense_id UUID NOT NULL,
    participant_id UUID NOT NULL,
    amount_kopecks BIGINT NOT NULL,
    CONSTRAINT pk_expense_shares PRIMARY KEY (expense_id, participant_id),
    CONSTRAINT fk_expense_shares_expense FOREIGN KEY (expense_id)
        REFERENCES public.expenses (id) ON DELETE RESTRICT,
    CONSTRAINT fk_expense_shares_participant FOREIGN KEY (participant_id)
        REFERENCES public.participants (id) ON DELETE RESTRICT,
    CONSTRAINT ck_expense_shares_amount CHECK (amount_kopecks BETWEEN 0 AND 4294967295)
);

CREATE INDEX idx_expenses_event_id ON public.expenses (event_id);
CREATE INDEX idx_expenses_payer_id ON public.expenses (payer_id);
CREATE INDEX idx_expenses_author_id ON public.expenses (author_id);
CREATE INDEX idx_expense_shares_participant_id ON public.expense_shares (participant_id);
