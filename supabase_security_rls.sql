-- =============================================================================
-- HardwareStock Multi-Tenant Teams, Security, Schema & RLS Migration Script
-- =============================================================================
-- Run this script in your Supabase SQL Editor (Project -> SQL Editor -> New query).
-- It creates `teams` & `team_members` for multi-tenant team bundling, scopes all
-- 11 synced store tables by `team_id`, enforces strict per-team Row-Level
-- Security (RLS) with ZERO `anon` access, installs SECURITY DEFINER RPCs
-- (`create_team`, `join_team_by_code`, `get_my_teams`, `regenerate_team_invite_code`,
-- `get_team_members`, `upsert_team_member`, `remove_team_member`), and preserves
-- any existing store records under `'default-store-team'`.
-- =============================================================================

CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- -----------------------------------------------------------------------------
-- 1. Core Multi-Tenant & Application Tables
-- -----------------------------------------------------------------------------

CREATE TABLE IF NOT EXISTS public.app_users (
    email text PRIMARY KEY,
    is_admin boolean NOT NULL DEFAULT false,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.teams (
    id text PRIMARY KEY,
    name text NOT NULL,
    invite_code text NOT NULL UNIQUE,
    created_by text NOT NULL DEFAULT '',
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.team_members (
    team_id text NOT NULL REFERENCES public.teams(id) ON DELETE CASCADE,
    user_email text NOT NULL,
    role text NOT NULL DEFAULT 'staff' CHECK (role IN ('admin', 'staff')),
    is_admin boolean NOT NULL DEFAULT false,
    status text NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'pending', 'removed')),
    joined_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (team_id, user_email)
);

CREATE INDEX IF NOT EXISTS idx_team_members_email ON public.team_members (lower(user_email));
CREATE INDEX IF NOT EXISTS idx_teams_invite_code_upper ON public.teams (upper(replace(invite_code, '-', '')));

CREATE TABLE IF NOT EXISTS public.store_profile (
    id text PRIMARY KEY,
    team_id text NOT NULL DEFAULT 'default-store-team',
    profile_json text NOT NULL DEFAULT '{}',
    updated_at bigint NOT NULL DEFAULT 0,
    updated_by text,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS public.gst_bills (
    id text PRIMARY KEY,
    team_id text NOT NULL DEFAULT 'default-store-team',
    invoice_no text NOT NULL DEFAULT '',
    invoice_date text NOT NULL DEFAULT '',
    customer_name text NOT NULL DEFAULT '',
    customer_phone text NOT NULL DEFAULT '',
    customer_gstin text NOT NULL DEFAULT '',
    customer_address text NOT NULL DEFAULT '',
    store_gstin text NOT NULL DEFAULT '',
    is_inter_state boolean NOT NULL DEFAULT false,
    items_json text NOT NULL DEFAULT '[]',
    taxable_total double precision NOT NULL DEFAULT 0.0,
    total_tax_amount double precision NOT NULL DEFAULT 0.0,
    grand_total double precision NOT NULL DEFAULT 0.0,
    transporter_id text NOT NULL DEFAULT '',
    vehicle_no text NOT NULL DEFAULT '',
    quotation_id text,
    quotation_no text,
    pdf_path text,
    status text NOT NULL DEFAULT 'Generated',
    created_at text NOT NULL DEFAULT ''
);

CREATE TABLE IF NOT EXISTS public.color_tint_logs (
    tint_record_id text PRIMARY KEY,
    team_id text NOT NULL DEFAULT 'default-store-team',
    product_name text NOT NULL DEFAULT '',
    shade_name text NOT NULL DEFAULT '',
    shade_code text NOT NULL DEFAULT '',
    base_code text NOT NULL DEFAULT '',
    can_factor text NOT NULL DEFAULT '',
    liters double precision NOT NULL DEFAULT 0.0,
    no_of_cans integer NOT NULL DEFAULT 1,
    tint_date text NOT NULL DEFAULT '',
    tint_time text NOT NULL DEFAULT '',
    tint_timestamp text NOT NULL DEFAULT '',
    matched_item_id text,
    matched_item_name text,
    qty_deducted double precision NOT NULL DEFAULT 0.0,
    processed_at text NOT NULL DEFAULT '',
    colorant_used text NOT NULL DEFAULT '',
    colorant_quantity text NOT NULL DEFAULT ''
);

-- Seed the legacy default store team so existing store data keeps working smoothly
INSERT INTO public.teams (id, name, invite_code, created_by)
VALUES ('default-store-team', 'Hardware Depot', 'HS-LEGACY', 'system')
ON CONFLICT (id) DO NOTHING;

-- Add `team_id` column + index to every synced operational table (if present)
DO $$
DECLARE
    tbl text;
    domain_tables text[] := ARRAY[
        'items',
        'transactions',
        'purchases',
        'daily_cashflow',
        'quotations',
        'ledger_accounts',
        'ledger_entries',
        'audit_logs',
        'store_profile',
        'gst_bills',
        'color_tint_logs'
    ];
BEGIN
    FOREACH tbl IN ARRAY domain_tables LOOP
        IF to_regclass('public.' || tbl) IS NOT NULL THEN
            EXECUTE format(
                'ALTER TABLE public.%I ADD COLUMN IF NOT EXISTS team_id text NOT NULL DEFAULT %L',
                tbl,
                'default-store-team'
            );
            EXECUTE format(
                'UPDATE public.%I SET team_id = %L WHERE team_id IS NULL OR trim(team_id) = %L',
                tbl,
                'default-store-team',
                ''
            );
            EXECUTE format(
                'CREATE INDEX IF NOT EXISTS %I ON public.%I (team_id)',
                'idx_' || tbl || '_team_id',
                tbl
            );
        END IF;
    END LOOP;
END $$;

-- Migrate existing pre-team users (from app_users and any pre-existing auth.users)
-- into `'default-store-team'` ONLY while `'default-store-team'` has zero members
-- so existing shops retain access, while subsequent new signups start with ZERO teams!
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM public.team_members WHERE team_id = 'default-store-team'
    ) THEN
        INSERT INTO public.app_users (email, is_admin)
        SELECT DISTINCT lower(trim(au.email)), false
        FROM auth.users au
        WHERE au.email IS NOT NULL AND trim(au.email) <> ''
        ON CONFLICT (email) DO NOTHING;

        INSERT INTO public.team_members (team_id, user_email, role, is_admin, status)
        SELECT
            'default-store-team',
            lower(trim(u.email)),
            CASE WHEN u.is_admin THEN 'admin' ELSE 'staff' END,
            u.is_admin,
            'active'
        FROM public.app_users u
        WHERE trim(u.email) <> ''
        ON CONFLICT (team_id, user_email) DO NOTHING;
    END IF;
