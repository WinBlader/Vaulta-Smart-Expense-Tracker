-- ==============================================================================
-- VAULTA - COMPLETE SUPABASE SETUP & RLS SCHEMA (v1.5.21)
-- Covers: profiles, contact lookup/name resolution/search RPCs, transactions,
-- credit_owe, shared_splits, updated_at triggers, money_recaps, and account deletion.
-- Run this idempotent script in Supabase SQL Editor.
-- ==============================================================================

-- Ensure all required public.profiles columns exist cleanly
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='profiles' AND column_name='username') THEN
        ALTER TABLE public.profiles ADD COLUMN username TEXT;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='profiles' AND column_name='display_name') THEN
        ALTER TABLE public.profiles ADD COLUMN display_name TEXT;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='profiles' AND column_name='full_name') THEN
        ALTER TABLE public.profiles ADD COLUMN full_name TEXT;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='profiles' AND column_name='email') THEN
        ALTER TABLE public.profiles ADD COLUMN email TEXT;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='profiles' AND column_name='phone_number') THEN
        ALTER TABLE public.profiles ADD COLUMN phone_number TEXT;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='profiles' AND column_name='avatar_url') THEN
        ALTER TABLE public.profiles ADD COLUMN avatar_url TEXT;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='profiles' AND column_name='currency_code') THEN
        ALTER TABLE public.profiles ADD COLUMN currency_code TEXT DEFAULT 'INR';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='profiles' AND column_name='monthly_budget') THEN
        ALTER TABLE public.profiles ADD COLUMN monthly_budget NUMERIC(14, 2) DEFAULT 0.00;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='profiles' AND column_name='initial_balance') THEN
        ALTER TABLE public.profiles ADD COLUMN initial_balance NUMERIC(14, 2) DEFAULT 0.00;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='profiles' AND column_name='current_balance') THEN
        ALTER TABLE public.profiles ADD COLUMN current_balance NUMERIC(14, 2) DEFAULT 0.00;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='profiles' AND column_name='is_searchable') THEN
        ALTER TABLE public.profiles ADD COLUMN is_searchable BOOLEAN DEFAULT TRUE;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema='public' AND table_name='profiles' AND column_name='privacy_policy_accepted') THEN
        ALTER TABLE public.profiles ADD COLUMN privacy_policy_accepted BOOLEAN DEFAULT FALSE;
    END IF;
END $$;

-- 0. Helper: Normalized email / phone contact match against current authenticated user
CREATE OR REPLACE FUNCTION public.vaulta_contact_matches_current_user(contact_val TEXT)
RETURNS BOOLEAN
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    clean_contact TEXT := LOWER(TRIM(COALESCE(contact_val, '')));
    contact_digits TEXT := REGEXP_REPLACE(COALESCE(contact_val, ''), '\D', '', 'g');
    contact_last10 TEXT;
    my_email TEXT;
    my_phone_digits TEXT;
    my_phone_last10 TEXT;
BEGIN
    IF auth.uid() IS NULL OR clean_contact = '' THEN
        RETURN FALSE;
    END IF;

    SELECT
        LOWER(TRIM(COALESCE(NULLIF(p.email, ''), u.email, auth.jwt()->>'email', ''))),
        REGEXP_REPLACE(
            COALESCE(
                NULLIF(NULLIF(p.phone_number, ''), 'EMPTY'),
                NULLIF(u.phone, ''),
                NULLIF(u.raw_user_meta_data->>'phone_number', ''),
                ''
            ),
            '\D', '', 'g'
        )
    INTO my_email, my_phone_digits
    FROM auth.users u
    LEFT JOIN public.profiles p ON p.id = u.id
    WHERE u.id = auth.uid();

    IF my_email IS NULL THEN
        my_email := LOWER(TRIM(COALESCE(auth.jwt()->>'email', '')));
    END IF;
    IF my_phone_digits IS NULL THEN
        my_phone_digits := '';
    END IF;
    IF my_phone_digits = '' AND my_email LIKE '%@vaulta.app' THEN
        my_phone_digits := REGEXP_REPLACE(SPLIT_PART(my_email, '@', 1), '\D', '', 'g');
    END IF;

    IF clean_contact LIKE '%@%' AND my_email <> '' AND clean_contact = my_email THEN
        RETURN TRUE;
    END IF;

    IF contact_digits <> '' AND my_phone_digits <> '' THEN
        IF contact_digits = my_phone_digits THEN
            RETURN TRUE;
        END IF;
        IF LENGTH(contact_digits) >= 10 AND LENGTH(my_phone_digits) >= 10 THEN
            contact_last10 := RIGHT(contact_digits, 10);
            my_phone_last10 := RIGHT(my_phone_digits, 10);
            IF contact_last10 = my_phone_last10 THEN
                RETURN TRUE;
            END IF;
        END IF;
    END IF;

    RETURN FALSE;
