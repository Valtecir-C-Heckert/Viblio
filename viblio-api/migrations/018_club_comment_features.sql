-- Spoiler flag and reactions on club discussion messages (additive & repeatable).
BEGIN;

ALTER TABLE public.viblio_club_messages
    ADD COLUMN IF NOT EXISTS has_spoiler boolean NOT NULL DEFAULT false;

CREATE TABLE IF NOT EXISTS public.viblio_club_message_reactions (
    message_id bigint NOT NULL REFERENCES public.viblio_club_messages(id) ON DELETE CASCADE,
    user_id uuid NOT NULL REFERENCES public.viblio_users(id) ON DELETE CASCADE,
    reaction varchar(16) NOT NULL CHECK (reaction IN ('clap', 'fire', 'heart', 'book')),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (message_id, user_id)
);

CREATE INDEX IF NOT EXISTS viblio_club_message_reactions_msg
    ON public.viblio_club_message_reactions(message_id);

COMMIT;