END $$;

-- -----------------------------------------------------------------------------
-- 2. Membership & Admin Authorization Helper Functions
-- -----------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.current_user_email()
RETURNS text
LANGUAGE sql
STABLE
AS $$
    SELECT lower(coalesce(auth.jwt() ->> 'email', ''));
$$;

CREATE OR REPLACE FUNCTION public.normalize_invite_code(p_raw text)
RETURNS text
LANGUAGE sql
IMMUTABLE
AS $$
    SELECT upper(regexp_replace(coalesce(p_raw, ''), '[^A-Za-z0-9]', '', 'g'));
$$;

CREATE OR REPLACE FUNCTION public.generate_team_invite_code()
RETURNS text
LANGUAGE plpgsql
VOLATILE
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_chars constant text := 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
    v_bytes bytea;
    v_code text;
    v_idx int;
    v_attempt int := 0;
BEGIN
    LOOP
        v_attempt := v_attempt + 1;
        v_bytes := decode(replace(gen_random_uuid()::text, '-', ''), 'hex');
        v_code := 'HS-';
        FOR v_idx IN 0..5 LOOP
            v_code := v_code || substr(v_chars, (get_byte(v_bytes, v_idx) % length(v_chars)) + 1, 1);
        END LOOP;
        IF NOT EXISTS (
            SELECT 1 FROM public.teams t
            WHERE public.normalize_invite_code(t.invite_code) = public.normalize_invite_code(v_code)
        ) THEN
            RETURN v_code;
        END IF;
        IF v_attempt >= 25 THEN
            RETURN 'HS-' || upper(substr(replace(gen_random_uuid()::text, '-', ''), 1, 6));
        END IF;
    END LOOP;
END;
$$;

CREATE OR REPLACE FUNCTION public.is_team_member(p_team_id text)
RETURNS boolean
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
    SELECT auth.role() = 'authenticated'
       AND public.current_user_email() <> ''
       AND coalesce(trim(p_team_id), '') <> ''
       AND EXISTS (
           SELECT 1
           FROM public.team_members m
           WHERE m.team_id = p_team_id
             AND lower(m.user_email) = public.current_user_email()
             AND m.status = 'active'
       );