END;
$$;

-- 1. public.credit_owe + Two-Way Contact-Resilient RLS Policies
CREATE TABLE IF NOT EXISTS public.credit_owe (
    id TEXT PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    counterparty_id UUID REFERENCES auth.users(id) ON DELETE SET NULL,
    person_name TEXT NOT NULL,
    counterparty_contact TEXT,
    amount DOUBLE PRECISION NOT NULL,
    type TEXT NOT NULL,
    note TEXT,
    date BIGINT NOT NULL,
    is_settled BOOLEAN NOT NULL DEFAULT FALSE,
    settled_at BIGINT
);

ALTER TABLE public.credit_owe ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS "Users can view involved credit_owe" ON public.credit_owe;
CREATE POLICY "Users can view involved credit_owe"
    ON public.credit_owe FOR SELECT
    USING (
        auth.uid() = user_id
        OR auth.uid() = counterparty_id
        OR public.vaulta_contact_matches_current_user(counterparty_contact)
    );

DROP POLICY IF EXISTS "Users can insert their own credit_owe" ON public.credit_owe;
CREATE POLICY "Users can insert their own credit_owe"
    ON public.credit_owe FOR INSERT
    WITH CHECK (auth.uid() = user_id);

DROP POLICY IF EXISTS "Users can update involved credit_owe" ON public.credit_owe;
CREATE POLICY "Users can update involved credit_owe"
    ON public.credit_owe FOR UPDATE
    USING (
        auth.uid() = user_id
        OR auth.uid() = counterparty_id
        OR (counterparty_id IS NULL AND public.vaulta_contact_matches_current_user(counterparty_contact))
    )
    WITH CHECK (auth.uid() = user_id OR auth.uid() = counterparty_id);

DROP POLICY IF EXISTS "Users can delete involved credit_owe" ON public.credit_owe;
CREATE POLICY "Users can delete involved credit_owe"
    ON public.credit_owe FOR DELETE
    USING (auth.uid() = user_id OR auth.uid() = counterparty_id);

CREATE INDEX IF NOT EXISTS idx_credit_owe_user_id ON public.credit_owe(user_id);
CREATE INDEX IF NOT EXISTS idx_credit_owe_counterparty_id ON public.credit_owe(counterparty_id);

-- 2. public.shared_splits + Two-Way RLS Policies
CREATE TABLE IF NOT EXISTS public.shared_splits (
    id TEXT PRIMARY KEY,
    group_id TEXT NOT NULL,
    title TEXT NOT NULL,
    total_amount DOUBLE PRECISION NOT NULL,
    split_amount DOUBLE PRECISION NOT NULL,
    creator_id UUID NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    counterparty_id UUID REFERENCES auth.users(id) ON DELETE SET NULL,
    participant_name TEXT NOT NULL,
    counterparty_contact TEXT,
    note TEXT,
    date BIGINT NOT NULL,
    is_settled BOOLEAN NOT NULL DEFAULT FALSE,
    settled_at BIGINT
);

ALTER TABLE public.shared_splits ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS "Users can view involved shared_splits" ON public.shared_splits;
CREATE POLICY "Users can view involved shared_splits"
    ON public.shared_splits FOR SELECT
    USING (
        auth.uid() = creator_id
        OR auth.uid() = counterparty_id
        OR public.vaulta_contact_matches_current_user(counterparty_contact)
    );

DROP POLICY IF EXISTS "Creators can insert shared_splits" ON public.shared_splits;
CREATE POLICY "Creators can insert shared_splits"
    ON public.shared_splits FOR INSERT
    WITH CHECK (auth.uid() = creator_id);

DROP POLICY IF EXISTS "Users can update involved shared_splits" ON public.shared_splits;
CREATE POLICY "Users can update involved shared_splits"
    ON public.shared_splits FOR UPDATE
    USING (
        auth.uid() = creator_id
        OR auth.uid() = counterparty_id
        OR (counterparty_id IS NULL AND public.vaulta_contact_matches_current_user(counterparty_contact))
    )
    WITH CHECK (auth.uid() = creator_id OR auth.uid() = counterparty_id);

DROP POLICY IF EXISTS "Users can delete involved shared_splits" ON public.shared_splits;
CREATE POLICY "Users can delete involved shared_splits"
    ON public.shared_splits FOR DELETE
    USING (auth.uid() = creator_id OR auth.uid() = counterparty_id);

