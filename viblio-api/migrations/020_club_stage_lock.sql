-- Explicit admin lock flag on club discussion stages (additive & repeatable).
BEGIN;

ALTER TABLE public.viblio_club_stages
    ADD COLUMN IF NOT EXISTS is_locked boolean NOT NULL DEFAULT false;

COMMIT;