$$;

CREATE OR REPLACE FUNCTION public.is_team_admin(p_team_id text)
RETURNS boolean
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
    SELECT auth.role() = 'authenticated'
       AND public.current_user_email() <> ''
       AND coalesce(trim(p_team_id), '') <> ''
       AND EXISTS (
           SELECT 1
           FROM public.team_members m
           WHERE m.team_id = p_team_id
             AND lower(m.user_email) = public.current_user_email()
             AND m.status = 'active'
             AND (m.is_admin = true OR lower(m.role) = 'admin')
       );
$$;

CREATE OR REPLACE FUNCTION public.is_authorized_store_user()
RETURNS boolean
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
    SELECT auth.role() = 'authenticated'
       AND public.current_user_email() <> ''
       AND EXISTS (
           SELECT 1
           FROM public.app_users u
           WHERE lower(u.email) = public.current_user_email()
       );
$$;

CREATE OR REPLACE FUNCTION public.is_store_admin()
RETURNS boolean
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
    SELECT auth.role() = 'authenticated'
       AND (
           coalesce((auth.jwt() -> 'app_metadata' ->> 'is_admin')::boolean, false) = true
           OR lower(coalesce(auth.jwt() -> 'app_metadata' ->> 'role', '')) = 'admin'
           OR EXISTS (
               SELECT 1
               FROM public.team_members m
               WHERE lower(m.user_email) = public.current_user_email()
                 AND m.status = 'active'
                 AND (m.is_admin = true OR lower(m.role) = 'admin')
           )
           OR EXISTS (
               SELECT 1
               FROM public.app_users u
               WHERE lower(u.email) = public.current_user_email()
                 AND u.is_admin = true
           )
       );
$$;

REVOKE ALL ON FUNCTION public.current_user_email() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.current_user_email() TO authenticated;