CREATE INDEX IF NOT EXISTS idx_shared_splits_creator_id ON public.shared_splits(creator_id);
CREATE INDEX IF NOT EXISTS idx_shared_splits_counterparty_id ON public.shared_splits(counterparty_id);

-- 3. public.money_recaps + RLS Policies (Monthly & Yearly Vaulta Money Recap)
CREATE TABLE IF NOT EXISTS public.money_recaps (
    id TEXT PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    period_type TEXT NOT NULL,
    period_key TEXT NOT NULL,
    total_income DOUBLE PRECISION NOT NULL DEFAULT 0.0,
    total_expense DOUBLE PRECISION NOT NULL DEFAULT 0.0,
    net_saved DOUBLE PRECISION NOT NULL DEFAULT 0.0,
    savings_rate DOUBLE PRECISION NOT NULL DEFAULT 0.0,
    top_category TEXT,
    top_category_amount DOUBLE PRECISION NOT NULL DEFAULT 0.0,
    top_payee TEXT,
    top_payee_count INTEGER NOT NULL DEFAULT 0,
    peak_day_of_week TEXT,
    biggest_expense_title TEXT,
    biggest_expense_amount DOUBLE PRECISION NOT NULL DEFAULT 0.0,
    splits_count INTEGER NOT NULL DEFAULT 0,
    settled_amount DOUBLE PRECISION NOT NULL DEFAULT 0.0,
    persona_title TEXT NOT NULL,
    updated_at BIGINT NOT NULL
);

ALTER TABLE public.money_recaps ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS "Users can view their own money_recaps" ON public.money_recaps;
CREATE POLICY "Users can view their own money_recaps"
    ON public.money_recaps FOR SELECT
    USING (auth.uid() = user_id);

DROP POLICY IF EXISTS "Users can insert their own money_recaps" ON public.money_recaps;
CREATE POLICY "Users can insert their own money_recaps"
    ON public.money_recaps FOR INSERT
    WITH CHECK (auth.uid() = user_id);

DROP POLICY IF EXISTS "Users can update their own money_recaps" ON public.money_recaps;
CREATE POLICY "Users can update their own money_recaps"
    ON public.money_recaps FOR UPDATE
    USING (auth.uid() = user_id)
    WITH CHECK (auth.uid() = user_id);

DROP POLICY IF EXISTS "Users can delete their own money_recaps" ON public.money_recaps;
CREATE POLICY "Users can delete their own money_recaps"
    ON public.money_recaps FOR DELETE
    USING (auth.uid() = user_id);

CREATE INDEX IF NOT EXISTS idx_money_recaps_user_id ON public.money_recaps(user_id);

-- 4. Account Deletion RPC cleanup (includes money_recaps)
CREATE OR REPLACE FUNCTION public.delete_own_account()
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
AS $$
DECLARE
    uid UUID := auth.uid();
BEGIN
    IF uid IS NULL THEN
        RAISE EXCEPTION 'Not authenticated';
    END IF;

    DELETE FROM public.money_recaps WHERE user_id = uid;
    DELETE FROM public.transactions WHERE user_id = uid;
    DELETE FROM public.credit_owe WHERE user_id = uid;
    DELETE FROM public.shared_splits WHERE creator_id = uid;
    DELETE FROM public.profiles WHERE id = uid;
    DELETE FROM auth.users WHERE id = uid;
END;
$$;

-- 5. SECURITY DEFINER RPC: Resolve display names/usernames by user IDs regardless of is_searchable
DROP FUNCTION IF EXISTS public.get_vaulta_user_names(UUID[]);
CREATE OR REPLACE FUNCTION public.get_vaulta_user_names(user_ids UUID[])
RETURNS TABLE (
    id UUID,
    full_name TEXT,
    username TEXT,
    email TEXT,
    phone_number TEXT
)
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
BEGIN
    IF auth.uid() IS NULL OR user_ids IS NULL OR array_length(user_ids, 1) IS NULL THEN
        RETURN;
    END IF;

    RETURN QUERY
    SELECT
        p.id,
        COALESCE(
            NULLIF(NULLIF(TRIM(p.full_name), ''), 'Vaulta User'),
            NULLIF(NULLIF(TRIM(p.display_name), ''), 'Vaulta User'),
            NULLIF(NULLIF(TRIM(p.username), ''), 'Vaulta User'),
            NULLIF(SPLIT_PART(COALESCE(p.email, ''), '@', 1), '')
        ) AS full_name,
        p.username,
        p.email,
        p.phone_number
    FROM public.profiles p
    WHERE p.id = ANY(user_ids);
