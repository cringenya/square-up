CREATE TABLE public.participants (
    id UUID NOT NULL,
    first_name TEXT NOT NULL,
    last_name TEXT NOT NULL,
    CONSTRAINT pk_participants PRIMARY KEY (id),
    CONSTRAINT ck_participants_first_name CHECK (btrim(first_name) <> ''),
    CONSTRAINT ck_participants_last_name CHECK (btrim(last_name) <> '')
);

CREATE TABLE public.users (
    id UUID NOT NULL,
    participant_id UUID NOT NULL,
    email TEXT NOT NULL,
    login TEXT COLLATE "C" NOT NULL,
    password_hash TEXT NOT NULL,
    role TEXT NOT NULL,
    CONSTRAINT pk_users PRIMARY KEY (id),
    CONSTRAINT uq_users_participant_id UNIQUE (participant_id),
    CONSTRAINT uq_users_login UNIQUE (login),
    CONSTRAINT fk_users_participant FOREIGN KEY (participant_id)
        REFERENCES public.participants (id) ON DELETE RESTRICT,
    CONSTRAINT ck_users_email CHECK (btrim(email) <> ''),
    CONSTRAINT ck_users_login CHECK (btrim(login) <> ''),
    CONSTRAINT ck_users_password_hash CHECK (btrim(password_hash) <> ''),
    CONSTRAINT ck_users_role CHECK (role IN ('USER', 'ADMIN'))
);

