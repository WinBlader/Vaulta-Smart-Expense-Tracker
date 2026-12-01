-- ==============================================================================
-- VAULTA - COMPLETE SUPABASE SETUP & RLS SCHEMA (v1.5.9)
-- Covers: profiles, transactions, credit_owe, shared_splits, money_recaps,
-- and account deletion cleanup (delete_own_account).
-- Run this idempotent script in Supabase SQL Editor.
-- ==============================================================================

-- 1. public.credit_owe + Two-Way RLS Policies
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
    USING (auth.uid() = user_id OR auth.uid() = counterparty_id);

DROP POLICY IF EXISTS "Users can insert their own credit_owe" ON public.credit_owe;
CREATE POLICY "Users can insert their own credit_owe"
    ON public.credit_owe FOR INSERT
    WITH CHECK (auth.uid() = user_id);

DROP POLICY IF EXISTS "Users can update involved credit_owe" ON public.credit_owe;
CREATE POLICY "Users can update involved credit_owe"
    ON public.credit_owe FOR UPDATE
    USING (auth.uid() = user_id OR auth.uid() = counterparty_id)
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
    USING (auth.uid() = creator_id OR auth.uid() = counterparty_id);

DROP POLICY IF EXISTS "Creators can insert shared_splits" ON public.shared_splits;
CREATE POLICY "Creators can insert shared_splits"
    ON public.shared_splits FOR INSERT
    WITH CHECK (auth.uid() = creator_id);

DROP POLICY IF EXISTS "Users can update involved shared_splits" ON public.shared_splits;
CREATE POLICY "Users can update involved shared_splits"
    ON public.shared_splits FOR UPDATE
    USING (auth.uid() = creator_id OR auth.uid() = counterparty_id)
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