END;
$$;

REVOKE ALL ON FUNCTION public.get_vaulta_user_names(UUID[]) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.get_vaulta_user_names(UUID[]) TO authenticated;

-- 6. SECURITY DEFINER RPCs: Phone lookup, Contact lookup & Friend search
DROP FUNCTION IF EXISTS public.find_vaulta_user_by_phone(TEXT);
CREATE OR REPLACE FUNCTION public.find_vaulta_user_by_phone(p_phone TEXT)
RETURNS TABLE (
    id UUID,
    display_name TEXT,
    full_name TEXT,
    username TEXT,
    phone_number TEXT,
    avatar_url TEXT
)
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    p_digits TEXT := REGEXP_REPLACE(COALESCE(p_phone, ''), '\D', '', 'g');
    p_last10 TEXT := CASE WHEN LENGTH(REGEXP_REPLACE(COALESCE(p_phone, ''), '\D', '', 'g')) >= 10
        THEN RIGHT(REGEXP_REPLACE(COALESCE(p_phone, ''), '\D', '', 'g'), 10)
        ELSE '' END;
BEGIN
    IF auth.uid() IS NULL OR p_digits = '' THEN
        RETURN;
    END IF;

    RETURN QUERY
    SELECT
        p.id,
        COALESCE(
            NULLIF(NULLIF(TRIM(p.display_name), ''), 'Vaulta User'),
            NULLIF(NULLIF(TRIM(p.full_name), ''), 'Vaulta User'),
            NULLIF(NULLIF(TRIM(p.username), ''), 'Vaulta User')
        ) AS display_name,
        p.full_name,
        p.username,
        COALESCE(
            NULLIF(NULLIF(p.phone_number, ''), 'EMPTY'),
            NULLIF(u.phone, ''),
            NULLIF(u.raw_user_meta_data->>'phone_number', '')
        ) AS phone_number,
        p.avatar_url
    FROM public.profiles p
    LEFT JOIN auth.users u ON u.id = p.id
    WHERE COALESCE(p.is_searchable, TRUE) = TRUE
      AND (
          REGEXP_REPLACE(COALESCE(NULLIF(p.phone_number, 'EMPTY'), u.phone, u.raw_user_meta_data->>'phone_number', ''), '\D', '', 'g') = p_digits
          OR (
              p_last10 <> ''
              AND LENGTH(REGEXP_REPLACE(COALESCE(NULLIF(p.phone_number, 'EMPTY'), u.phone, u.raw_user_meta_data->>'phone_number', ''), '\D', '', 'g')) >= 10
              AND RIGHT(REGEXP_REPLACE(COALESCE(NULLIF(p.phone_number, 'EMPTY'), u.phone, u.raw_user_meta_data->>'phone_number', ''), '\D', '', 'g'), 10) = p_last10
          )
          OR LOWER(TRIM(COALESCE(p.email, u.email, ''))) = (p_digits || '@vaulta.app')
          OR (p_last10 <> '' AND LOWER(TRIM(COALESCE(p.email, u.email, ''))) = (p_last10 || '@vaulta.app'))
      )
    LIMIT 1;
END;
$$;

REVOKE ALL ON FUNCTION public.find_vaulta_user_by_phone(TEXT) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.find_vaulta_user_by_phone(TEXT) TO authenticated;

DROP FUNCTION IF EXISTS public.lookup_vaulta_contact(TEXT);
CREATE OR REPLACE FUNCTION public.lookup_vaulta_contact(p_query TEXT)
RETURNS JSONB
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    clean_q TEXT := TRIM(COALESCE(p_query, ''));
    lower_q TEXT := LOWER(TRIM(COALESCE(p_query, '')));
    q_digits TEXT := REGEXP_REPLACE(COALESCE(p_query, ''), '\D', '', 'g');
    q_last10 TEXT := CASE WHEN LENGTH(REGEXP_REPLACE(COALESCE(p_query, ''), '\D', '', 'g')) >= 10 THEN RIGHT(REGEXP_REPLACE(COALESCE(p_query, ''), '\D', '', 'g'), 10) ELSE '' END;
    matched_row RECORD;
    resolved_name TEXT;
