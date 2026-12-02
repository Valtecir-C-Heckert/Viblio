-- Profile avatar hash on users and expanded 16-emoji reactions on club discussion messages (additive & repeatable).
BEGIN;

ALTER TABLE public.viblio_users
    ADD COLUMN IF NOT EXISTS avatar_hash varchar(64);

DO $$
DECLARE
    c_name text;
BEGIN
    SELECT conname INTO c_name
    FROM pg_constraint
    WHERE conrelid = 'public.viblio_club_message_reactions'::regclass
      AND contype = 'c'
      AND pg_get_constraintdef(oid) LIKE '%reaction%';
    IF c_name IS NOT NULL THEN
        EXECUTE format('ALTER TABLE public.viblio_club_message_reactions DROP CONSTRAINT %I', c_name);
    END IF;
    ALTER TABLE public.viblio_club_message_reactions
        ADD CONSTRAINT viblio_club_message_reactions_reaction_check
        CHECK (reaction IN (
            'heart', 'clap', 'fire', 'book',
            'laugh', 'wow', 'cry', 'think',
            'mindblown', 'broken', 'love', 'angry',
            'skull', 'eyes', 'star', 'hundred'
        ));
END $$;

COMMIT;