REVOKE ALL ON FUNCTION public.normalize_invite_code(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.normalize_invite_code(text) TO authenticated;

REVOKE ALL ON FUNCTION public.generate_team_invite_code() FROM PUBLIC;

REVOKE ALL ON FUNCTION public.is_team_member(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.is_team_member(text) TO authenticated;

REVOKE ALL ON FUNCTION public.is_team_admin(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.is_team_admin(text) TO authenticated;

REVOKE ALL ON FUNCTION public.is_authorized_store_user() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.is_authorized_store_user() TO authenticated;

REVOKE ALL ON FUNCTION public.is_store_admin() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.is_store_admin() TO authenticated;

-- -----------------------------------------------------------------------------
-- 3. Multi-Tenant Team Management RPCs (Zero Client Spoofing)
-- -----------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.get_my_teams()
RETURNS TABLE (
    team_id text,
    team_name text,
    invite_code text,
    role text,
    is_admin boolean,
    created_at timestamptz
)
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_email text := public.current_user_email();
BEGIN
    IF auth.role() <> 'authenticated' OR v_email = '' THEN
        RAISE EXCEPTION 'Authenticated session required';
    END IF;

    RETURN QUERY
    SELECT
        t.id AS team_id,
        t.name AS team_name,
        t.invite_code,
        m.role,
        (m.is_admin OR lower(m.role) = 'admin') AS is_admin,
        t.created_at
    FROM public.team_members m
    JOIN public.teams t ON t.id = m.team_id
    WHERE lower(m.user_email) = v_email
      AND m.status = 'active'
    ORDER BY m.joined_at ASC, t.created_at ASC;
END;
$$;

CREATE OR REPLACE FUNCTION public.create_team(p_team_name text)
RETURNS TABLE (
    team_id text,
    team_name text,
    invite_code text,
    role text,
    is_admin boolean
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_email text := public.current_user_email();
    v_clean_name text := left(trim(coalesce(p_team_name, '')), 80);
    v_team_id text;
    v_invite_code text;
    v_profile_id text;
    v_now_ms bigint := (extract(epoch FROM now()) * 1000)::bigint;
BEGIN
    IF auth.role() <> 'authenticated' OR v_email = '' THEN
        RAISE EXCEPTION 'Authenticated user session required';
    END IF;
    IF length(v_clean_name) < 2 THEN
        RAISE EXCEPTION 'Team / shop name must be at least 2 characters';
    END IF;

    v_team_id := 'team_' || replace(gen_random_uuid()::text, '-', '');
    v_invite_code := public.generate_team_invite_code();
    v_profile_id := 'profile_' || v_team_id;

    INSERT INTO public.app_users (email, is_admin)
    VALUES (v_email, false)
    ON CONFLICT (email) DO NOTHING;

    INSERT INTO public.teams (id, name, invite_code, created_by)
    VALUES (v_team_id, v_clean_name, v_invite_code, v_email);

    INSERT INTO public.team_members (team_id, user_email, role, is_admin, status)
    VALUES (v_team_id, v_email, 'admin', true, 'active');

    INSERT INTO public.store_profile (id, team_id, profile_json, updated_at, updated_by)
    VALUES (
        v_profile_id,
        v_team_id,
        jsonb_build_object(
            'storeName', v_clean_name,
            'updatedAt', v_now_ms
        )::text,
        v_now_ms,
        v_email
    )
    ON CONFLICT (id) DO NOTHING;

    RETURN QUERY
    SELECT v_team_id, v_clean_name, v_invite_code, 'admin'::text, true;
END;
$$;

CREATE OR REPLACE FUNCTION public.join_team_by_code(p_invite_code text)
RETURNS TABLE (
    team_id text,
    team_name text,
    invite_code text,
    role text,
    is_admin boolean
)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_email text := public.current_user_email();
    v_norm_code text := public.normalize_invite_code(p_invite_code);
    v_team public.teams%ROWTYPE;
    v_member public.team_members%ROWTYPE;
BEGIN
    IF auth.role() <> 'authenticated' OR v_email = '' THEN
        RAISE EXCEPTION 'Authenticated user session required';
    END IF;
    IF length(v_norm_code) < 4 THEN
        RAISE EXCEPTION 'Enter a valid team invite code';
    END IF;

    SELECT * INTO v_team
    FROM public.teams t
    WHERE public.normalize_invite_code(t.invite_code) = v_norm_code
    LIMIT 1;

    IF v_team.id IS NULL THEN
        RAISE EXCEPTION 'Invalid invite code. Check with your team admin and try again.';
    END IF;

    INSERT INTO public.app_users (email, is_admin)
    VALUES (v_email, false)
    ON CONFLICT (email) DO NOTHING;

    INSERT INTO public.team_members (team_id, user_email, role, is_admin, status)
    VALUES (v_team.id, v_email, 'staff', false, 'active')
    ON CONFLICT (team_id, user_email)
    DO UPDATE SET status = 'active', updated_at = now()
    RETURNING * INTO v_member;

    RETURN QUERY
    SELECT
        v_team.id,
        v_team.name,
        v_team.invite_code,
        v_member.role,
        (v_member.is_admin OR lower(v_member.role) = 'admin');
END;
$$;

CREATE OR REPLACE FUNCTION public.regenerate_team_invite_code(p_team_id text)
RETURNS text
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_new_code text;
BEGIN
    IF NOT public.is_team_admin(p_team_id) THEN
        RAISE EXCEPTION 'Only a team admin can regenerate the invite code';
    END IF;

    v_new_code := public.generate_team_invite_code();
    UPDATE public.teams
    SET invite_code = v_new_code,
        updated_at = now()
    WHERE id = p_team_id;

    RETURN v_new_code;
END;
$$;

CREATE OR REPLACE FUNCTION public.get_team_members(p_team_id text)
RETURNS TABLE (
    user_email text,
    role text,
    is_admin boolean,
    status text,
    joined_at timestamptz
)
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
BEGIN
    IF NOT public.is_team_member(p_team_id) THEN
        RAISE EXCEPTION 'Not a member of this team';
    END IF;

    RETURN QUERY
    SELECT
        m.user_email,
        m.role,
        (m.is_admin OR lower(m.role) = 'admin') AS is_admin,
        m.status,
        m.joined_at
    FROM public.team_members m
    WHERE m.team_id = p_team_id
      AND m.status = 'active'
    ORDER BY (m.is_admin OR lower(m.role) = 'admin') DESC, m.user_email ASC;
END;
$$;

CREATE OR REPLACE FUNCTION public.upsert_team_member(
    p_team_id text,
    p_email text,
    p_is_admin boolean
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_target text := lower(trim(coalesce(p_email, '')));
    v_caller text := public.current_user_email();
    v_admin_count int;
BEGIN
    IF NOT public.is_team_admin(p_team_id) THEN
        RAISE EXCEPTION 'Only a team admin can manage team members';
    END IF;
    IF v_target = '' OR position('@' IN v_target) = 0 THEN
        RAISE EXCEPTION 'Valid email address required';
    END IF;
    IF v_target = v_caller AND NOT coalesce(p_is_admin, false) THEN
        SELECT count(*) INTO v_admin_count
        FROM public.team_members m
        WHERE m.team_id = p_team_id
          AND m.status = 'active'
          AND (m.is_admin OR lower(m.role) = 'admin');
        IF v_admin_count <= 1 THEN
            RAISE EXCEPTION 'Cannot demote the last team admin';
        END IF;
    END IF;

    INSERT INTO public.app_users (email, is_admin)
    VALUES (v_target, false)
    ON CONFLICT (email) DO NOTHING;

    INSERT INTO public.team_members (team_id, user_email, role, is_admin, status)
    VALUES (
        p_team_id,
        v_target,
        CASE WHEN coalesce(p_is_admin, false) THEN 'admin' ELSE 'staff' END,
        coalesce(p_is_admin, false),
        'active'
    )
    ON CONFLICT (team_id, user_email)
    DO UPDATE SET
        role = CASE WHEN coalesce(p_is_admin, false) THEN 'admin' ELSE 'staff' END,
        is_admin = coalesce(p_is_admin, false),
        status = 'active',
        updated_at = now();
END;
$$;

CREATE OR REPLACE FUNCTION public.remove_team_member(
    p_team_id text,
    p_email text
)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_target text := lower(trim(coalesce(p_email, '')));
    v_caller text := public.current_user_email();
    v_admin_count int;
    v_member_count int;
BEGIN
    IF v_target = '' THEN
        RAISE EXCEPTION 'Target email required';
    END IF;
    IF v_target <> v_caller AND NOT public.is_team_admin(p_team_id) THEN
        RAISE EXCEPTION 'Only a team admin can remove other members';
    END IF;
    IF NOT public.is_team_member(p_team_id) THEN
        RAISE EXCEPTION 'Not a member of this team';
    END IF;

    SELECT count(*) INTO v_member_count
    FROM public.team_members m
    WHERE m.team_id = p_team_id AND m.status = 'active';

    SELECT count(*) INTO v_admin_count
    FROM public.team_members m
    WHERE m.team_id = p_team_id
      AND m.status = 'active'
      AND (m.is_admin OR lower(m.role) = 'admin');

    IF v_member_count > 1 AND EXISTS (
        SELECT 1 FROM public.team_members m
        WHERE m.team_id = p_team_id
          AND lower(m.user_email) = v_target
          AND (m.is_admin OR lower(m.role) = 'admin')
    ) AND v_admin_count <= 1 THEN
        RAISE EXCEPTION 'Promote another team admin before leaving or removing the last admin';
    END IF;

    DELETE FROM public.team_members
    WHERE team_id = p_team_id
      AND lower(user_email) = v_target;
END;
$$;

REVOKE ALL ON FUNCTION public.get_my_teams() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.get_my_teams() TO authenticated;

REVOKE ALL ON FUNCTION public.create_team(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.create_team(text) TO authenticated;

REVOKE ALL ON FUNCTION public.join_team_by_code(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.join_team_by_code(text) TO authenticated;

REVOKE ALL ON FUNCTION public.regenerate_team_invite_code(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.regenerate_team_invite_code(text) TO authenticated;

REVOKE ALL ON FUNCTION public.get_team_members(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.get_team_members(text) TO authenticated;

REVOKE ALL ON FUNCTION public.upsert_team_member(text, text, boolean) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.upsert_team_member(text, text, boolean) TO authenticated;

REVOKE ALL ON FUNCTION public.remove_team_member(text, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.remove_team_member(text, text) TO authenticated;

-- -----------------------------------------------------------------------------
-- 4. Trigger Protections Against Privilege Escalation
-- -----------------------------------------------------------------------------

CREATE OR REPLACE FUNCTION public.guard_app_users_privilege_escalation()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
BEGIN
    NEW.email := lower(trim(NEW.email));
    NEW.updated_at := now();

    IF auth.role() IN ('service_role', 'supabase_admin') OR current_user IN ('postgres', 'supabase_admin') THEN
        RETURN NEW;
    END IF;

    IF TG_OP = 'INSERT' THEN
        IF NEW.is_admin = true AND NOT public.is_store_admin() THEN
            RAISE EXCEPTION 'Only an existing admin may grant admin privileges';
        END IF;
    ELSIF TG_OP = 'UPDATE' THEN
        IF NOT public.is_store_admin() THEN
            IF NEW.is_admin IS DISTINCT FROM OLD.is_admin OR NEW.email IS DISTINCT FROM OLD.email THEN
                RAISE EXCEPTION 'Permission denied: cannot modify role or email of another user';
            END IF;
        END IF;
    END IF;

    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_guard_app_users_privilege ON public.app_users;
CREATE TRIGGER trg_guard_app_users_privilege
BEFORE INSERT OR UPDATE ON public.app_users
FOR EACH ROW
EXECUTE FUNCTION public.guard_app_users_privilege_escalation();

CREATE OR REPLACE FUNCTION public.guard_team_members_privilege_escalation()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
BEGIN
    NEW.user_email := lower(trim(NEW.user_email));
    NEW.updated_at := now();
    NEW.role := CASE WHEN NEW.is_admin = true OR lower(coalesce(NEW.role, 'staff')) = 'admin' THEN 'admin' ELSE 'staff' END;
    NEW.is_admin := (NEW.role = 'admin');

    IF auth.role() IN ('service_role', 'supabase_admin') OR current_user IN ('postgres', 'supabase_admin') THEN
        RETURN NEW;
    END IF;

    IF NOT public.is_team_admin(NEW.team_id) THEN
        RAISE EXCEPTION 'Only a team admin may modify team membership directly';
    END IF;

    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_guard_team_members_privilege ON public.team_members;
CREATE TRIGGER trg_guard_team_members_privilege
BEFORE INSERT OR UPDATE ON public.team_members
FOR EACH ROW
EXECUTE FUNCTION public.guard_team_members_privilege_escalation();

-- Provision newly registered auth.users with ZERO teams so they see the
-- Create Team / Join Team onboarding gate after signing up.
CREATE OR REPLACE FUNCTION public.handle_new_auth_user()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
BEGIN
    IF NEW.email IS NOT NULL AND trim(NEW.email) <> '' THEN
        INSERT INTO public.app_users (email, is_admin)
        VALUES (lower(trim(NEW.email)), false)
        ON CONFLICT (email) DO NOTHING;
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_auth_users_create_app_user ON auth.users;
CREATE TRIGGER trg_auth_users_create_app_user
AFTER INSERT ON auth.users
FOR EACH ROW
EXECUTE FUNCTION public.handle_new_auth_user();

-- Transactional self-service account deletion RPC
CREATE OR REPLACE FUNCTION public.delete_user_account()
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, auth
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_email text := lower(coalesce(auth.jwt() ->> 'email', ''));
BEGIN
    IF v_uid IS NULL OR v_email = '' THEN
        RAISE EXCEPTION 'Authenticated user session required';
    END IF;

    DELETE FROM public.team_members WHERE lower(user_email) = v_email;
    DELETE FROM public.app_users WHERE lower(email) = v_email;
    DELETE FROM auth.users WHERE id = v_uid;
END;
$$;

REVOKE ALL ON FUNCTION public.delete_user_account() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.delete_user_account() TO authenticated;

-- -----------------------------------------------------------------------------
-- 5. Drop Existing Policies & Enable Strict RLS on Every Table
-- -----------------------------------------------------------------------------

DO $$
DECLARE
    tbl text;
    pol record;
    tables_list text[] := ARRAY[
        'teams',
        'team_members',
        'items',
        'transactions',
        'purchases',
        'daily_cashflow',
        'quotations',
        'ledger_accounts',
        'ledger_entries',
        'audit_logs',
        'app_users',
        'store_profile',
        'gst_bills',
        'color_tint_logs'
    ];
BEGIN
    FOREACH tbl IN ARRAY tables_list LOOP
        IF to_regclass('public.' || tbl) IS NOT NULL THEN
            EXECUTE format('ALTER TABLE public.%I ENABLE ROW LEVEL SECURITY', tbl);
            EXECUTE format('REVOKE ALL ON public.%I FROM anon', tbl);
            FOR pol IN
                SELECT policyname
                FROM pg_policies
                WHERE schemaname = 'public' AND tablename = tbl
            LOOP
                EXECUTE format('DROP POLICY IF EXISTS %I ON public.%I', pol.policyname, tbl);
            END LOOP;
        END IF;
    END LOOP;
END $$;

-- -----------------------------------------------------------------------------
-- 6. Strict Per-Team Authenticated RLS Policies (Zero Anon Access)
-- -----------------------------------------------------------------------------

-- `teams`: members can view their teams; only team admins can update/delete team metadata; creation uses `create_team()` RPC
CREATE POLICY "teams_select_member"
    ON public.teams FOR SELECT TO authenticated
    USING (public.is_team_member(id));

CREATE POLICY "teams_update_admin"
    ON public.teams FOR UPDATE TO authenticated
    USING (public.is_team_admin(id))
    WITH CHECK (public.is_team_admin(id));

CREATE POLICY "teams_delete_admin"
    ON public.teams FOR DELETE TO authenticated
    USING (public.is_team_admin(id));

-- `team_members`: members can see roster for their own teams; mutations go through RPCs or team admins
CREATE POLICY "team_members_select_member"
    ON public.team_members FOR SELECT TO authenticated
    USING (public.is_team_member(team_id) OR lower(user_email) = public.current_user_email());

CREATE POLICY "team_members_insert_admin"
    ON public.team_members FOR INSERT TO authenticated
    WITH CHECK (public.is_team_admin(team_id));

CREATE POLICY "team_members_update_admin"
    ON public.team_members FOR UPDATE TO authenticated
    USING (public.is_team_admin(team_id))
    WITH CHECK (public.is_team_admin(team_id));

CREATE POLICY "team_members_delete_admin_or_self"
    ON public.team_members FOR DELETE TO authenticated
    USING (public.is_team_admin(team_id) OR lower(user_email) = public.current_user_email());

-- `app_users`: only own row or fellow team members / global admins can inspect
CREATE POLICY "app_users_select_scoped"
    ON public.app_users FOR SELECT TO authenticated
    USING (
        lower(email) = public.current_user_email()
        OR EXISTS (
            SELECT 1
            FROM public.team_members m_self
            JOIN public.team_members m_other ON m_self.team_id = m_other.team_id
            WHERE lower(m_self.user_email) = public.current_user_email()
              AND m_self.status = 'active'
              AND lower(m_other.user_email) = lower(public.app_users.email)
              AND m_other.status = 'active'
        )
    );

CREATE POLICY "app_users_insert_admin"
    ON public.app_users FOR INSERT TO authenticated
    WITH CHECK (public.is_store_admin());

CREATE POLICY "app_users_update_admin"
    ON public.app_users FOR UPDATE TO authenticated
    USING (public.is_store_admin())
    WITH CHECK (public.is_store_admin());

CREATE POLICY "app_users_delete_admin"
    ON public.app_users FOR DELETE TO authenticated
    USING (public.is_store_admin());

-- `store_profile`: team members can read; strictly team admins can write/delete
CREATE POLICY "store_profile_select_team"
    ON public.store_profile FOR SELECT TO authenticated
    USING (public.is_team_member(team_id));

CREATE POLICY "store_profile_insert_team_admin"
    ON public.store_profile FOR INSERT TO authenticated
    WITH CHECK (public.is_team_admin(team_id));

CREATE POLICY "store_profile_update_team_admin"
    ON public.store_profile FOR UPDATE TO authenticated
    USING (public.is_team_admin(team_id))
    WITH CHECK (public.is_team_admin(team_id));

CREATE POLICY "store_profile_delete_team_admin"
    ON public.store_profile FOR DELETE TO authenticated
    USING (public.is_team_admin(team_id));

-- `audit_logs`: append-only for active team members, readable only by that team's admins
CREATE POLICY "audit_logs_insert_team_member"
    ON public.audit_logs FOR INSERT TO authenticated
    WITH CHECK (
        public.is_team_member(team_id)
        AND lower(coalesce(user_email, '')) = public.current_user_email()
    );

CREATE POLICY "audit_logs_select_team_admin"
    ON public.audit_logs FOR SELECT TO authenticated
    USING (public.is_team_admin(team_id));

-- Operational store tables: strictly isolated per `team_id`!
CREATE POLICY "items_select_team"
    ON public.items FOR SELECT TO authenticated
    USING (public.is_team_member(team_id));

CREATE POLICY "items_insert_team"
    ON public.items FOR INSERT TO authenticated
    WITH CHECK (public.is_team_member(team_id));

CREATE POLICY "items_update_team"
    ON public.items FOR UPDATE TO authenticated
    USING (public.is_team_member(team_id))
    WITH CHECK (public.is_team_member(team_id));

CREATE POLICY "items_delete_team_admin"
    ON public.items FOR DELETE TO authenticated
    USING (public.is_team_admin(team_id));

CREATE POLICY "transactions_select_team"
    ON public.transactions FOR SELECT TO authenticated
    USING (public.is_team_member(team_id));

CREATE POLICY "transactions_insert_team"
    ON public.transactions FOR INSERT TO authenticated
    WITH CHECK (public.is_team_member(team_id));

CREATE POLICY "transactions_delete_team_admin"
    ON public.transactions FOR DELETE TO authenticated
    USING (public.is_team_admin(team_id));

CREATE POLICY "purchases_all_team"
    ON public.purchases FOR ALL TO authenticated
    USING (public.is_team_member(team_id))
    WITH CHECK (public.is_team_member(team_id));

CREATE POLICY "daily_cashflow_all_team"
    ON public.daily_cashflow FOR ALL TO authenticated
    USING (public.is_team_member(team_id))
    WITH CHECK (public.is_team_member(team_id));

CREATE POLICY "quotations_all_team"
    ON public.quotations FOR ALL TO authenticated
    USING (public.is_team_member(team_id))
    WITH CHECK (public.is_team_member(team_id));

CREATE POLICY "ledger_accounts_all_team"
    ON public.ledger_accounts FOR ALL TO authenticated
    USING (public.is_team_member(team_id))
    WITH CHECK (public.is_team_member(team_id));

CREATE POLICY "ledger_entries_all_team"
    ON public.ledger_entries FOR ALL TO authenticated
    USING (public.is_team_member(team_id))
    WITH CHECK (public.is_team_member(team_id));

CREATE POLICY "gst_bills_all_team"
    ON public.gst_bills FOR ALL TO authenticated
    USING (public.is_team_member(team_id))
    WITH CHECK (public.is_team_member(team_id));

CREATE POLICY "color_tint_logs_all_team"
    ON public.color_tint_logs FOR ALL TO authenticated
    USING (public.is_team_member(team_id))
    WITH CHECK (public.is_team_member(team_id));

-- -----------------------------------------------------------------------------
-- 7. Migrate Legacy `__STORE_PROFILE__` Sentinel Under `'default-store-team'`
-- -----------------------------------------------------------------------------
INSERT INTO public.store_profile (id, team_id, profile_json, updated_at)
SELECT
    '00000000-0000-0000-0000-000000000001',
    'default-store-team',
    ((COALESCE((lines::jsonb -> 0), '{}'::jsonb) - 'userRolesJson')::text),
    COALESCE(((lines::jsonb -> 0 ->> 'updatedAt')::bigint), 0)
FROM public.purchases
WHERE client_id = '00000000-0000-0000-0000-000000000001'
  AND supplier = '__STORE_PROFILE__'
ON CONFLICT (id) DO NOTHING;

-- -----------------------------------------------------------------------------
-- 8. Realtime Publication
-- -----------------------------------------------------------------------------
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_publication WHERE pubname = 'supabase_realtime') THEN
        BEGIN
            ALTER PUBLICATION supabase_realtime ADD TABLE public.store_profile;
        EXCEPTION WHEN duplicate_object THEN NULL;
        END;
        BEGIN
            ALTER PUBLICATION supabase_realtime ADD TABLE public.gst_bills;
        EXCEPTION WHEN duplicate_object THEN NULL;
        END;
        BEGIN
            ALTER PUBLICATION supabase_realtime ADD TABLE public.color_tint_logs;
        EXCEPTION WHEN duplicate_object THEN NULL;
        END;
        BEGIN
            ALTER PUBLICATION supabase_realtime ADD TABLE public.teams;
        EXCEPTION WHEN duplicate_object THEN NULL;
        END;
        BEGIN
            ALTER PUBLICATION supabase_realtime ADD TABLE public.team_members;
        EXCEPTION WHEN duplicate_object THEN NULL;
        END;
    END IF;
END $$;

-- Force PostgREST to immediately pick up the new RPCs and columns
NOTIFY pgrst, 'reload schema';