BEGIN
    IF auth.uid() IS NULL OR clean_q = '' THEN
        RETURN jsonb_build_object('found', FALSE);
    END IF;

    SELECT
        p.id,
        p.full_name,
        p.display_name,
        p.username,
        COALESCE(NULLIF(p.email, ''), u.email) AS email,
        COALESCE(
            NULLIF(NULLIF(p.phone_number, ''), 'EMPTY'),
            NULLIF(u.phone, ''),
            NULLIF(u.raw_user_meta_data->>'phone_number', '')
        ) AS phone_number
    INTO matched_row
    FROM public.profiles p
    LEFT JOIN auth.users u ON u.id = p.id
    WHERE (
        clean_q LIKE '%@%' AND LOWER(TRIM(COALESCE(p.email, u.email, ''))) = lower_q
    ) OR (
        clean_q NOT LIKE '%@%' AND q_digits <> '' AND (
            REGEXP_REPLACE(COALESCE(NULLIF(p.phone_number, 'EMPTY'), u.phone, u.raw_user_meta_data->>'phone_number', ''), '\D', '', 'g') = q_digits
            OR (
                q_last10 <> ''
                AND LENGTH(REGEXP_REPLACE(COALESCE(NULLIF(p.phone_number, 'EMPTY'), u.phone, u.raw_user_meta_data->>'phone_number', ''), '\D', '', 'g')) >= 10
                AND RIGHT(REGEXP_REPLACE(COALESCE(NULLIF(p.phone_number, 'EMPTY'), u.phone, u.raw_user_meta_data->>'phone_number', ''), '\D', '', 'g'), 10) = q_last10
            )
            OR LOWER(TRIM(COALESCE(p.email, u.email, ''))) = (q_digits || '@vaulta.app')
            OR (q_last10 <> '' AND LOWER(TRIM(COALESCE(p.email, u.email, ''))) = (q_last10 || '@vaulta.app'))
        )
    )
    LIMIT 1;

    IF NOT FOUND THEN
        SELECT
            u.id,
            u.raw_user_meta_data->>'full_name' AS full_name,
            u.raw_user_meta_data->>'name' AS display_name,
            u.raw_user_meta_data->>'username' AS username,
            u.email AS email,
            COALESCE(NULLIF(u.phone, ''), NULLIF(u.raw_user_meta_data->>'phone_number', '')) AS phone_number
        INTO matched_row
        FROM auth.users u
        WHERE (
            clean_q LIKE '%@%' AND LOWER(TRIM(COALESCE(u.email, ''))) = lower_q
        ) OR (
            clean_q NOT LIKE '%@%' AND q_digits <> '' AND (
                REGEXP_REPLACE(COALESCE(u.phone, u.raw_user_meta_data->>'phone_number', ''), '\D', '', 'g') = q_digits
                OR (
                    q_last10 <> ''
                    AND LENGTH(REGEXP_REPLACE(COALESCE(u.phone, u.raw_user_meta_data->>'phone_number', ''), '\D', '', 'g')) >= 10
                    AND RIGHT(REGEXP_REPLACE(COALESCE(u.phone, u.raw_user_meta_data->>'phone_number', ''), '\D', '', 'g'), 10) = q_last10
                )
                OR LOWER(TRIM(COALESCE(u.email, ''))) = (q_digits || '@vaulta.app')
                OR (q_last10 <> '' AND LOWER(TRIM(COALESCE(u.email, ''))) = (q_last10 || '@vaulta.app'))
            )
        )
        LIMIT 1;
    END IF;

    IF NOT FOUND THEN
        RETURN jsonb_build_object('found', FALSE);
    END IF;

    resolved_name := COALESCE(
        NULLIF(NULLIF(TRIM(matched_row.full_name), ''), 'Vaulta User'),
        NULLIF(NULLIF(TRIM(matched_row.display_name), ''), 'Vaulta User'),
        NULLIF(NULLIF(TRIM(matched_row.username), ''), 'Vaulta User'),
        NULLIF(SPLIT_PART(COALESCE(matched_row.email, ''), '@', 1), ''),
        NULLIF(TRIM(matched_row.phone_number), ''),
        'Vaulta User'
    );

    RETURN jsonb_build_object(
        'found', TRUE,
        'user_id', matched_row.id,
        'display_name', resolved_name,
        'full_name', matched_row.full_name,
        'username', matched_row.username,
        'email', matched_row.email,
        'phone_number', matched_row.phone_number
    );
END;
$$;

REVOKE ALL ON FUNCTION public.lookup_vaulta_contact(TEXT) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.lookup_vaulta_contact(TEXT) TO authenticated;

