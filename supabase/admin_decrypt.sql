-- ==============================================================================
-- VAULTA - ADMIN-ONLY CLIENT-SIDE ENCRYPTION DECRYPTION HELPER (v1.5.25)
-- Decrypts "enc:v1:<base64(12-byte IV || ciphertext || 16-byte GCM tag)>"
-- values written by CloudCryptoManager (AES-256-GCM) inside Supabase SQL Editor.
--
-- SECURITY:
--   - Executed exclusively by postgres / service_role inside Supabase SQL Editor.
--   - Strictly REVOKED from PUBLIC, anon, and authenticated roles so end users
--     cannot decrypt rows server-side without holding VAULTA_CLOUD_ENC_KEY.
-- ==============================================================================

CREATE EXTENSION IF NOT EXISTS pgsodium;

DROP FUNCTION IF EXISTS public.vaulta_admin_decrypt(TEXT, TEXT);

CREATE OR REPLACE FUNCTION public.vaulta_admin_decrypt(
    p_cipher TEXT,
    p_master_key_b64 TEXT
)
RETURNS TEXT
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public, pgsodium
AS $$
DECLARE
    v_prefix CONSTANT TEXT := 'enc:v1:';
    v_raw_payload BYTEA;
    v_iv BYTEA;
    v_cipher_and_tag BYTEA;
    v_key BYTEA;
    v_plain BYTEA;
BEGIN
    IF p_cipher IS NULL THEN
        RETURN NULL;
    END IF;

    -- Pass legacy unencrypted plaintext rows through unchanged
    IF LEFT(p_cipher, LENGTH(v_prefix)) <> v_prefix THEN
        RETURN p_cipher;
    END IF;

    IF p_master_key_b64 IS NULL OR TRIM(p_master_key_b64) = '' THEN
        RAISE EXCEPTION 'VAULTA_CLOUD_ENC_KEY (base64) is required to decrypt enc:v1 payloads';
    END IF;

    v_key := decode(TRIM(p_master_key_b64), 'base64');
    IF octet_length(v_key) <> 32 THEN
        RAISE EXCEPTION 'Invalid master key length (% bytes); expected 32 bytes for AES-256-GCM', octet_length(v_key);
    END IF;

    v_raw_payload := decode(SUBSTRING(p_cipher FROM LENGTH(v_prefix) + 1), 'base64');
    IF octet_length(v_raw_payload) < 28 THEN
        RAISE EXCEPTION 'Invalid enc:v1 ciphertext length (% bytes)', octet_length(v_raw_payload);
    END IF;

    -- Layout: [1..12] = 12-byte GCM IV/nonce, [13..] = ciphertext || 16-byte auth tag
    v_iv := SUBSTRING(v_raw_payload FROM 1 FOR 12);
    v_cipher_and_tag := SUBSTRING(v_raw_payload FROM 13);

    -- AES-256-GCM authenticated decryption matching javax.crypto AES/GCM/NoPadding
    v_plain := pgsodium.crypto_aead_aes256gcm_decrypt(
        v_cipher_and_tag,
        ''::bytea,
        v_iv,
        v_key
    );

    RETURN convert_from(v_plain, 'UTF8');
END;
$$;

-- Restrict strictly to privileged database admin roles
REVOKE ALL ON FUNCTION public.vaulta_admin_decrypt(TEXT, TEXT) FROM PUBLIC;
REVOKE ALL ON FUNCTION public.vaulta_admin_decrypt(TEXT, TEXT) FROM anon;
REVOKE ALL ON FUNCTION public.vaulta_admin_decrypt(TEXT, TEXT) FROM authenticated;

-- Example Admin Inspection Queries (run in Supabase SQL Editor with your backed-up VAULTA_CLOUD_ENC_KEY):
-- SELECT id, user_id, public.vaulta_admin_decrypt(title, '<VAULTA_CLOUD_ENC_KEY>') AS title, amount, type,
--        public.vaulta_admin_decrypt(category, '<VAULTA_CLOUD_ENC_KEY>') AS category,
--        public.vaulta_admin_decrypt(note, '<VAULTA_CLOUD_ENC_KEY>') AS note
-- FROM public.transactions ORDER BY date_millis DESC LIMIT 50;
--
-- SELECT id, group_id, public.vaulta_admin_decrypt(title, '<VAULTA_CLOUD_ENC_KEY>') AS title,
--        public.vaulta_admin_decrypt(participant_name, '<VAULTA_CLOUD_ENC_KEY>') AS participant_name,
--        split_amount, is_settled
-- FROM public.shared_splits ORDER BY date DESC LIMIT 50;
--
-- SELECT id, user_id, public.vaulta_admin_decrypt(person_name, '<VAULTA_CLOUD_ENC_KEY>') AS person_name,
--        amount, type, public.vaulta_admin_decrypt(note, '<VAULTA_CLOUD_ENC_KEY>') AS note, is_settled
-- FROM public.credit_owe ORDER BY date DESC LIMIT 50;
--
-- SELECT id, user_id, period_type, period_key,
--        public.vaulta_admin_decrypt(top_category, '<VAULTA_CLOUD_ENC_KEY>') AS top_category,
--        public.vaulta_admin_decrypt(top_payee, '<VAULTA_CLOUD_ENC_KEY>') AS top_payee,
--        public.vaulta_admin_decrypt(persona_title, '<VAULTA_CLOUD_ENC_KEY>') AS persona_title
-- FROM public.money_recaps ORDER BY updated_at DESC LIMIT 50;