DROP FUNCTION IF EXISTS public.search_vaulta_users(TEXT);
CREATE OR REPLACE FUNCTION public.search_vaulta_users(p_query TEXT)
RETURNS TABLE (
    user_id UUID,
    display_name TEXT,
    masked_contact TEXT
)
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    clean_q TEXT := TRIM(COALESCE(p_query, ''));
    lower_q TEXT := LOWER(TRIM(COALESCE(p_query, '')));
    q_digits TEXT := REGEXP_REPLACE(COALESCE(p_query, ''), '\D', '', 'g');
    q_last10 TEXT := CASE WHEN LENGTH(REGEXP_REPLACE(COALESCE(p_query, ''), '\D', '', 'g')) >= 10 THEN RIGHT(REGEXP_REPLACE(COALESCE(p_query, ''), '\D', '', 'g'), 10) ELSE '' END;
BEGIN
    IF auth.uid() IS NULL OR LENGTH(clean_q) < 2 THEN
        RETURN;
    END IF;

    RETURN QUERY
    SELECT
        p.id AS user_id,
        COALESCE(
            NULLIF(NULLIF(TRIM(p.full_name), ''), 'Vaulta User'),
            NULLIF(NULLIF(TRIM(p.display_name), ''), 'Vaulta User'),
            NULLIF(NULLIF(TRIM(p.username), ''), 'Vaulta User'),
            NULLIF(SPLIT_PART(COALESCE(p.email, ''), '@', 1), ''),
            'Member'
        ) AS display_name,
        CASE
            WHEN COALESCE(NULLIF(p.phone_number, ''), 'EMPTY') NOT IN ('', 'EMPTY') THEN
                '******' || RIGHT(REGEXP_REPLACE(p.phone_number, '\D', '', 'g'), 4)
            WHEN COALESCE(p.email, '') <> '' AND p.email NOT LIKE '%@vaulta.app' THEN
                LEFT(SPLIT_PART(p.email, '@', 1), 2) || '***@' || SPLIT_PART(p.email, '@', 2)
            WHEN p.email LIKE '%@vaulta.app' THEN
                '******' || RIGHT(SPLIT_PART(p.email, '@', 1), 4)
            ELSE ''
        END AS masked_contact
    FROM public.profiles p
    LEFT JOIN auth.users u ON u.id = p.id
    WHERE p.id <> auth.uid()
      AND COALESCE(p.is_searchable, TRUE) = TRUE
      AND (
          LOWER(COALESCE(p.full_name, '')) LIKE '%' || lower_q || '%'
          OR LOWER(COALESCE(p.display_name, '')) LIKE '%' || lower_q || '%'
          OR LOWER(COALESCE(p.username, '')) LIKE '%' || lower_q || '%'
          OR LOWER(COALESCE(p.email, '')) LIKE '%' || lower_q || '%'
          OR (q_digits <> '' AND REGEXP_REPLACE(COALESCE(NULLIF(p.phone_number, 'EMPTY'), u.phone, u.raw_user_meta_data->>'phone_number', ''), '\D', '', 'g') LIKE '%' || q_digits || '%')
          OR (q_last10 <> '' AND LENGTH(REGEXP_REPLACE(COALESCE(NULLIF(p.phone_number, 'EMPTY'), u.phone, u.raw_user_meta_data->>'phone_number', ''), '\D', '', 'g')) >= 10
              AND RIGHT(REGEXP_REPLACE(COALESCE(NULLIF(p.phone_number, 'EMPTY'), u.phone, u.raw_user_meta_data->>'phone_number', ''), '\D', '', 'g'), 10) = q_last10)
      )
    LIMIT 10;
END;
$$;

REVOKE ALL ON FUNCTION public.search_vaulta_users(TEXT) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.search_vaulta_users(TEXT) TO authenticated;

-- 7. Supabase Realtime Publication & REPLICA IDENTITY FULL for instant Credit/Owe, Split & Transaction sync
ALTER TABLE public.credit_owe REPLICA IDENTITY FULL;
ALTER TABLE public.shared_splits REPLICA IDENTITY FULL;
ALTER TABLE public.transactions REPLICA IDENTITY FULL;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_publication WHERE pubname = 'supabase_realtime') THEN
        IF NOT EXISTS (
            SELECT 1 FROM pg_publication_tables
            WHERE pubname = 'supabase_realtime' AND schemaname = 'public' AND tablename = 'credit_owe'
        ) THEN
            ALTER PUBLICATION supabase_realtime ADD TABLE public.credit_owe;
        END IF;
        IF NOT EXISTS (
            SELECT 1 FROM pg_publication_tables
            WHERE pubname = 'supabase_realtime' AND schemaname = 'public' AND tablename = 'shared_splits'
        ) THEN
            ALTER PUBLICATION supabase_realtime ADD TABLE public.shared_splits;
        END IF;
        IF NOT EXISTS (
            SELECT 1 FROM pg_publication_tables
            WHERE pubname = 'supabase_realtime' AND schemaname = 'public' AND tablename = 'transactions'
        ) THEN
            ALTER PUBLICATION supabase_realtime ADD TABLE public.transactions;
        END IF;
    END IF;
END $$;

-- 8. Auto-Link Counterparty Triggers (credit_owe, shared_splits & profiles backfill)
CREATE OR REPLACE FUNCTION public.resolve_vaulta_profile_by_contact(p_contact TEXT)
RETURNS TABLE(profile_id UUID, resolved_name TEXT)
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    clean_q TEXT := TRIM(COALESCE(p_contact, ''));
    lower_q TEXT := LOWER(TRIM(COALESCE(p_contact, '')));
    q_digits TEXT := REGEXP_REPLACE(COALESCE(p_contact, ''), '\D', '', 'g');
    q_last10 TEXT := CASE WHEN LENGTH(REGEXP_REPLACE(COALESCE(p_contact, ''), '\D', '', 'g')) >= 10
        THEN RIGHT(REGEXP_REPLACE(COALESCE(p_contact, ''), '\D', '', 'g'), 10)
        ELSE '' END;
BEGIN
    IF clean_q = '' THEN
        RETURN;
    END IF;

    RETURN QUERY
    SELECT
        p.id AS profile_id,
        COALESCE(
            NULLIF(NULLIF(TRIM(p.full_name), ''), 'Vaulta User'),
            NULLIF(NULLIF(TRIM(p.display_name), ''), 'Vaulta User'),
            NULLIF(NULLIF(TRIM(p.username), ''), 'Vaulta User'),
            NULLIF(SPLIT_PART(COALESCE(p.email, u.email, ''), '@', 1), ''),
            NULLIF(TRIM(COALESCE(NULLIF(p.phone_number, 'EMPTY'), u.phone, '')), '')
        ) AS resolved_name
    FROM public.profiles p
    LEFT JOIN auth.users u ON u.id = p.id
    WHERE (
        clean_q LIKE '%@%' AND LOWER(TRIM(COALESCE(p.email, u.email, ''))) = lower_q
    ) OR (
        clean_q NOT LIKE '%@%' AND q_digits <> '' AND (
            REGEXP_REPLACE(COALESCE(NULLIF(p.phone_number, 'EMPTY'), u.phone, u.raw_user_meta_data->>'phone_number', ''), '\D', '', 'g') = q_digits
            OR (
                q_last10 <> ''
                AND LENGTH(REGEXP_REPLACE(COALESCE(NULLIF(p.phone_number, 'EMPTY'), u.phone, u.raw_user_meta_data->>'phone_number', ''), '\D', '', 'g')) >= 10
                AND RIGHT(REGEXP_REPLACE(COALESCE(NULLIF(p.phone_number, 'EMPTY'), u.phone, u.raw_user_meta_data->>'phone_number', ''), '\D', '', 'g'), 10) = q_last10
            )
            OR LOWER(TRIM(COALESCE(p.email, u.email, ''))) = (q_digits || '@vaulta.app')
            OR (q_last10 <> '' AND LOWER(TRIM(COALESCE(p.email, u.email, ''))) = (q_last10 || '@vaulta.app'))
        )
    )
    LIMIT 1;
END;
$$;

CREATE OR REPLACE FUNCTION public.auto_link_counterparty()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    matched RECORD;
    current_name TEXT;
    new_json JSONB;
BEGIN
    IF NEW.counterparty_id IS NULL AND COALESCE(TRIM(NEW.counterparty_contact), '') <> '' THEN
        SELECT * INTO matched FROM public.resolve_vaulta_profile_by_contact(NEW.counterparty_contact);
        IF FOUND THEN
            NEW.counterparty_id := matched.profile_id;
            IF matched.resolved_name IS NOT NULL AND TRIM(matched.resolved_name) <> '' THEN
                new_json := to_jsonb(NEW);
                IF TG_TABLE_NAME = 'credit_owe' THEN
                    current_name := TRIM(COALESCE(new_json->>'person_name', ''));
                    IF current_name = '' OR LOWER(current_name) = 'vaulta user' THEN
                        NEW := jsonb_populate_record(NEW, jsonb_build_object('person_name', matched.resolved_name));
                    END IF;
                ELSIF TG_TABLE_NAME = 'shared_splits' THEN
                    current_name := TRIM(COALESCE(new_json->>'participant_name', ''));
                    IF current_name = '' OR LOWER(current_name) = 'vaulta user' THEN
                        NEW := jsonb_populate_record(NEW, jsonb_build_object('participant_name', matched.resolved_name));
                    END IF;
                END IF;
            END IF;
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_credit_owe_auto_link ON public.credit_owe;
CREATE TRIGGER trg_credit_owe_auto_link
    BEFORE INSERT OR UPDATE ON public.credit_owe
    FOR EACH ROW
    EXECUTE FUNCTION public.auto_link_counterparty();

DROP TRIGGER IF EXISTS trg_shared_splits_auto_link ON public.shared_splits;
CREATE TRIGGER trg_shared_splits_auto_link
    BEFORE INSERT OR UPDATE ON public.shared_splits
    FOR EACH ROW
    EXECUTE FUNCTION public.auto_link_counterparty();

CREATE OR REPLACE FUNCTION public.backfill_counterparty_on_profile_save()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    new_email TEXT := LOWER(TRIM(COALESCE(NEW.email, '')));
    new_digits TEXT := REGEXP_REPLACE(COALESCE(NEW.phone_number, ''), '\D', '', 'g');
    new_last10 TEXT := CASE WHEN LENGTH(REGEXP_REPLACE(COALESCE(NEW.phone_number, ''), '\D', '', 'g')) >= 10
        THEN RIGHT(REGEXP_REPLACE(COALESCE(NEW.phone_number, ''), '\D', '', 'g'), 10)
        ELSE '' END;
    resolved_name TEXT := COALESCE(
        NULLIF(NULLIF(TRIM(NEW.full_name), ''), 'Vaulta User'),
        NULLIF(NULLIF(TRIM(NEW.display_name), ''), 'Vaulta User'),
        NULLIF(NULLIF(TRIM(NEW.username), ''), 'Vaulta User'),
        NULLIF(SPLIT_PART(COALESCE(NEW.email, ''), '@', 1), ''),
        NULLIF(TRIM(NEW.phone_number), '')
    );
BEGIN
    IF new_email = '' AND new_digits = '' THEN
        RETURN NEW;
    END IF;

    UPDATE public.credit_owe c
    SET
        counterparty_id = COALESCE(c.counterparty_id, NEW.id),
        person_name = CASE
            WHEN (TRIM(COALESCE(c.person_name, '')) = '' OR LOWER(TRIM(COALESCE(c.person_name, ''))) = 'vaulta user')
                 AND resolved_name IS NOT NULL
            THEN resolved_name
            ELSE c.person_name
        END
    WHERE (c.counterparty_id IS NULL OR c.counterparty_id = NEW.id)
      AND (
          (new_email <> '' AND LOWER(TRIM(COALESCE(c.counterparty_contact, ''))) = new_email)
          OR (new_digits <> '' AND REGEXP_REPLACE(COALESCE(c.counterparty_contact, ''), '\D', '', 'g') = new_digits)
          OR (new_last10 <> '' AND LENGTH(REGEXP_REPLACE(COALESCE(c.counterparty_contact, ''), '\D', '', 'g')) >= 10
              AND RIGHT(REGEXP_REPLACE(COALESCE(c.counterparty_contact, ''), '\D', '', 'g'), 10) = new_last10)
      );

    UPDATE public.shared_splits s
    SET
        counterparty_id = COALESCE(s.counterparty_id, NEW.id),
        participant_name = CASE
            WHEN (TRIM(COALESCE(s.participant_name, '')) = '' OR LOWER(TRIM(COALESCE(s.participant_name, ''))) = 'vaulta user')
                 AND resolved_name IS NOT NULL
            THEN resolved_name
            ELSE s.participant_name
        END
    WHERE (s.counterparty_id IS NULL OR s.counterparty_id = NEW.id)
      AND (
          (new_email <> '' AND LOWER(TRIM(COALESCE(s.counterparty_contact, ''))) = new_email)
          OR (new_digits <> '' AND REGEXP_REPLACE(COALESCE(s.counterparty_contact, ''), '\D', '', 'g') = new_digits)
          OR (new_last10 <> '' AND LENGTH(REGEXP_REPLACE(COALESCE(s.counterparty_contact, ''), '\D', '', 'g')) >= 10
              AND RIGHT(REGEXP_REPLACE(COALESCE(s.counterparty_contact, ''), '\D', '', 'g'), 10) = new_last10)
      );

    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_profiles_backfill_counterparty ON public.profiles;
CREATE TRIGGER trg_profiles_backfill_counterparty
    AFTER INSERT OR UPDATE OF email, phone_number, full_name, display_name, username ON public.profiles
    FOR EACH ROW
    EXECUTE FUNCTION public.backfill_counterparty_on_profile_save();
