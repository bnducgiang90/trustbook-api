-- FEAT-BA-1712 / TASK-TRIAL-02-BE: Trial lifecycle (T/E/A), Partner limits, P06 identity,
-- F-01 Ops extension, F-02/P09 payment/activation/refund separation, F-04 C108/C109/C111 flags,
-- F-05 7 in-app notices & outbox blocking, F-08/P08 gates/shares/export.
-- Idempotent migration; apply after portal-ba1712-c4-v1, then grants.sql.
BEGIN;

-- 1. Extend commerce.workspace and commerce.trial
ALTER TABLE commerce.workspace ADD COLUMN IF NOT EXISTS client_limit integer;

ALTER TABLE commerce.trial
    ADD COLUMN IF NOT EXISTS original_plan text,
    ADD COLUMN IF NOT EXISTS archive_at timestamptz,
    ADD COLUMN IF NOT EXISTS extended_at timestamptz,
    ADD COLUMN IF NOT EXISTS switched_at timestamptz,
    ADD COLUMN IF NOT EXISTS converted_order_id uuid REFERENCES commerce.orders (id),
    ADD COLUMN IF NOT EXISTS version integer NOT NULL DEFAULT 1,
    ADD COLUMN IF NOT EXISTS request_id uuid,
    ADD COLUMN IF NOT EXISTS phone_verified text;

UPDATE commerce.trial SET original_plan = plan WHERE original_plan IS NULL;
UPDATE commerce.trial SET archive_at = ends + interval '30 days' WHERE archive_at IS NULL;

-- Backfill converted_order_id for any legacy trial workspace that already has a paid activated order
UPDATE commerce.trial t
SET converted_order_id = (
    SELECT o.id FROM commerce.orders o
    WHERE o.workspace = t.workspace AND o.state = 'paid' AND o.period_start IS NOT NULL
    ORDER BY o.period_start ASC LIMIT 1
)
WHERE t.converted_order_id IS NULL
  AND EXISTS (SELECT 1 FROM commerce.orders o WHERE o.workspace = t.workspace AND o.state = 'paid' AND o.period_start IS NOT NULL);

-- Ensure Partner offer exists when offers are present (idempotent)
INSERT INTO commerce.offer(plan,version,monthly,tax_label,tax_bps,units,seats,terms_version,terms,bank_name,bank_account,beneficiary,enabled)
SELECT 'Partner','ba1712-1',1499000,'Thuế GTGT 0%',0,10,10,
       coalesce((SELECT terms_version FROM commerce.offer WHERE enabled LIMIT 1), 'uat-v1'),
       coalesce((SELECT terms FROM commerce.offer WHERE enabled LIMIT 1), 'Điều khoản sử dụng TrustBook Cloud.'),
       coalesce((SELECT bank_name FROM commerce.offer WHERE enabled LIMIT 1), 'Ngân hàng thử'),
       coalesce((SELECT bank_account FROM commerce.offer WHERE enabled LIMIT 1), '000000'),
       coalesce((SELECT beneficiary FROM commerce.offer WHERE enabled LIMIT 1), 'TrustBook'),
       true
WHERE EXISTS (SELECT 1 FROM commerce.offer WHERE enabled)
  AND NOT EXISTS (SELECT 1 FROM commerce.offer WHERE plan = 'Partner' AND enabled);

-- 2. P06 Identity claim ledger (1 trial per verified email/phone PER PLAN; 1 trial per primary MST across all plans)
CREATE TABLE IF NOT EXISTS commerce.trial_identity_claim (
    id bigserial PRIMARY KEY,
    identity_type text NOT NULL CHECK (identity_type IN ('email', 'phone')),
    identity_key text NOT NULL,
    plan text NOT NULL,
    workspace uuid NOT NULL REFERENCES commerce.workspace (id),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (identity_type, identity_key, plan)
);

CREATE TABLE IF NOT EXISTS commerce.trial_unit_relation (
    workspace uuid NOT NULL REFERENCES commerce.workspace (id),
    mst text NOT NULL,
    normalized_mst text NOT NULL,
    relation text NOT NULL CHECK (relation IN ('primary', 'subsidiary', 'client')),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (workspace, normalized_mst)
);
CREATE UNIQUE INDEX IF NOT EXISTS trial_primary_mst_uq ON commerce.trial_unit_relation (normalized_mst) WHERE relation = 'primary';

-- Backfill existing trials into identity claims and primary MST relations BEFORE replacing global email index (PLAN §6)
INSERT INTO commerce.trial_identity_claim(identity_type, identity_key, plan, workspace)
SELECT 'email', lower(btrim(email)), plan, workspace FROM commerce.trial
WHERE nullif(btrim(email), '') IS NOT NULL
ON CONFLICT (identity_type, identity_key, plan) DO NOTHING;

INSERT INTO commerce.trial_unit_relation(workspace, mst, normalized_mst, relation)
SELECT workspace, mst, replace(btrim(mst), '-', ''), 'primary' FROM commerce.trial
WHERE nullif(btrim(mst), '') IS NOT NULL
ON CONFLICT DO NOTHING;

-- Replace global trial_once_per_email with per-(email, plan) enforcement in trial_identity_claim (DT03, P06)
DROP INDEX IF EXISTS commerce.trial_once_per_email;

-- 3. F-01 Ops permission & Trial Extension Request
CREATE TABLE IF NOT EXISTS commerce.staff_permission (
    user_id text NOT NULL,
    permission text NOT NULL,
    scope_workspace uuid,
    granted_by text,
    granted_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, permission)
);

ALTER TABLE commerce.trial
    ADD COLUMN IF NOT EXISTS plan_request_id uuid;

CREATE TABLE IF NOT EXISTS commerce.trial_extension_request (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    workspace uuid NOT NULL REFERENCES commerce.workspace (id),
    requested_by text NOT NULL,
    request_id uuid NOT NULL,
    milestone_count integer NOT NULL DEFAULT 0,
    state text NOT NULL CHECK (state IN ('pending', 'approved', 'rejected', 'closed')),
    auto_approved boolean NOT NULL DEFAULT false,
    decided_by text,
    decided_at timestamptz,
    decision_reason text,
    decision_request_id uuid,
    version integer NOT NULL DEFAULT 1,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (workspace, request_id)
);
ALTER TABLE commerce.trial_extension_request ADD COLUMN IF NOT EXISTS decision_request_id uuid;
CREATE UNIQUE INDEX IF NOT EXISTS trial_ext_one_pending ON commerce.trial_extension_request (workspace) WHERE state = 'pending';

-- 4. Isolated sample workspace, short-lived sample session, milestones & sales lead (DT04, DT05, DT18)
CREATE TABLE IF NOT EXISTS commerce.sample_workspace (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    workspace uuid NOT NULL REFERENCES commerce.workspace (id),
    plan text NOT NULL,
    synthetic_code text NOT NULL,
    dataset jsonb NOT NULL,
    version integer NOT NULL DEFAULT 1,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (workspace, plan)
);

CREATE TABLE IF NOT EXISTS commerce.sample_session (
    token uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    sample_id uuid NOT NULL REFERENCES commerce.sample_workspace (id),
    workspace uuid NOT NULL,
    user_id text NOT NULL,
    plan text NOT NULL,
    permission_version integer NOT NULL DEFAULT 1,
    expires_at timestamptz NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS commerce.trial_milestone_event (
    workspace uuid NOT NULL REFERENCES commerce.workspace (id),
    milestone integer NOT NULL CHECK (milestone BETWEEN 1 AND 5),
    evidence_ref text NOT NULL,
    achieved_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (workspace, milestone)
);

CREATE TABLE IF NOT EXISTS commerce.trial_sales_lead (
    workspace uuid PRIMARY KEY REFERENCES commerce.workspace (id),
    plan text NOT NULL,
    trigger_reason text NOT NULL,
    milestone_count integer NOT NULL DEFAULT 0,
    invite_count integer NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL DEFAULT now()
);

-- 5. P09 Payment/Activation/Refund separation tables & refund approval columns
CREATE TABLE IF NOT EXISTS commerce.activation_queue (
    order_id uuid PRIMARY KEY REFERENCES commerce.orders (id),
    workspace uuid NOT NULL REFERENCES commerce.workspace (id),
    state text NOT NULL CHECK (state IN ('pending', 'activated', 'exception', 'ops_queue', 'refunded')),
    attempts integer NOT NULL DEFAULT 0,
    last_error text,
    lookup_code text NOT NULL,
    next_retry_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS commerce.payment_event_log (
    id bigserial PRIMARY KEY,
    order_id uuid,
    workspace uuid,
    source text,
    reference text,
    event_type text NOT NULL,
    actor text,
    detail jsonb NOT NULL DEFAULT '{}'::jsonb,
    created_at timestamptz NOT NULL DEFAULT now()
);

ALTER TABLE commerce.refund
    ADD COLUMN IF NOT EXISTS proposed_by text,
    ADD COLUMN IF NOT EXISTS approved_by text,
    ADD COLUMN IF NOT EXISTS approved_at timestamptz,
    ADD COLUMN IF NOT EXISTS reason text,
    ADD COLUMN IF NOT EXISTS refund_code text,
    ADD COLUMN IF NOT EXISTS external_status text;
CREATE UNIQUE INDEX IF NOT EXISTS refund_code_uq ON commerce.refund (refund_code) WHERE refund_code IS NOT NULL;

DO $$
DECLARE v_def text;
BEGIN
    SELECT pg_get_constraintdef(oid) INTO v_def
    FROM pg_constraint WHERE conrelid = 'commerce.refund'::regclass AND conname = 'refund_state_check';
    IF v_def IS NOT NULL AND position('refund_pending' IN v_def) = 0 THEN
        ALTER TABLE commerce.refund DROP CONSTRAINT refund_state_check;
        ALTER TABLE commerce.refund ADD CONSTRAINT refund_state_check
            CHECK (state IN ('open', 'done', 'proposed', 'refund_pending', 'refunded'));
    END IF;
END $$;

-- Update order_scope_v1 & settlement_workspace_v1 so C117 and SettlementService see live DB-clock trial state
CREATE OR REPLACE PROCEDURE commerce.order_scope_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE p jsonb := p_params::jsonb;
BEGIN
    OPEN p_result FOR
    SELECT w.*, m.role,
           EXISTS (SELECT 1 FROM commerce.trial t WHERE t.workspace = w.id AND t.converted_order_id IS NULL) AS is_trial,
           EXISTS (SELECT 1 FROM commerce.trial t WHERE t.workspace = w.id AND t.converted_order_id IS NULL
                   AND now() >= coalesce(t.archive_at, t.ends + interval '30 days')) AS trial_archived,
           EXISTS (SELECT 1 FROM commerce.trial t WHERE t.workspace = w.id AND t.converted_order_id IS NULL
                   AND now() >= t.ends AND now() < coalesce(t.archive_at, t.ends + interval '30 days')) AS trial_read_only
    FROM commerce.workspace w
    JOIN commerce.membership m ON w.id = m.workspace
    WHERE w.id = (p->>'wid')::uuid AND m.user_id = p->>'uid'
    FOR UPDATE OF w, m;
END $$;

CREATE OR REPLACE PROCEDURE commerce.settlement_workspace_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE p jsonb := p_params::jsonb;
BEGIN
    OPEN p_result FOR
    SELECT w.*,
           EXISTS (SELECT 1 FROM commerce.trial t WHERE t.workspace = w.id AND t.converted_order_id IS NULL) AS is_trial
    FROM commerce.workspace w
    JOIN commerce.orders o ON o.workspace = w.id
    WHERE o.id = (p->>'id')::uuid
    FOR UPDATE OF w;
END $$;

-- Helper: plan limits per SPEC §7 (Mini 1/2, Basic 1/5, Pro 5/20, Partner 10 clients/10 seats)
CREATE OR REPLACE FUNCTION commerce.plan_limits(p_plan text)
RETURNS TABLE(unit_limit integer, client_limit integer, seat_limit integer)
LANGUAGE sql IMMUTABLE AS $$
    SELECT CASE p_plan
               WHEN 'Mini' THEN 1
               WHEN 'Basic' THEN 1
               WHEN 'Pro' THEN 5
               WHEN 'Partner' THEN 10
               ELSE 1
           END,
           CASE p_plan WHEN 'Partner' THEN 10 ELSE NULL END,
           CASE p_plan
               WHEN 'Mini' THEN 2
               WHEN 'Basic' THEN 5
               WHEN 'Pro' THEN 20
               WHEN 'Partner' THEN 10
               ELSE 2
           END;
$$;

-- Helper: compute workspace trial milestones (0..5) strictly from DB facts (never FE self-report)
CREATE OR REPLACE FUNCTION commerce.trial_milestone_count(p_wid uuid) RETURNS integer
LANGUAGE sql STABLE AS $$
    WITH m1 AS (
        SELECT EXISTS (SELECT 1 FROM commerce.trial_milestone_event WHERE workspace = p_wid AND milestone = 1) AS ok
    ), m2 AS (
        SELECT EXISTS (SELECT 1 FROM commerce.trial_milestone_event WHERE workspace = p_wid AND milestone = 2)
            OR EXISTS (SELECT 1 FROM commerce.unit u JOIN public.tblchungtu_hdr h ON h.mst = u.mst WHERE u.workspace = p_wid)
            OR EXISTS (SELECT 1 FROM commerce.unit u JOIN commerce.cash_entry c ON c.mst = u.mst WHERE u.workspace = p_wid) AS ok
    ), m3 AS (
        SELECT EXISTS (SELECT 1 FROM commerce.trial_milestone_event WHERE workspace = p_wid AND milestone = 3)
            OR EXISTS (SELECT 1 FROM commerce.invitation i WHERE i.workspace = p_wid)
            OR (SELECT count(*) FROM commerce.unit u WHERE u.workspace = p_wid) >= 2 AS ok
    ), m4 AS (
        SELECT EXISTS (SELECT 1 FROM commerce.trial_milestone_event WHERE workspace = p_wid AND milestone = 4)
            OR EXISTS (SELECT 1 FROM commerce.unit u JOIN portal_v2.item_opening o ON o.mst = u.mst WHERE u.workspace = p_wid AND o.confirmed)
            OR EXISTS (SELECT 1 FROM commerce.unit u JOIN portal_v2.opening_lock l ON l.mst = u.mst WHERE u.workspace = p_wid) AS ok
    ), m5 AS (
        SELECT EXISTS (SELECT 1 FROM commerce.trial_milestone_event WHERE workspace = p_wid AND milestone = 5)
            OR EXISTS (SELECT 1 FROM commerce.unit u JOIN portal_v2.work_item w ON w.mst = u.mst WHERE u.workspace = p_wid AND w.category = 'reports') AS ok
    )
    SELECT (CASE WHEN m1.ok THEN 1 ELSE 0 END)
         + (CASE WHEN m2.ok THEN 1 ELSE 0 END)
         + (CASE WHEN m3.ok THEN 1 ELSE 0 END)
         + (CASE WHEN m4.ok THEN 1 ELSE 0 END)
         + (CASE WHEN m5.ok THEN 1 ELSE 0 END)
    FROM m1, m2, m3, m4, m5;
$$;

-- Central DB-clock policy function: single source of truth for T, E, A, permissions, flags, and limits!
CREATE OR REPLACE FUNCTION commerce.trial_status(p_wid uuid) RETURNS jsonb
LANGUAGE plpgsql STABLE AS $$
DECLARE
    w commerce.workspace%rowtype;
    t commerce.trial%rowtype;
    v_has_trial boolean := false;
    v_now timestamptz := now();
    v_archive timestamptz;
    v_state text;
    v_can_write boolean;
    v_can_export boolean;
    v_days integer;
    v_milestones integer := 0;
    v_units integer := 0;
    v_clients integer := 0;
    v_seats integer := 0;
    v_pending_order boolean := false;
BEGIN
    SELECT * INTO w FROM commerce.workspace WHERE id = p_wid;
    IF NOT FOUND THEN RETURN jsonb_build_object('trial', false, 'state', 'missing'); END IF;

    SELECT * INTO t FROM commerce.trial WHERE workspace = p_wid AND converted_order_id IS NULL;
    v_has_trial := FOUND;

    SELECT count(*) INTO v_units FROM commerce.unit WHERE workspace = p_wid;
    v_clients := CASE WHEN w.plan = 'Partner' THEN v_units ELSE 0 END;
    SELECT (SELECT count(*) FROM commerce.membership WHERE workspace = p_wid)
         + (SELECT count(*) FROM commerce.invitation WHERE workspace = p_wid AND accepted_at IS NULL AND expires > v_now)
    INTO v_seats;

    IF NOT v_has_trial THEN
        RETURN jsonb_build_object(
            'trial', false,
            'state', CASE WHEN w.ends IS NULL THEN 'new'
                          WHEN w.ends > v_now THEN 'paid_active'
                          WHEN w.ends + interval '30 days' > v_now THEN 'paid_read_only'
                          ELSE 'paid_archived' END,
            'plan', w.plan,
            'endsAt', w.ends,
            'canWrite', coalesce(w.ends > v_now, false),
            'canExport', coalesce(w.ends + interval '30 days' > v_now, false),
            'watermark', false,
            'simulationOnly', false
        );
    END IF;

    v_archive := coalesce(t.archive_at, t.ends + interval '30 days');
    IF v_now < t.ends THEN
        v_state := 'active';
        v_can_write := true;
        v_can_export := true;
    ELSIF v_now < v_archive THEN
        v_state := 'read_only';
        v_can_write := false;
        v_can_export := true;
    ELSE
        v_state := 'archived';
        v_can_write := false;
        v_can_export := false;
    END IF;

    v_days := greatest(0, ceil(extract(epoch FROM (t.ends - v_now)) / 86400.0)::integer);
    v_milestones := commerce.trial_milestone_count(p_wid);
    -- QA-15: include paid_pending_activation (state='paid' AND period_start IS NULL) as pending order!
    SELECT EXISTS (
        SELECT 1 FROM commerce.orders
        WHERE workspace = p_wid
          AND ((state IN ('pending', 'confirming') AND expires > v_now)
               OR (state = 'paid' AND period_start IS NULL))
    ) INTO v_pending_order;

    RETURN jsonb_build_object(
        'trial', true,
        'state', v_state,
        'plan', t.plan,
        'originalPlan', coalesce(t.original_plan, t.plan),
        'startedAt', t.started_at,
        'endsAt', t.ends,
        'archiveAt', v_archive,
        'daysRemaining', v_days,
        'extended', t.extended_at IS NOT NULL,
        'switched', t.switched_at IS NOT NULL,
        'version', t.version,
        'milestones', v_milestones,
        'milestonesTotal', 5,
        'limits', jsonb_build_object(
            'units', CASE WHEN t.plan = 'Partner' THEN NULL ELSE w.unit_limit END,
            'clients', CASE WHEN t.plan = 'Partner' THEN coalesce(w.client_limit, 10) ELSE NULL END,
            'seats', w.seat_limit
        ),
        'usage', jsonb_build_object(
            'units', CASE WHEN t.plan = 'Partner' THEN NULL ELSE v_units END,
            'clients', CASE WHEN t.plan = 'Partner' THEN v_clients ELSE NULL END,
            'seats', v_seats
        ),
        'canExtend', (v_state = 'active' AND t.extended_at IS NULL),
        'canChangePlan', (v_state = 'active' AND t.switched_at IS NULL AND NOT v_pending_order),
        'canExport', v_can_export,
        'canWrite', v_can_write,
        'watermark', v_can_export,
        'simulationOnly', true
    );
END $$;

CREATE OR REPLACE PROCEDURE commerce.trial_status_v2(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_wid uuid := (p->>'wid')::uuid;
BEGIN
    OPEN p_result FOR SELECT commerce.trial_status(v_wid) AS info;
END $$;

-- Helper: enforce DB-clock E/A write gate on commerce write paths (F-08 R3-17, F-09 R3-21).
CREATE OR REPLACE FUNCTION commerce.assert_trial_writable(p_wid uuid) RETURNS void
LANGUAGE plpgsql STABLE AS $$
DECLARE
    v_st jsonb := commerce.trial_status(p_wid);
BEGIN
    IF coalesce((v_st->>'trial')::boolean, false) THEN
        IF v_st->>'state' = 'read_only' THEN
            PERFORM portal_v2.fail('V0403', 'trial_read_only',
                'Gói dùng thử đã hết hạn ghi dữ liệu. Bạn chỉ còn quyền xem, xuất dữ liệu có dấu hoặc nâng cấp gói.');
        ELSIF v_st->>'state' = 'archived' THEN
            PERFORM portal_v2.fail('V0409', 'trial_expired',
                'Không gian dùng thử đã hết thời hạn lưu trữ. Liên hệ hỗ trợ để được tư vấn.');
        END IF;
    END IF;
END $$;

-- 6. F-04 (R3-07/R3-08): Update C109 (billing_spaces_v1) and C108 (billing_status_v1)
-- C109 trial boolean is strictly EXISTS unconverted trial (converted_order_id IS NULL), NEVER comparing ends dates!
CREATE OR REPLACE PROCEDURE commerce.billing_spaces_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE p jsonb := p_params::jsonb;
BEGIN
    OPEN p_result FOR
    SELECT w.*, m.role,
           EXISTS (SELECT 1 FROM commerce.trial t WHERE t.workspace = w.id AND t.converted_order_id IS NULL) AS trial
    FROM commerce.workspace w
    JOIN commerce.membership m ON w.id = m.workspace
    WHERE m.user_id = (p->>'uid')
    ORDER BY w.name, w.id;
END $$;

CREATE OR REPLACE PROCEDURE commerce.billing_status_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE p jsonb := p_params::jsonb;
BEGIN
    OPEN p_result FOR
    SELECT w.id AS workspace, w.plan, w.ends, m.role,
           EXISTS (SELECT 1 FROM commerce.trial t WHERE t.workspace = w.id AND t.converted_order_id IS NULL) AS trial,
           commerce.trial_status(w.id) AS trial_info
    FROM commerce.unit u
    JOIN commerce.workspace w ON w.id = u.workspace
    JOIN portal_v2.unit_access a ON a.mst = u.mst AND a.user_id = (p->>'uid')
    LEFT JOIN commerce.membership m ON m.workspace = w.id AND m.user_id = (p->>'uid')
    WHERE u.mst = (p->>'mst');
END $$;

-- 7. Update C105 signup_checks_v1, signup_trial_v1 (Partner 10/10 + P06 per-plan identity), signup_notice_v1 (F-05)
CREATE OR REPLACE PROCEDURE commerce.signup_checks_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_norm_mst text := replace(btrim(coalesce(p->>'mst', '')), '-', '');
    v_email text := lower(btrim(coalesce(p->>'email', '')));
    v_plan text := nullif(btrim(coalesce(p->>'plan', '')), '');
BEGIN
    OPEN p_result FOR SELECT
        EXISTS (SELECT 1 FROM public.k_orgs WHERE replace(tax_code, '-', '') = v_norm_mst) AS registered,
        (EXISTS (SELECT 1 FROM commerce.trial WHERE replace(mst, '-', '') = v_norm_mst)
         OR EXISTS (SELECT 1 FROM commerce.trial_unit_relation WHERE normalized_mst = v_norm_mst)) AS tried,
        CASE WHEN v_plan IS NOT NULL THEN
            EXISTS (SELECT 1 FROM commerce.trial_identity_claim
                    WHERE identity_type = 'email' AND identity_key = v_email AND plan = v_plan)
        ELSE
            EXISTS (SELECT 1 FROM commerce.trial WHERE lower(email) = v_email)
        END AS used;
END $$;

-- QA-15: Support trial signup requestId idempotency in signup_lock_v1 & signup_trial_v1
CREATE OR REPLACE PROCEDURE commerce.signup_lock_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_req_id uuid := nullif(btrim(coalesce(p->>'requestId', '')), '')::uuid;
BEGIN
    PERFORM pg_advisory_xact_lock(hashtext('signup:' || (p->>'uid')));
    IF coalesce((p->>'trial')::boolean, false) AND v_req_id IS NOT NULL THEN
        OPEN p_result FOR SELECT workspace FROM commerce.trial WHERE request_id = v_req_id AND user_id = p->>'uid';
        RETURN;
    END IF;
    OPEN p_result FOR SELECT workspace FROM commerce.orders WHERE id = v_req_id AND created_by = p->>'uid';
END $$;

CREATE OR REPLACE PROCEDURE commerce.signup_trial_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_wid uuid := (p->>'wid')::uuid;
    v_plan text := p->>'plan';
    v_mst text := btrim(p->>'mst');
    v_norm_mst text := replace(v_mst, '-', '');
    v_email text := lower(btrim(p->>'email'));
    v_req_id uuid := nullif(btrim(coalesce(p->>'requestId', '')), '')::uuid;
    v_now timestamptz := now();
    v_ends timestamptz := v_now + interval '14 days';
    v_arch timestamptz := v_ends + interval '30 days';
    v_lim record;
    v_existing commerce.trial%rowtype;
BEGIN
    IF v_req_id IS NOT NULL THEN
        SELECT * INTO v_existing FROM commerce.trial WHERE workspace = v_wid AND request_id = v_req_id;
        IF FOUND THEN
            IF v_existing.plan = v_plan AND replace(v_existing.mst, '-', '') = v_norm_mst THEN
                OPEN p_result FOR SELECT 14 AS days;
                RETURN;
            END IF;
            PERFORM portal_v2.fail('V0409', 'request_conflict', 'Mã yêu cầu dùng thử đã được dùng cho nội dung khác.');
        END IF;
    END IF;

    SELECT * INTO v_lim FROM commerce.plan_limits(v_plan);

    UPDATE commerce.workspace
    SET plan = v_plan, begins = v_now, ends = v_ends,
        anchor = extract(day FROM v_now AT TIME ZONE 'Asia/Ho_Chi_Minh')::int,
        unit_limit = v_lim.unit_limit, client_limit = v_lim.client_limit, seat_limit = v_lim.seat_limit
    WHERE id = v_wid;

    INSERT INTO commerce.trial(workspace, user_id, mst, email, plan, original_plan, terms_version, started_at, ends, archive_at, version, request_id)
    VALUES (v_wid, p->>'uid', v_mst, v_email, v_plan, v_plan, p->>'termsVersion', v_now, v_ends, v_arch, 1, v_req_id);

    INSERT INTO commerce.trial_identity_claim(identity_type, identity_key, plan, workspace)
    VALUES ('email', v_email, v_plan, v_wid);

    INSERT INTO commerce.trial_unit_relation(workspace, mst, normalized_mst, relation)
    VALUES (v_wid, v_mst, v_norm_mst, 'primary');

    OPEN p_result FOR SELECT 14 AS days;
END $$;

-- F-05 (R3-09): Exactly ONE T+0 in-app notice at signup; NEVER enqueues into mail_outbox!
CREATE OR REPLACE PROCEDURE commerce.signup_notice_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_wid uuid := (p->>'wid')::uuid;
BEGIN
    INSERT INTO commerce.notice(workspace, event_key, title)
    VALUES (v_wid, 'trial-t0-' || v_wid::text,
            'Bắt đầu dùng thử 14 ngày gói ' || coalesce(p->>'plan', '') || '. Mở không gian mẫu để làm quen.')
    ON CONFLICT DO NOTHING;
    OPEN p_result FOR SELECT true AS notified;
END $$;

-- 8. F-05 (R3-09, R3-10): Block ALL trial mail events from commerce.mail_outbox and queue_next_v1
CREATE OR REPLACE PROCEDURE commerce.mail_enqueue_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_key text := lower(coalesce(p->>'key', ''));
    v_tpl text := upper(coalesce(p->>'template', ''));
    v_data jsonb := coalesce(p->'data', '{}'::jsonb);
BEGIN
    -- F-05: Never enqueue any trial lifecycle notification into mail_outbox!
    IF v_key LIKE 'trial-%' OR v_key LIKE '%-trial-%' OR v_tpl LIKE 'TRIAL%'
       OR coalesce(v_data->>'trial', '') = 'true' OR coalesce(v_data->>'channel', '') = 'trial' THEN
        OPEN p_result FOR SELECT false AS queued;
        RETURN;
    END IF;
    INSERT INTO commerce.mail_outbox(event_key, template, recipient, data, priority, workspace, order_id)
    SELECT p->>'key', p->>'template', p->>'recipient', p->'data', (p->>'priority')::integer,
           nullif(p->>'workspace', '')::uuid, nullif(p->>'order', '')::uuid
    WHERE NOT EXISTS (SELECT FROM commerce.mail_bounce b WHERE b.email = p->>'recipient')
    ON CONFLICT (event_key) DO NOTHING;
    OPEN p_result FOR SELECT found AS queued;
END $$;

-- R3-09 (UAT-9 BUG-06, Human decision 22/12/2026): the notice trigger also writes mail. A trial workspace reads its trial
-- notices and everything about its book request (received, more papers needed, result) in the app only; a paid workspace
-- still gets the mail. Nothing is replayed after a conversion. Mail to the operations team does not come through here.
CREATE OR REPLACE FUNCTION commerce.notice_mail_allowed(p_workspace uuid, p_event_key text) RETURNS boolean
LANGUAGE sql STABLE AS $$
    SELECT p_event_key NOT LIKE 'trial-%' AND NOT (
        (p_event_key LIKE 'book-request-%' OR p_event_key LIKE 'book-info-%'
         OR p_event_key LIKE 'book-approved-%' OR p_event_key LIKE 'book-declined-%')
        AND EXISTS (SELECT 1 FROM commerce.trial t WHERE t.workspace = p_workspace AND t.converted_order_id IS NULL))
$$;
REVOKE EXECUTE ON FUNCTION commerce.notice_mail_allowed(uuid,text) FROM PUBLIC;
DROP TRIGGER IF EXISTS queue_notice ON commerce.notice;
CREATE TRIGGER queue_notice AFTER INSERT ON commerce.notice FOR EACH ROW
    WHEN (commerce.notice_mail_allowed(NEW.workspace, NEW.event_key)) EXECUTE FUNCTION commerce.enqueue_notice();

-- F-05: 7 in-app trial milestones (T+0, T+3, T+7, E-3, E-1, E+3, E+25), zero mail_outbox writes!
CREATE OR REPLACE PROCEDURE commerce.trial_notices_v2(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := coalesce(nullif(p_params, ''), '{}')::jsonb;
    v_now timestamptz := coalesce(nullif(p->>'now', '')::timestamptz, now());
    v_t record;
    v_has_voucher boolean;
    v_emitted integer := 0;
BEGIN
    FOR v_t IN
        SELECT t.workspace, t.plan, t.started_at, t.ends, coalesce(t.archive_at, t.ends + interval '30 days') AS arch
        FROM commerce.trial t
        WHERE t.converted_order_id IS NULL
          AND (NOT (p ? 'wid') OR t.workspace = (p->>'wid')::uuid)
    LOOP
        -- 1. T+0
        INSERT INTO commerce.notice(workspace, event_key, title)
        VALUES (v_t.workspace, 'trial-t0-' || v_t.workspace::text,
                'Bắt đầu dùng thử 14 ngày gói ' || v_t.plan || '. Mở không gian mẫu để làm quen.')
        ON CONFLICT DO NOTHING;
        IF FOUND THEN v_emitted := v_emitted + 1; END IF;

        -- 2. T+3 (only if no real posted voucher yet)
        IF v_now >= v_t.started_at + interval '3 days' THEN
            SELECT EXISTS (SELECT 1 FROM commerce.unit u JOIN public.tblchungtu_hdr h ON h.mst = u.mst WHERE u.workspace = v_t.workspace)
                OR EXISTS (SELECT 1 FROM commerce.unit u JOIN commerce.cash_entry c ON c.mst = u.mst WHERE u.workspace = v_t.workspace)
            INTO v_has_voucher;
            IF NOT v_has_voucher THEN
                INSERT INTO commerce.notice(workspace, event_key, title)
                VALUES (v_t.workspace, 'trial-t3-' || v_t.workspace::text,
                        'Gợi ý ngày thứ 3: lập chứng từ thật đầu tiên trong không gian làm việc.')
                ON CONFLICT DO NOTHING;
                IF FOUND THEN v_emitted := v_emitted + 1; END IF;
            END IF;
        END IF;

        -- 3. T+7
        IF v_now >= v_t.started_at + interval '7 days' THEN
            INSERT INTO commerce.notice(workspace, event_key, title)
            VALUES (v_t.workspace, 'trial-t7-' || v_t.workspace::text,
                    'Tổng kết tuần đầu dùng thử: kiểm tra tiến độ 5 mốc thiết lập.')
            ON CONFLICT DO NOTHING;
            IF FOUND THEN v_emitted := v_emitted + 1; END IF;
        END IF;

        -- 4. E-3 (relative to current E; anchored so extension updates schedule cleanly without re-emitting)
        IF v_now >= v_t.ends - interval '3 days' AND v_now < v_t.ends THEN
            INSERT INTO commerce.notice(workspace, event_key, title, expected_end)
            VALUES (v_t.workspace, 'trial-e-3-' || v_t.workspace::text,
                    'Còn 3 ngày dùng thử. Chọn chu kỳ 6 tháng (giảm 5%) hoặc 12 tháng (giảm 10%) để giữ không gian.', v_t.ends)
            ON CONFLICT DO NOTHING;
            IF FOUND THEN v_emitted := v_emitted + 1; END IF;
        END IF;

        -- 5. E-1
        IF v_now >= v_t.ends - interval '1 day' AND v_now < v_t.ends THEN
            INSERT INTO commerce.notice(workspace, event_key, title, expected_end)
            VALUES (v_t.workspace, 'trial-e-1-' || v_t.workspace::text,
                    'Còn 1 ngày dùng thử. Mua gói hoặc gửi yêu cầu gia hạn 7 ngày để không gián đoạn.', v_t.ends)
            ON CONFLICT DO NOTHING;
            IF FOUND THEN v_emitted := v_emitted + 1; END IF;
        END IF;

        -- 6. E+3
        IF v_now >= v_t.ends + interval '3 days' AND v_now < v_t.arch THEN
            INSERT INTO commerce.notice(workspace, event_key, title, expected_end)
            VALUES (v_t.workspace, 'trial-e+3-' || v_t.workspace::text,
                    'Gói dùng thử đã chuyển chỉ đọc. Bạn vẫn có thể xem, xuất dữ liệu hoặc mua gói để khôi phục ghi sổ.', v_t.ends)
            ON CONFLICT DO NOTHING;
            IF FOUND THEN v_emitted := v_emitted + 1; END IF;
        END IF;

        -- 7. E+25 (5 days before A: states access loss date clearly, never claims deletion — Q04/DT12)
        IF v_now >= v_t.ends + interval '25 days' AND v_now < v_t.arch THEN
            INSERT INTO commerce.notice(workspace, event_key, title, expected_end)
            VALUES (v_t.workspace, 'trial-e+25-' || v_t.workspace::text,
                    'Còn 5 ngày để xuất dữ liệu trước khi khóa truy cập ngày ' || to_char(v_t.arch AT TIME ZONE 'Asia/Ho_Chi_Minh', 'DD/MM/YYYY') || '.', v_t.ends)
            ON CONFLICT DO NOTHING;
            IF FOUND THEN v_emitted := v_emitted + 1; END IF;
        END IF;
    END LOOP;

    OPEN p_result FOR SELECT v_emitted AS emitted;
END $$;

-- Update settlement_notices_v1 (F-05, R3-09, R3-10, F-10/Q06):
-- Skip unconverted trials from paid renew-* notices; emit trial in-app notices via trial_notices_v2!
CREATE OR REPLACE PROCEDURE commerce.settlement_notices_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_cur refcursor := 'trial_notice_cur';
BEGIN
    -- Paid workspaces ONLY (unconverted trials strictly excluded — F-05/R3-09/R3-10; Q06 paid schedule preserved!)
    WITH due AS (
        SELECT w.*, ceil(extract(epoch FROM (w.ends - now())) / 86400)::int AS days
        FROM commerce.workspace w
        WHERE w.ends IS NOT NULL
          AND NOT EXISTS (SELECT 1 FROM commerce.trial t WHERE t.workspace = w.id AND t.converted_order_id IS NULL)
    )
    INSERT INTO commerce.notice(workspace, event_key, title, expected_end, order_id)
    SELECT id, 'renew-' || extract(epoch FROM ends) || '-' || days,
        CASE WHEN days > 0 THEN 'Gói còn ' || days || ' ngày. Kiểm tra đơn gia hạn.'
             WHEN days = 0 THEN 'Gói đã đến hạn. Kiểm tra quyền ghi sổ và gia hạn.'
             ELSE 'Gói đã hết hạn ' || abs(days) || ' ngày. Kiểm tra quyền xuất dữ liệu và gia hạn.' END,
        ends,
        (SELECT o.id FROM commerce.orders o WHERE o.workspace = due.id AND o.state = 'pending' AND o.expires > now() ORDER BY o.accepted_at DESC LIMIT 1)
    FROM due
    WHERE days IN (15, 7, 1, -7, -greatest(0, coalesce((p->>'days')::int, 30) - 7), -coalesce((p->>'days')::int, 30))
       OR (days = 0 AND ends <= now())
    ON CONFLICT DO NOTHING;

    -- Emit 7 in-app trial notices (never touches mail_outbox)
    CALL commerce.trial_notices_v2(p_params, v_cur);
    CLOSE v_cur;

    -- Expire pending orders & order reminders
    WITH gone AS (UPDATE commerce.orders SET state = 'expired' WHERE state = 'pending' AND allocated = 0 AND expires <= now() RETURNING id, workspace)
    INSERT INTO commerce.notice(workspace, event_key, title, order_id)
    SELECT workspace, 'expired-' || id, 'Đơn đã hết hạn thanh toán', id FROM gone ON CONFLICT DO NOTHING;

    INSERT INTO commerce.notice(workspace, event_key, title, order_id)
    SELECT workspace, 'reminder-' || id, 'Đơn sắp hết hạn thanh toán', id FROM commerce.orders o
    WHERE state = 'pending' AND allocated = 0 AND expires > now() AND expires <= now() + interval '12 hours'
      AND NOT EXISTS (SELECT 1 FROM commerce.payment_claim c WHERE c.order_id = o.id)
    ON CONFLICT DO NOTHING;

    INSERT INTO commerce.notice(workspace, event_key, title, order_id)
    SELECT workspace, 'activation-delay-' || id, 'Đã nhận tiền, dịch vụ đang khởi tạo lâu hơn dự kiến', id FROM commerce.orders
    WHERE state = 'paid' AND period_start IS NULL AND paid_at < now() - interval '15 minutes'
      AND (effective_at IS NULL OR effective_at < now() - interval '15 minutes')
    ON CONFLICT DO NOTHING;

    -- Skip any stale trial rows accidentally in mail_outbox (F-05 R3-10 defense-in-depth; valid states: queued/sent/failed/skipped)
    UPDATE commerce.mail_outbox SET state = 'skipped', last_error = 'trial mail disabled (F-05)'
    WHERE state = 'queued' AND (lower(event_key) LIKE 'trial-%' OR upper(template) LIKE 'TRIAL%');

    OPEN p_result FOR SELECT true AS checked;
END $$;

-- 9. F-01 (R3-01, R3-02): Customer trial extension request + auto-approve (>=2 milestones) & Ops decision (shared lock!)
CREATE OR REPLACE PROCEDURE commerce.trial_extend_v2(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_wid uuid := (p->>'wid')::uuid;
    v_uid text := p->>'uid';
    v_req_id uuid := (p->>'requestId')::uuid;
    v_expected_ver integer := (p->>'version')::integer;
    v_t commerce.trial%rowtype;
    v_ext commerce.trial_extension_request%rowtype;
    v_milestones integer;
    v_new_ends timestamptz;
    v_new_arch timestamptz;
    v_ext_id uuid;
BEGIN
    -- Verify owner/billing permission
    IF NOT EXISTS (SELECT 1 FROM commerce.membership WHERE workspace = v_wid AND user_id = v_uid AND role IN ('owner', 'billing')) THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Chỉ chủ không gian hoặc người thanh toán được yêu cầu gia hạn dùng thử.');
    END IF;

    -- Deterministic lock order shared with trial_extension_decide_v1: workspace -> trial -> extension_request
    PERFORM 1 FROM commerce.workspace WHERE id = v_wid FOR UPDATE;
    SELECT * INTO v_t FROM commerce.trial WHERE workspace = v_wid FOR UPDATE;
    IF NOT FOUND OR v_t.converted_order_id IS NOT NULL THEN
        PERFORM portal_v2.fail('V0409', 'trial_expired', 'Không gian không còn ở trạng thái dùng thử.');
    END IF;

    -- Idempotency check by (workspace, request_id)
    SELECT * INTO v_ext FROM commerce.trial_extension_request WHERE workspace = v_wid AND request_id = v_req_id FOR UPDATE;
    IF FOUND THEN
        OPEN p_result FOR SELECT CASE WHEN v_ext.state = 'approved' THEN 200 ELSE 202 END AS http_status,
            v_ext.id::text AS id, v_ext.id::text AS "requestId", v_ext.state, (v_ext.state = 'approved') AS extended,
            v_t.ends AS "endsAt", v_t.archive_at AS "archiveAt", v_t.version;
        RETURN;
    END IF;

    IF now() >= v_t.ends THEN
        -- Close any stale pending requests when E reached (P07)
        UPDATE commerce.trial_extension_request SET state = 'closed', updated_at = now() WHERE workspace = v_wid AND state = 'pending';
        PERFORM portal_v2.fail('V0409', 'trial_expired', 'Đã quá hạn E, không thể gia hạn dùng thử.');
    END IF;
    IF v_t.extended_at IS NOT NULL THEN
        PERFORM portal_v2.fail('V0409', 'extension_used', 'Không gian đã sử dụng lượt gia hạn dùng thử 7 ngày.');
    END IF;
    IF v_t.version IS DISTINCT FROM v_expected_ver THEN
        PERFORM portal_v2.fail('V0409', 'version_conflict', 'Trạng thái dùng thử đã thay đổi. Tải lại trước khi thao tác.');
    END IF;

    v_milestones := commerce.trial_milestone_count(v_wid);

    IF v_milestones >= 2 THEN
        -- Auto-approve +7 days atomically (F-01, R3-02)
        v_new_ends := v_t.ends + interval '7 days';
        v_new_arch := v_new_ends + interval '30 days';

        -- Close any existing pending request so Ops cannot double-extend!
        UPDATE commerce.trial_extension_request
        SET state = 'closed', decision_reason = 'Hệ thống đã tự xét gia hạn 7 ngày.', updated_at = now()
        WHERE workspace = v_wid AND state = 'pending';

        INSERT INTO commerce.trial_extension_request(
            workspace, requested_by, request_id, milestone_count, state, auto_approved, decided_by, decided_at, decision_reason
        ) VALUES (
            v_wid, v_uid, v_req_id, v_milestones, 'approved', true, 'system', now(), 'Đạt từ 2 mốc dùng thử'
        ) RETURNING id INTO v_ext_id;

        UPDATE commerce.trial
        SET ends = v_new_ends, archive_at = v_new_arch, extended_at = now(), version = version + 1
        WHERE workspace = v_wid;
        UPDATE commerce.workspace SET ends = v_new_ends WHERE id = v_wid;

        -- Update expected_end on future schedule (already emitted notices are never re-emitted)
        DELETE FROM commerce.notice WHERE workspace = v_wid AND event_key IN ('trial-e-3-' || v_wid::text, 'trial-e-1-' || v_wid::text)
          AND expected_end IS NOT NULL AND expected_end < v_new_ends AND false; -- keep emitted history intact

        OPEN p_result FOR SELECT 200 AS http_status, v_ext_id::text AS id, v_ext_id::text AS "requestId", 'approved'::text AS state,
            true AS extended, v_new_ends AS "endsAt", v_new_arch AS "archiveAt", (v_t.version + 1) AS version;
    ELSE
        -- Below 2 milestones -> create at most 1 pending request, return 202 Accepted (DT06, F-01)
        SELECT * INTO v_ext FROM commerce.trial_extension_request WHERE workspace = v_wid AND state = 'pending' FOR UPDATE;
        IF FOUND THEN
            OPEN p_result FOR SELECT 202 AS http_status, v_ext.id::text AS id, v_ext.id::text AS "requestId", 'pending'::text AS state,
                false AS extended, v_t.ends AS "endsAt", v_t.archive_at AS "archiveAt", v_t.version;
            RETURN;
        END IF;
        INSERT INTO commerce.trial_extension_request(workspace, requested_by, request_id, milestone_count, state)
        VALUES (v_wid, v_uid, v_req_id, v_milestones, 'pending')
        RETURNING id INTO v_ext_id;

        OPEN p_result FOR SELECT 202 AS http_status, v_ext_id::text AS id, v_ext_id::text AS "requestId", 'pending'::text AS state,
            false AS extended, v_t.ends AS "endsAt", v_t.archive_at AS "archiveAt", v_t.version;
    END IF;
END $$;

-- QA-01: GET /api/commerce/ops/trial-extensions (Ops list guarded by trial.extend.approve + scope_workspace)
CREATE OR REPLACE PROCEDURE commerce.trial_extension_list_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_uid text := p->>'uid';
    v_state text := nullif(lower(btrim(coalesce(p->>'state', ''))), '');
    v_perm record;
BEGIN
    SELECT * INTO v_perm FROM commerce.staff_permission WHERE user_id = v_uid AND permission = 'trial.extend.approve';
    IF NOT FOUND THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Cần quyền Ops trial.extend.approve để xem danh sách gia hạn dùng thử.');
    END IF;

    OPEN p_result FOR
    SELECT r.id::text AS id, r.workspace::text AS workspace, w.name AS "workspaceName",
           t.plan, r.milestone_count AS milestones, t.ends AS "endsAt",
           r.state, r.version, r.created_at AS "createdAt"
    FROM commerce.trial_extension_request r
    JOIN commerce.workspace w ON w.id = r.workspace
    JOIN commerce.trial t ON t.workspace = r.workspace
    WHERE (v_perm.scope_workspace IS NULL OR r.workspace = v_perm.scope_workspace)
      AND (v_state IS NULL OR r.state = v_state)
    ORDER BY (r.state = 'pending') DESC, r.created_at DESC;
END $$;

-- F-01 (R3-01, R3-02, QA-15): Dedicated Ops trial extension decision with requestId idempotency!
-- C124/C125 remain customer tickets and NEVER touch this table.
CREATE OR REPLACE PROCEDURE commerce.trial_extension_decide_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_ext_id uuid := (p->>'id')::uuid;
    v_uid text := p->>'uid';
    v_req_id uuid := nullif(btrim(coalesce(p->>'requestId', '')), '')::uuid;
    v_decision text := lower(btrim(coalesce(p->>'decision', '')));
    v_reason text := btrim(coalesce(p->>'reason', ''));
    v_expected_ver integer := (p->>'version')::integer;
    v_ext commerce.trial_extension_request%rowtype;
    v_t commerce.trial%rowtype;
    v_perm record;
    v_new_ends timestamptz;
    v_new_arch timestamptz;
BEGIN
    IF v_decision NOT IN ('approve', 'reject') OR length(v_reason) NOT BETWEEN 1 AND 500 THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Chọn approve/reject và nhập lý do 1–500 ký tự.');
    END IF;

    -- Verify dedicated Ops permission trial.extend.approve
    SELECT * INTO v_perm FROM commerce.staff_permission WHERE user_id = v_uid AND permission = 'trial.extend.approve';
    IF NOT FOUND THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Cần quyền Ops trial.extend.approve để quyết định gia hạn dùng thử.');
    END IF;

    -- Look up workspace first so we acquire exact same lock order: workspace -> trial -> extension_request (R3-02!)
    SELECT * INTO v_ext FROM commerce.trial_extension_request WHERE id = v_ext_id;
    IF NOT FOUND THEN
        PERFORM portal_v2.fail('V0404', 'not_found', 'Không tìm thấy yêu cầu gia hạn dùng thử.');
    END IF;
    IF v_perm.scope_workspace IS NOT NULL AND v_perm.scope_workspace <> v_ext.workspace THEN
        PERFORM portal_v2.fail('V0404', 'not_found', 'Không tìm thấy yêu cầu gia hạn trong phạm vi được giao.');
    END IF;

    PERFORM 1 FROM commerce.workspace WHERE id = v_ext.workspace FOR UPDATE;
    SELECT * INTO v_t FROM commerce.trial WHERE workspace = v_ext.workspace FOR UPDATE;
    SELECT * INTO v_ext FROM commerce.trial_extension_request WHERE id = v_ext_id FOR UPDATE;

    -- QA-15: Idempotent replay by decision_request_id
    IF v_req_id IS NOT NULL AND v_ext.decision_request_id = v_req_id THEN
        IF v_ext.decided_by = v_uid AND v_ext.decision_reason = v_reason
           AND ((v_decision = 'approve' AND v_ext.state = 'approved') OR (v_decision = 'reject' AND v_ext.state = 'rejected')) THEN
            OPEN p_result FOR SELECT v_ext_id::text AS id, v_ext.state, v_ext.version,
                v_t.ends AS "endsAt", v_t.archive_at AS "archiveAt";
            RETURN;
        END IF;
        PERFORM portal_v2.fail('V0409', 'request_conflict', 'Mã yêu cầu quyết định đã dùng cho nội dung khác.');
    END IF;

    IF v_ext.state <> 'pending' THEN
        PERFORM portal_v2.fail('V0409', 'version_conflict', 'Yêu cầu gia hạn đã được xử lý hoặc đóng.');
    END IF;
    IF v_ext.version IS DISTINCT FROM v_expected_ver THEN
        PERFORM portal_v2.fail('V0409', 'version_conflict', 'Phiên bản yêu cầu đã thay đổi.');
    END IF;
    IF v_t.converted_order_id IS NOT NULL OR now() >= v_t.ends OR v_t.extended_at IS NOT NULL THEN
        UPDATE commerce.trial_extension_request SET state = 'closed', updated_at = now() WHERE id = v_ext_id;
        PERFORM portal_v2.fail('V0409', CASE WHEN v_t.extended_at IS NOT NULL THEN 'extension_used' ELSE 'trial_expired' END,
            'Không gian đã hết hạn, đã mua gói hoặc đã dùng lượt gia hạn.');
    END IF;

    IF v_decision = 'approve' THEN
        v_new_ends := v_t.ends + interval '7 days';
        v_new_arch := v_new_ends + interval '30 days';
        UPDATE commerce.trial
        SET ends = v_new_ends, archive_at = v_new_arch, extended_at = now(), version = version + 1
        WHERE workspace = v_ext.workspace;
        UPDATE commerce.workspace SET ends = v_new_ends WHERE id = v_ext.workspace;
        UPDATE commerce.trial_extension_request
        SET state = 'approved', decided_by = v_uid, decided_at = now(), decision_reason = v_reason,
            decision_request_id = v_req_id, version = version + 1, updated_at = now()
        WHERE id = v_ext_id;
    ELSE
        v_new_ends := v_t.ends;
        v_new_arch := v_t.archive_at;
        UPDATE commerce.trial_extension_request
        SET state = 'rejected', decided_by = v_uid, decided_at = now(), decision_reason = v_reason,
            decision_request_id = v_req_id, version = version + 1, updated_at = now()
        WHERE id = v_ext_id;
    END IF;

    INSERT INTO commerce.ops_log(actor, action, ref, detail)
    VALUES (v_uid, 'trial.extension.' || v_decision, v_ext_id::text,
            jsonb_build_object('workspace', v_ext.workspace, 'reason', v_reason, 'endsAt', v_new_ends));

    OPEN p_result FOR SELECT v_ext_id::text AS id,
        CASE WHEN v_decision = 'approve' THEN 'approved' ELSE 'rejected' END AS state,
        (v_ext.version + 1) AS version, v_new_ends AS "endsAt", v_new_arch AS "archiveAt";
END $$;

-- 10. Trial plan switch (max once, keeps T/E/data, checks limits per dimension, Mini<->enterprise block & requestId idempotency)
CREATE OR REPLACE PROCEDURE commerce.trial_plan_v2(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_wid uuid := (p->>'wid')::uuid;
    v_uid text := p->>'uid';
    v_req_id uuid := nullif(btrim(coalesce(p->>'requestId', '')), '')::uuid;
    v_target text := btrim(coalesce(p->>'plan', ''));
    v_expected_ver integer := (p->>'version')::integer;
    v_t commerce.trial%rowtype;
    v_w commerce.workspace%rowtype;
    v_lim record;
    v_units integer;
    v_seats integer;
    v_issues jsonb := '[]'::jsonb;
    v_has_household boolean;
    v_has_enterprise boolean;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM commerce.membership WHERE workspace = v_wid AND user_id = v_uid AND role IN ('owner', 'billing')) THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Chỉ chủ không gian hoặc người thanh toán được đổi gói dùng thử.');
    END IF;
    IF v_target NOT IN ('Mini', 'Basic', 'Pro', 'Partner') THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Chọn gói Mini, Basic, Pro hoặc Partner.');
    END IF;

    SELECT * INTO v_w FROM commerce.workspace WHERE id = v_wid FOR UPDATE;
    SELECT * INTO v_t FROM commerce.trial WHERE workspace = v_wid FOR UPDATE;
    IF NOT FOUND OR v_t.converted_order_id IS NOT NULL THEN
        PERFORM portal_v2.fail('V0409', 'trial_expired', 'Không gian không còn ở trạng thái dùng thử.');
    END IF;

    -- QA-15: Idempotent replay by plan_request_id
    IF v_req_id IS NOT NULL AND v_t.plan_request_id = v_req_id THEN
        IF v_t.plan = v_target THEN
            OPEN p_result FOR SELECT commerce.trial_status(v_wid) AS "trialInfo";
            RETURN;
        END IF;
        PERFORM portal_v2.fail('V0409', 'request_conflict', 'Mã yêu cầu đổi gói đã dùng cho gói khác.');
    END IF;

    IF now() >= v_t.ends THEN
        PERFORM portal_v2.fail('V0409', 'trial_expired', 'Đã hết hạn dùng thử, không thể đổi gói.');
    END IF;
    IF v_t.switched_at IS NOT NULL THEN
        PERFORM portal_v2.fail('V0409', 'plan_change_used', 'Mỗi không gian dùng thử chỉ được đổi gói tối đa một lần.');
    END IF;
    IF v_t.plan = v_target THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Không gian đang ở gói ' || v_target || '.');
    END IF;
    IF v_t.version IS DISTINCT FROM v_expected_ver THEN
        PERFORM portal_v2.fail('V0409', 'version_conflict', 'Trạng thái dùng thử đã thay đổi.');
    END IF;
    IF EXISTS (SELECT 1 FROM commerce.orders WHERE workspace = v_wid
               AND ((state IN ('pending', 'confirming') AND expires > now()) OR (state = 'paid' AND period_start IS NULL))) THEN
        PERFORM portal_v2.fail('V0409', 'order_pending', 'Đang có đơn hàng chờ thanh toán hoặc chờ kích hoạt. Xử lý đơn trước khi đổi gói dùng thử.');
    END IF;

    -- P06 & R3-18: Never auto-convert between Mini (household) and enterprise/sme books without approved mapping!
    SELECT EXISTS (SELECT 1 FROM commerce.unit WHERE workspace = v_wid AND mode = 'household'),
           EXISTS (SELECT 1 FROM commerce.unit WHERE workspace = v_wid AND mode <> 'household')
    INTO v_has_household, v_has_enterprise;

    IF (v_t.plan = 'Mini' AND v_target <> 'Mini' AND v_has_household)
       OR (v_t.plan <> 'Mini' AND v_target = 'Mini' AND v_has_enterprise) THEN
        PERFORM portal_v2.fail('V0409', 'mode_incompatible',
            'Không thể tự chuyển giữa mô hình sổ hộ kinh doanh Mini và sổ doanh nghiệp khi chưa có ánh xạ được duyệt.');
    END IF;

    -- Check target plan identity claim (DT03/P06)
    IF EXISTS (SELECT 1 FROM commerce.trial_identity_claim
               WHERE identity_type = 'email' AND identity_key = lower(v_t.email) AND plan = v_target AND workspace <> v_wid) THEN
        PERFORM portal_v2.fail('V0409', 'trial_already_used', 'Email này đã dùng thử gói ' || v_target || '.');
    END IF;

    -- Check live usage (units/clients + seats including active invitations, excluding sample) against target plan limits (DT09)
    SELECT * INTO v_lim FROM commerce.plan_limits(v_target);
    SELECT count(*) INTO v_units FROM commerce.unit WHERE workspace = v_wid;
    SELECT (SELECT count(*) FROM commerce.membership WHERE workspace = v_wid)
         + (SELECT count(*) FROM commerce.invitation WHERE workspace = v_wid AND accepted_at IS NULL AND expires > now())
    INTO v_seats;

    IF v_units > v_lim.unit_limit THEN
        v_issues := v_issues || jsonb_build_object(
            'dimension', CASE WHEN v_target = 'Partner' THEN 'clients' ELSE 'units' END,
            'used', v_units, 'limit', v_lim.unit_limit);
    END IF;
    IF v_seats > v_lim.seat_limit THEN
        v_issues := v_issues || jsonb_build_object(
            'dimension', 'seats', 'used', v_seats, 'limit', v_lim.seat_limit);
    END IF;

    IF jsonb_array_length(v_issues) > 0 THEN
        PERFORM portal_v2.fail_issues('V0409', 'limit_exceeded',
            'Mức sử dụng hiện tại vượt hạn mức của gói ' || v_target || '. Dữ liệu và lượt đổi gói được giữ nguyên.', v_issues);
    END IF;

    -- Record claim for target plan, keep T/E/data/mode/extension history unchanged (DT08)
    INSERT INTO commerce.trial_identity_claim(identity_type, identity_key, plan, workspace)
    VALUES ('email', lower(v_t.email), v_target, v_wid) ON CONFLICT DO NOTHING;

    UPDATE commerce.workspace
    SET plan = v_target, unit_limit = v_lim.unit_limit, client_limit = v_lim.client_limit, seat_limit = v_lim.seat_limit
    WHERE id = v_wid;

    UPDATE commerce.trial
    SET plan = v_target, switched_at = now(), plan_request_id = v_req_id, version = version + 1
    WHERE workspace = v_wid;

    OPEN p_result FOR SELECT commerce.trial_status(v_wid) AS "trialInfo";
END $$;

-- 11. Trial progress & Pro/Partner sales lead (DT05, DT18, QA-11)
CREATE OR REPLACE PROCEDURE commerce.trial_progress_v2(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_wid uuid := (p->>'wid')::uuid;
    v_uid text := p->>'uid';
    v_st jsonb;
    v_milestones integer;
    v_posted integer;
    v_reports integer;
    v_invites integer;
    v_plan text;
    v_m1 boolean; v_m2 boolean; v_m3 boolean; v_m4 boolean; v_m5 boolean;
    v_items jsonb;
    v_next_step text;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM commerce.membership WHERE workspace = v_wid AND user_id = v_uid) THEN
        PERFORM portal_v2.fail('V0404', 'not_found', 'Không tìm thấy không gian làm việc.');
    END IF;

    v_st := commerce.trial_status(v_wid);
    v_plan := coalesce(v_st->>'plan', '');
    v_milestones := coalesce((v_st->>'milestones')::integer, 0);

    SELECT coalesce((SELECT count(*) FROM commerce.unit u JOIN public.tblchungtu_hdr h ON h.mst = u.mst WHERE u.workspace = v_wid), 0)
         + coalesce((SELECT count(*) FROM commerce.unit u JOIN commerce.cash_entry c ON c.mst = u.mst WHERE u.workspace = v_wid), 0)
    INTO v_posted;
    SELECT count(*) INTO v_reports FROM commerce.unit u JOIN portal_v2.work_item w ON w.mst = u.mst
    WHERE u.workspace = v_wid AND w.category = 'reports';
    SELECT count(DISTINCT lower(email)) INTO v_invites FROM commerce.invitation WHERE workspace = v_wid;

    v_m1 := EXISTS (SELECT 1 FROM commerce.trial_milestone_event WHERE workspace = v_wid AND milestone = 1)
         OR EXISTS (SELECT 1 FROM commerce.sample_session WHERE workspace = v_wid);
    v_m2 := EXISTS (SELECT 1 FROM commerce.trial_milestone_event WHERE workspace = v_wid AND milestone = 2)
         OR EXISTS (SELECT 1 FROM commerce.unit u JOIN portal_v2.item i ON i.mst = u.mst WHERE u.workspace = v_wid)
         OR EXISTS (SELECT 1 FROM commerce.unit u JOIN public.tblkhachhang_nhacungcap p2 ON p2.mst = u.mst WHERE u.workspace = v_wid);
    v_m3 := EXISTS (SELECT 1 FROM commerce.trial_milestone_event WHERE workspace = v_wid AND milestone = 3)
         OR v_posted > 0;
    v_m4 := EXISTS (SELECT 1 FROM commerce.trial_milestone_event WHERE workspace = v_wid AND milestone = 4)
         OR v_reports > 0;
    v_m5 := EXISTS (SELECT 1 FROM commerce.trial_milestone_event WHERE workspace = v_wid AND milestone = 5)
         OR v_invites > 0
         OR EXISTS (SELECT 1 FROM commerce.unit u JOIN portal_v2.opening_log ol ON ol.mst = u.mst WHERE u.workspace = v_wid);

    v_items := jsonb_build_array(
        jsonb_build_object('key', 'sample', 'label', 'Mở không gian dữ liệu mẫu', 'done', v_m1, 'at', NULL),
        jsonb_build_object('key', 'catalog', 'label', 'Tạo danh mục vật tư hoặc đối tác', 'done', v_m2, 'at', NULL),
        jsonb_build_object('key', 'voucher', 'label', 'Ghi sổ chứng từ đầu tiên', 'done', v_m3, 'at', NULL),
        jsonb_build_object('key', 'report', 'label', 'Xem hoặc lưu báo cáo kế toán', 'done', v_m4, 'at', NULL),
        jsonb_build_object('key', 'team', 'label', 'Mời thành viên hoặc chốt số dư đầu kỳ', 'done', v_m5, 'at', NULL)
    );

    v_next_step := CASE
        WHEN NOT v_m1 THEN 'Mở không gian dữ liệu mẫu để làm quen nhanh.'
        WHEN NOT v_m2 THEN 'Thêm vật tư hoặc đối tác đầu tiên vào danh mục.'
        WHEN NOT v_m3 THEN 'Lập và ghi sổ chứng từ đầu tiên.'
        WHEN NOT v_m4 THEN 'Mở Báo cáo để đối chiếu sổ sách.'
        WHEN NOT v_m5 THEN 'Mời thành viên cùng làm việc hoặc xác nhận số dư đầu kỳ.'
        ELSE 'Bạn đã hoàn tất 5/5 mốc dùng thử. Chọn gói phù hợp để chuyển sang dùng chính thức.'
    END;

    -- DT18: Create single internal sales lead for Pro/Partner at >=3 milestones or >=3 distinct invites (ZERO ledger data!)
    IF coalesce((v_st->>'trial')::boolean, false) AND v_plan IN ('Pro', 'Partner')
       AND (v_milestones >= 3 OR v_invites >= 3) THEN
        INSERT INTO commerce.trial_sales_lead(workspace, plan, trigger_reason, milestone_count, invite_count)
        VALUES (v_wid, v_plan, CASE WHEN v_milestones >= 3 THEN 'milestones_3' ELSE 'invites_3' END, v_milestones, v_invites)
        ON CONFLICT (workspace) DO NOTHING;
    END IF;

    OPEN p_result FOR SELECT v_milestones AS milestones, 5 AS "milestonesTotal", 5 AS "totalMilestones",
        v_items AS items, v_posted AS "vouchersPosted", v_posted AS "postedVouchers",
        v_reports AS "viewedReports", v_invites AS "invitedPeople",
        v_next_step AS "nextStep", v_st AS "trialInfo",
        EXISTS (SELECT 1 FROM commerce.trial_sales_lead WHERE workspace = v_wid) AS "leadCreated";
END $$;

-- 12. Sample workspace provisioning (DT04: idempotent 1 set per workspace/plan, isolated synthetic IDs, never enters real ledger!)
CREATE OR REPLACE PROCEDURE commerce.trial_sample_v2(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_wid uuid := (p->>'wid')::uuid;
    v_uid text := p->>'uid';
    v_w commerce.workspace%rowtype;
    v_sample commerce.sample_workspace%rowtype;
    v_dataset jsonb;
    v_token uuid;
    v_exp timestamptz := now() + interval '2 hours';
BEGIN
    IF NOT EXISTS (SELECT 1 FROM commerce.membership WHERE workspace = v_wid AND user_id = v_uid) THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Không có quyền mở không gian mẫu.');
    END IF;
    SELECT * INTO v_w FROM commerce.workspace WHERE id = v_wid;
    IF NOT FOUND OR v_w.plan IS NULL THEN
        PERFORM portal_v2.fail('V0404', 'not_found', 'Không gian chưa có gói.');
    END IF;

    -- Build isolated synthetic dataset per plan (SPEC §7)
    v_dataset := CASE v_w.plan
        WHEN 'Mini' THEN jsonb_build_object('label', 'Hộ bán lẻ mẫu (1 tháng)', 'units', jsonb_build_array(
            jsonb_build_object('mst', 'SAMPLE-MINI-01', 'name', 'Hộ kinh doanh Minh Anh (Mẫu)', 'mode', 'household')))
        WHEN 'Basic' THEN jsonb_build_object('label', 'Công ty thương mại mẫu (1 quý)', 'units', jsonb_build_array(
            jsonb_build_object('mst', 'SAMPLE-BASIC-01', 'name', 'Công ty TNHH Thương mại Mẫu', 'mode', 'sme')))
        WHEN 'Pro' THEN jsonb_build_object('label', 'Tập đoàn Mẹ + 2 công ty con (Mẫu)', 'units', jsonb_build_array(
            jsonb_build_object('mst', 'SAMPLE-PRO-00', 'name', 'Công ty Mẹ Minh Phát (Mẫu)', 'structure', 'group'),
            jsonb_build_object('mst', 'SAMPLE-PRO-01', 'name', 'Công ty Con Miền Bắc (Mẫu)', 'structure', 'subsidiary'),
            jsonb_build_object('mst', 'SAMPLE-PRO-02', 'name', 'Công ty Con Miền Nam (Mẫu)', 'structure', 'subsidiary')))
        ELSE jsonb_build_object('label', 'Đại lý thuế mẫu (3+ khách hàng gồm 2 công ty con Z19)', 'clients', jsonb_build_array(
            jsonb_build_object('mst', 'SAMPLE-PRT-01', 'name', 'Khách hàng Thương mại A (Mẫu)'),
            jsonb_build_object('mst', 'SAMPLE-PRT-02', 'name', 'Khách hàng Công ty Con 1 (Mẫu)'),
            jsonb_build_object('mst', 'SAMPLE-PRT-03', 'name', 'Khách hàng Công ty Con 2 (Mẫu)')))
    END;

    INSERT INTO commerce.sample_workspace(workspace, plan, synthetic_code, dataset)
    VALUES (v_wid, v_w.plan, 'SMP-' || upper(v_w.plan) || '-' || upper(left(v_wid::text, 8)), v_dataset)
    ON CONFLICT (workspace, plan) DO NOTHING;

    SELECT * INTO STRICT v_sample FROM commerce.sample_workspace WHERE workspace = v_wid AND plan = v_w.plan;

    INSERT INTO commerce.sample_session(sample_id, workspace, user_id, plan, expires_at)
    VALUES (v_sample.id, v_wid, v_uid, v_w.plan, v_exp)
    RETURNING token INTO v_token;

    OPEN p_result FOR SELECT v_sample.id::text AS "sampleId", v_token::text AS token,
        v_sample.synthetic_code AS code, v_sample.plan, v_exp AS "expiresAt",
        true AS isolated, v_sample.dataset;
END $$;

-- QA-07: Validate X-Portal-Sample session token (or sampleId with active user session) and return isolated dataset
CREATE OR REPLACE PROCEDURE commerce.trial_sample_read_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_tok uuid := nullif(btrim(coalesce(p->>'token', '')), '')::uuid;
    v_uid text := nullif(btrim(coalesce(p->>'uid', '')), '');
BEGIN
    IF v_tok IS NULL OR v_uid IS NULL THEN
        OPEN p_result FOR SELECT NULL::text AS "sampleId" WHERE false;
        RETURN;
    END IF;

    OPEN p_result FOR
    SELECT sw.id::text AS "sampleId", ss.token::text AS token, sw.workspace::text AS workspace,
           sw.plan, sw.synthetic_code AS code, ss.expires_at AS "expiresAt", sw.dataset
    FROM commerce.sample_session ss
    JOIN commerce.sample_workspace sw ON sw.id = ss.sample_id
    JOIN commerce.membership m ON m.workspace = ss.workspace AND m.user_id = v_uid
    WHERE ss.user_id = v_uid
      AND ss.expires_at > now()
      AND (ss.token = v_tok OR sw.id = v_tok)
    ORDER BY ss.created_at DESC
    LIMIT 1;
END $$;

-- 13. F-08 (R3-17): Direct DB-clock trial E/A write gates in C115 (invitations), C039 (accept), C112-C114 (enrollment), C128 (units)
CREATE OR REPLACE PROCEDURE commerce.invitation_owner_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_wid uuid := (p->>'wid')::uuid;
BEGIN
    PERFORM commerce.assert_trial_writable(v_wid);
    OPEN p_result FOR SELECT w.seat_limit FROM commerce.workspace w JOIN commerce.membership m ON m.workspace = w.id
    WHERE w.id = v_wid AND m.user_id = (p->>'uid') AND m.role = 'owner' FOR UPDATE OF w;
END $$;

CREATE OR REPLACE PROCEDURE commerce.invitation_accept_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_wid uuid := (p->>'workspace')::uuid;
    v_uid text := p->>'uid';
    v_email text;
    v_seats integer;
    v_limit integer;
BEGIN
    PERFORM 1 FROM commerce.workspace WHERE id = v_wid FOR UPDATE;
    PERFORM commerce.assert_trial_writable(v_wid);

    SELECT lower(email) INTO v_email FROM public.k_users WHERE u_id = v_uid;
    IF v_email IS DISTINCT FROM lower(p->>'email') THEN
        OPEN p_result FOR SELECT NULL::uuid AS workspace WHERE false;
        RETURN;
    END IF;
    SELECT seat_limit INTO v_limit FROM commerce.workspace WHERE id = v_wid;
    SELECT count(*) INTO v_seats FROM commerce.membership WHERE workspace = v_wid;
    IF v_seats >= v_limit THEN
        PERFORM portal_v2.fail('V0409', 'limit_exceeded', 'Đã đạt hạn mức người dùng của gói.');
    END IF;
    INSERT INTO commerce.membership(workspace, user_id, role) VALUES (v_wid, v_uid, p->>'role') ON CONFLICT DO NOTHING;
    IF nullif(p->>'mst', '') IS NOT NULL THEN
        INSERT INTO portal_v2.unit_access(mst, user_id, role) VALUES (p->>'mst', v_uid, 'accountant') ON CONFLICT DO NOTHING;
    END IF;
    UPDATE commerce.invitation SET accepted_by = v_uid, accepted_at = now() WHERE id = (p->>'id')::uuid AND accepted_at IS NULL;
    OPEN p_result FOR SELECT v_wid AS workspace;
END $$;

CREATE OR REPLACE PROCEDURE commerce.enrollment_owner_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_wid uuid := (p->>'wid')::uuid;
BEGIN
    PERFORM commerce.assert_trial_writable(v_wid);
    OPEN p_result FOR SELECT w.id, w.plan, w.ends FROM commerce.workspace w JOIN commerce.membership m ON m.workspace = w.id
    WHERE w.id = v_wid AND m.user_id = (p->>'uid') AND m.role = 'owner' FOR UPDATE OF w;
END $$;

-- QA-12 (F-08 R3-17): Enforce DB-clock E/A read-only gate in C114 enrollment_reply_v1 and C113 enrollment_attach_v1
CREATE OR REPLACE PROCEDURE commerce.enrollment_reply_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_wid uuid;
    saved commerce.unit_request%rowtype;
BEGIN
    SELECT workspace INTO v_wid FROM commerce.unit_request WHERE id = (p->>'id')::uuid FOR UPDATE;
    IF v_wid IS NOT NULL THEN
        PERFORM 1 FROM commerce.workspace WHERE id = v_wid FOR UPDATE;
        PERFORM commerce.assert_trial_writable(v_wid);
    END IF;
    UPDATE commerce.unit_request SET status = 'in_review', info_reply = (p->>'message')
    WHERE id = (p->>'id')::uuid AND status = 'need_info'
    RETURNING * INTO saved;
    OPEN p_result FOR SELECT saved.assignee, saved.name, saved.mst WHERE saved.id IS NOT NULL;
END $$;

CREATE OR REPLACE PROCEDURE commerce.enrollment_attach_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_wid uuid;
BEGIN
    SELECT workspace INTO v_wid FROM commerce.unit_request WHERE id = (p->>'id')::uuid FOR UPDATE;
    IF v_wid IS NOT NULL THEN
        PERFORM 1 FROM commerce.workspace WHERE id = v_wid FOR UPDATE;
        PERFORM commerce.assert_trial_writable(v_wid);
    END IF;
    INSERT INTO commerce.unit_request_file(request_id, file_id) VALUES ((p->>'id')::uuid, (p->>'file')::uuid);
    OPEN p_result FOR SELECT found AS changed;
END $$;

-- 14. P08 & F-08 (R3-19): C187 share_read_v1 (block after A or access loss, watermark during trial [T,A))
CREATE OR REPLACE PROCEDURE portal_v2.share_read_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p_input jsonb := p_params::jsonb;
    v_mst text := p_input->>'mst';
    v_uid text := p_input->>'uid';
    v_id uuid := (p_input->>'id')::uuid;
    v_wid uuid;
    v_st jsonb;
    v_has_access boolean;
BEGIN
    -- Verify user still has access to unit
    SELECT EXISTS (SELECT 1 FROM portal_v2.unit_access WHERE mst = v_mst AND user_id = v_uid)
        OR EXISTS (SELECT 1 FROM public.k_users u JOIN public.k_orgs o ON o.u_id = u.org_u_id
                   WHERE u.u_id = v_uid AND o.tax_code = v_mst)
    INTO v_has_access;
    IF NOT v_has_access THEN
        OPEN p_result FOR SELECT NULL::text AS title, NULL::text AS payload, NULL::text AS valid_until,
            false AS trial, NULL::text AS watermark WHERE false;
        RETURN;
    END IF;

    SELECT workspace INTO v_wid FROM commerce.unit WHERE mst = v_mst LIMIT 1;
    IF v_wid IS NOT NULL THEN
        v_st := commerce.trial_status(v_wid);
        -- From exact A (archived): block ALL share links including pre-existing ones (R3-19)!
        IF NOT coalesce((v_st->>'canExport')::boolean, true) THEN
            OPEN p_result FOR SELECT NULL::text AS title, NULL::text AS payload, NULL::text AS valid_until,
                false AS trial, NULL::text AS watermark WHERE false;
            RETURN;
        END IF;
    END IF;

    OPEN p_result FOR
    SELECT title, details::text AS payload, valid_until::text,
           coalesce((v_st->>'trial')::boolean, false) AS trial,
           CASE WHEN coalesce((v_st->>'watermark')::boolean, false) THEN 'Bản dùng thử' ELSE NULL END AS watermark
    FROM portal_v2.report_share
    WHERE mst = v_mst AND id = v_id AND NOT revoked AND valid_until >= current_date
      AND (recipient_id IS NULL OR v_uid IN (recipient_id, owner_id));
END $$;

-- Update commerce.book_export_v1 (R3-19): add C2-C4 relations scoped strictly by MST
CREATE OR REPLACE PROCEDURE commerce.book_export_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    relation text := p->>'relation';
    batch_size constant integer := 500;
    after_row tid := coalesce((p->>'after')::tid, '(0,0)'::tid);
BEGIN
    IF relation = 'purchase.payment' THEN
        OPEN p_result FOR SELECT pay.ctid::text AS position, row_to_json(pay)::text AS line FROM purchase.payment pay
            JOIN purchase.receipt r ON r.id = pay.receipt WHERE r.mst = p->>'mst'
            AND pay.ctid > after_row ORDER BY pay.ctid LIMIT batch_size;
    ELSIF relation = 'portal_v2.work_item' THEN
        OPEN p_result FOR SELECT t.ctid::text AS position, row_to_json(t)::text AS line FROM portal_v2.work_item t
            WHERE mst = p->>'mst' AND category IN ('reports', 'vouchers', 'reconciliations', 'schedules')
            AND t.ctid > after_row ORDER BY t.ctid LIMIT batch_size;
    ELSIF relation IN ('commerce.unit',
            'commerce.cash_entry',
            'commerce.household_due',
            'public.tbldmtaikhoan',
            'public.tbldmtaikhoan_chitiet',
            'public.tbldmkhachhang',
            'public.tbldmvattu_hanghoa',
            'public.tblchungtu_hdr',
            'public.tblchungtu_dtl_hachtoan',
            'public.tblchungtu_dtl_nhapvattu',
            'public.tblchungtu_dtl_hoadon',
            'public.tblchungtu_dtl_hoadon_banra',
            'public.tblgiaodich_taikhoan',
            'public.tblgiaodich_vattu',
            'public.tblchungtu_dtl_xuatvattu',
            'public.tbldmtaisan',
            'public.tbldmchiphi_tratruoc',
            'public.tblchungtu_dtl_tangtaisan',
            'public.tblchungtu_dtl_giamtaisan',
            'public.tblchungtu_dtl_khaohao',
            'public.tbldmnhacungcap',
            'public.tblkhachhang_nhacungcap',
            'portal_v2.partner_alias',
            'portal_v2.partner_merge',
            'portal_v2.voucher_review',
            'portal_v2.invoice_inbox',
            'purchase.receipt',
            'public.tbldmcanbo_141',
            'portal_v2.partner_bank_account',
            'portal_v2.voucher_reopen_snapshot',
            'portal_v2.item_group',
            'portal_v2.item',
            'portal_v2.item_account',
            'portal_v2.item_opening',
            'portal_v2.stock_method',
            'portal_v2.cost_run',
            'portal_v2.cost_result',
            'portal_v2.renumber_run',
            'portal_v2.renumber_line') THEN
        OPEN p_result FOR EXECUTE format(
            'select t.ctid::text as position,row_to_json(t)::text as line from %I.%I t where mst=$1 and t.ctid>$3 order by t.ctid limit $2',
            split_part(relation, '.', 1), split_part(relation, '.', 2))
            USING p->>'mst', batch_size, after_row;
    ELSE RAISE SQLSTATE 'TB400';
    END IF;
END $$;

-- 15. P09 & F-02 (DT21–DT22, R3-03, R3-04): Durable activation_queue, trial->paid activation at DB clock, independent refund!
CREATE OR REPLACE PROCEDURE commerce.billing_orders_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE p jsonb := p_params::jsonb;
BEGIN
    OPEN p_result FOR
    SELECT o.*,
           CASE WHEN o.state = 'paid' AND o.period_start IS NULL THEN 'paid_pending_activation' ELSE o.state END AS display_state,
           aq.lookup_code,
           aq.state AS activation_state,
           i.state AS invoice_state, i.reference AS invoice_reference, i.lookup_url, i.issued_at
    FROM commerce.orders o
    LEFT JOIN commerce.activation_queue aq ON aq.order_id = o.id
    LEFT JOIN commerce.invoice_request i ON i.order_id = o.id
    WHERE o.workspace = (p->>'wid')::uuid
    ORDER BY o.accepted_at DESC;
END $$;

CREATE OR REPLACE PROCEDURE commerce.settlement_apply_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    target uuid := (p->>'id')::uuid;
    wid uuid := (p->>'wid')::uuid;
    applied bigint := (p->>'applied')::bigint;
    paid boolean;
    v_lookup text := 'ACT-' || upper(left(target::text, 8));
BEGIN
    UPDATE commerce.receipt SET order_id = target, allocated = applied, state = 'allocated'
    WHERE source = p->>'source' AND reference = p->>'reference' AND state = 'review';
    IF NOT FOUND THEN RAISE EXCEPTION 'Receipt is no longer pending'; END IF;

    INSERT INTO commerce.payment_event_log(order_id, workspace, source, reference, event_type, detail)
    VALUES (target, wid, p->>'source', p->>'reference', 'allocated', jsonb_build_object('applied', applied));

    UPDATE commerce.orders SET allocated = allocated + applied WHERE id = target RETURNING allocated = total INTO STRICT paid;
    IF paid THEN
        UPDATE commerce.orders SET state = 'paid', paid_at = clock_timestamp() WHERE id = target;
        INSERT INTO commerce.invoice_request(order_id) VALUES (target) ON CONFLICT DO NOTHING;
        -- P09: Durable single activation queue request per order inside the allocation transaction
        INSERT INTO commerce.activation_queue(order_id, workspace, state, lookup_code)
        VALUES (target, wid, 'pending', v_lookup)
        ON CONFLICT (order_id) DO NOTHING;
        INSERT INTO commerce.notice(workspace, event_key, title, order_id)
        VALUES (wid, 'paid-' || target, 'Đã nhận tiền, đang kích hoạt (' || v_lookup || ')', target) ON CONFLICT DO NOTHING;
        INSERT INTO commerce.payment_event_log(order_id, workspace, source, reference, event_type, detail)
        VALUES (target, wid, p->>'source', p->>'reference', 'paid_pending_activation', jsonb_build_object('lookupCode', v_lookup));
    END IF;
    OPEN p_result FOR SELECT 'allocated'::text AS state, paid AS complete, v_lookup AS "lookupCode";
END $$;

CREATE OR REPLACE PROCEDURE commerce.settlement_activate_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    wid uuid := (p->>'wid')::uuid;
    target uuid := (p->>'id')::uuid;
    begins_at timestamptz := (p->>'start')::timestamptz;
    ends_at timestamptz := (p->>'end')::timestamptz;
    v_plan text := p->>'plan';
    v_units integer := (p->>'units')::int;
    v_seats integer := (p->>'seats')::int;
    v_client_limit integer := CASE WHEN v_plan = 'Partner' THEN 10 ELSE NULL END;
    v_trial commerce.trial%rowtype;
    v_is_trial boolean := false;
    v_now timestamptz := now();
    v_used_units integer;
    v_used_seats integer;
    keep jsonb;
BEGIN
    -- Lock workspace, trial, and order in deterministic order (shared with archive & refund!)
    PERFORM 1 FROM commerce.workspace WHERE id = wid FOR UPDATE;
    SELECT * INTO v_trial FROM commerce.trial WHERE workspace = wid AND converted_order_id IS NULL FOR UPDATE;
    v_is_trial := FOUND;

    -- P09: Never activate an order that has an approved/pending/completed refund on its primary payment!
    IF EXISTS (SELECT 1 FROM commerce.refund WHERE order_id = target AND state IN ('pending', 'refund_pending', 'done', 'refunded')) THEN
        UPDATE commerce.activation_queue SET state = 'exception', last_error = 'refund_in_progress', updated_at = now() WHERE order_id = target;
        PERFORM portal_v2.fail('V0409', 'refund_conflict', 'Đơn đã có quyết định hoàn tiền, không thể kích hoạt đồng thời.');
    END IF;

    -- F-02 (DT22, R3-04): If unconverted trial reached A at activation time, move to exception (keep receipt, never auto-activate from A!)
    IF v_is_trial AND v_now >= coalesce(v_trial.archive_at, v_trial.ends + interval '30 days') THEN
        INSERT INTO commerce.activation_queue(order_id, workspace, state, last_error, lookup_code)
        VALUES (target, wid, 'exception', 'trial_archived_at_activation', 'ACT-' || upper(left(target::text, 8)))
        ON CONFLICT (order_id) DO UPDATE SET state = 'exception', last_error = 'trial_archived_at_activation', updated_at = now();
        INSERT INTO commerce.payment_event_log(order_id, workspace, event_type, detail)
        VALUES (target, wid, 'activation_exception', jsonb_build_object('reason', 'trial_archived_at_activation'));
        OPEN p_result FOR SELECT false AS activated, 'exception'::text AS state, 'trial_archived_at_activation'::text AS reason;
        RETURN;
    END IF;

    -- P09 (DT22, QA-15): Verify live usage (including active invitations!) against target order limits
    SELECT count(*) INTO v_used_units FROM commerce.unit WHERE workspace = wid;
    SELECT (SELECT count(*) FROM commerce.membership WHERE workspace = wid)
         + (SELECT count(*) FROM commerce.invitation WHERE workspace = wid AND accepted_at IS NULL AND expires > v_now)
    INTO v_used_seats;
    IF (v_is_trial OR EXISTS (SELECT 1 FROM commerce.workspace WHERE id = wid AND plan IS NOT NULL))
       AND NOT coalesce((p->>'change')::boolean, false)
       AND (v_used_units > v_units OR v_used_seats > v_seats) THEN
        INSERT INTO commerce.activation_queue(order_id, workspace, state, last_error, lookup_code)
        VALUES (target, wid, 'exception', 'limit_exceeded_at_activation', 'ACT-' || upper(left(target::text, 8)))
        ON CONFLICT (order_id) DO UPDATE SET state = 'exception', last_error = 'limit_exceeded_at_activation', updated_at = now();
        INSERT INTO commerce.payment_event_log(order_id, workspace, event_type, detail)
        VALUES (target, wid, 'activation_exception', jsonb_build_object('reason', 'limit_exceeded_at_activation', 'usedUnits', v_used_units, 'usedSeats', v_used_seats));
        OPEN p_result FOR SELECT false AS activated, 'exception'::text AS state, 'limit_exceeded_at_activation'::text AS reason;
        RETURN;
    END IF;

    IF (p->>'change')::boolean THEN
        UPDATE commerce.workspace
        SET plan = v_plan, ends = ends_at, unit_limit = v_units, client_limit = v_client_limit, seat_limit = v_seats
        WHERE id = wid;
        SELECT keep_units INTO keep FROM commerce.quote WHERE id = (p->>'quote_id')::uuid;
        UPDATE commerce.unit u SET read_only = keep IS NOT NULL AND NOT EXISTS (
            SELECT FROM jsonb_array_elements_text(keep) k WHERE k = u.mst) WHERE u.workspace = wid;
    ELSE
        -- F-02 (R3-03): When converting trial -> paid, reset begins & anchor to activation time (NO remaining trial days added!)
        UPDATE commerce.workspace
        SET plan = v_plan,
            begins = CASE WHEN v_is_trial THEN begins_at ELSE coalesce(begins, begins_at) END,
            ends = ends_at,
            anchor = (p->>'anchor')::int,
            unit_limit = v_units,
            client_limit = v_client_limit,
            seat_limit = v_seats
        WHERE id = wid;
    END IF;

    -- Mark trial converted atomically in the same transaction (F-02, F-04, R3-03) and close any open trial ext requests
    IF v_is_trial THEN
        UPDATE commerce.trial SET converted_order_id = target, version = version + 1 WHERE workspace = wid;
        UPDATE commerce.trial_extension_request SET state = 'closed', updated_at = now()
        WHERE workspace = wid AND state = 'pending';
    END IF;

    UPDATE commerce.orders SET period_start = begins_at, period_end = ends_at WHERE id = target;

    INSERT INTO commerce.activation_queue(order_id, workspace, state, lookup_code)
    VALUES (target, wid, 'activated', 'ACT-' || upper(left(target::text, 8)))
    ON CONFLICT (order_id) DO UPDATE SET state = 'activated', updated_at = now();

    INSERT INTO commerce.payment_event_log(order_id, workspace, event_type, detail)
    VALUES (target, wid, 'activated', jsonb_build_object('fromTrial', v_is_trial, 'periodStart', begins_at, 'periodEnd', ends_at));

    INSERT INTO commerce.notice(workspace, event_key, title, order_id)
    VALUES (wid, 'ready-' || target, p->>'title', target) ON CONFLICT DO NOTHING;

    OPEN p_result FOR SELECT true AS activated;
END $$;

-- P09: Independent refund propose / approve / confirm (proposer != approver, unique refund_code, locks same scope as activation!)
CREATE OR REPLACE PROCEDURE commerce.refund_propose_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_order_id uuid := (p->>'orderId')::uuid;
    v_source text := p->>'source';
    v_ref text := p->>'reference';
    v_amount bigint := (p->>'amount')::bigint;
    v_reason text := btrim(coalesce(p->>'reason', ''));
    v_actor text := p->>'uid';
    v_code text := btrim(coalesce(p->>'refundCode', ''));
    v_wid uuid;
    v_id uuid;
BEGIN
    IF v_amount IS NULL OR v_amount <= 0 OR length(v_reason) NOT BETWEEN 1 AND 500 OR v_code = '' THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Nhập số tiền, lý do và mã hoàn duy nhất.');
    END IF;
    SELECT workspace INTO v_wid FROM commerce.orders WHERE id = v_order_id;
    IF v_wid IS NOT NULL THEN PERFORM 1 FROM commerce.workspace WHERE id = v_wid FOR UPDATE; END IF;

    -- Block refunding primary payment of an already activated order (unless excess payment marked isExcess=true)
    IF NOT coalesce((p->>'isExcess')::boolean, false)
       AND EXISTS (SELECT 1 FROM commerce.orders WHERE id = v_order_id AND period_start IS NOT NULL) THEN
        PERFORM portal_v2.fail('V0409', 'already_activated', 'Đơn đã kích hoạt kỳ dịch vụ, không thể hoàn khoản chính.');
    END IF;

    INSERT INTO commerce.refund(id, source, reference, amount, order_id, state, proposed_by, reason, refund_code)
    VALUES (gen_random_uuid(), v_source, v_ref, v_amount, v_order_id, 'proposed', v_actor, v_reason, v_code)
    RETURNING id INTO v_id;

    INSERT INTO commerce.payment_event_log(order_id, workspace, source, reference, event_type, actor, detail)
    VALUES (v_order_id, v_wid, v_source, v_ref, 'refund_proposed', v_actor, jsonb_build_object('refundId', v_id, 'amount', v_amount, 'refundCode', v_code));

    OPEN p_result FOR SELECT v_id::text AS id, 'proposed'::text AS state, v_code AS "refundCode";
END $$;

CREATE OR REPLACE PROCEDURE commerce.refund_approve_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_id uuid := (p->>'id')::uuid;
    v_actor text := p->>'uid';
    v_r commerce.refund%rowtype;
    v_wid uuid;
BEGIN
    SELECT * INTO v_r FROM commerce.refund WHERE id = v_id;
    IF NOT FOUND THEN PERFORM portal_v2.fail('V0404', 'not_found', 'Không tìm thấy yêu cầu hoàn tiền.'); END IF;
    IF v_r.order_id IS NOT NULL THEN
        SELECT workspace INTO v_wid FROM commerce.orders WHERE id = v_r.order_id;
        IF v_wid IS NOT NULL THEN PERFORM 1 FROM commerce.workspace WHERE id = v_wid FOR UPDATE; END IF;
    END IF;
    SELECT * INTO v_r FROM commerce.refund WHERE id = v_id FOR UPDATE;
    IF v_r.proposed_by = v_actor THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Người duyệt hoàn phải độc lập với người đề nghị.');
    END IF;
    IF v_r.state <> 'proposed' THEN
        PERFORM portal_v2.fail('V0409', 'version_conflict', 'Yêu cầu hoàn không ở trạng thái chờ duyệt.');
    END IF;
    IF v_r.order_id IS NOT NULL AND EXISTS (SELECT 1 FROM commerce.orders WHERE id = v_r.order_id AND period_start IS NOT NULL)
       AND NOT coalesce((p->>'isExcess')::boolean, false) THEN
        PERFORM portal_v2.fail('V0409', 'already_activated', 'Đơn đã kích hoạt kỳ dịch vụ.');
    END IF;

    UPDATE commerce.refund SET state = 'refund_pending', approved_by = v_actor, approved_at = now() WHERE id = v_id;
    IF v_r.order_id IS NOT NULL AND NOT coalesce((p->>'isExcess')::boolean, false) THEN
        UPDATE commerce.activation_queue SET state = 'refunded', updated_at = now() WHERE order_id = v_r.order_id AND state <> 'activated';
    END IF;
    INSERT INTO commerce.payment_event_log(order_id, workspace, source, reference, event_type, actor, detail)
    VALUES (v_r.order_id, v_wid, v_r.source, v_r.reference, 'refund_pending', v_actor, jsonb_build_object('refundId', v_id));

    OPEN p_result FOR SELECT v_id::text AS id, 'refund_pending'::text AS state;
END $$;

CREATE OR REPLACE PROCEDURE commerce.refund_confirm_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_id uuid := (p->>'id')::uuid;
    v_actor text := p->>'uid';
    v_done_ref text := btrim(coalesce(p->>'doneReference', ''));
    v_r commerce.refund%rowtype;
BEGIN
    IF v_done_ref = '' THEN PERFORM portal_v2.fail('V0400', 'validation_failed', 'Thiếu mã xác nhận giao dịch hoàn từ nhà cung cấp.'); END IF;
    SELECT * INTO v_r FROM commerce.refund WHERE id = v_id FOR UPDATE;
    IF NOT FOUND THEN PERFORM portal_v2.fail('V0404', 'not_found', 'Không tìm thấy yêu cầu hoàn.'); END IF;
    IF v_r.state = 'refunded' AND v_r.done_reference = v_done_ref THEN
        OPEN p_result FOR SELECT v_id::text AS id, 'refunded'::text AS state, v_done_ref AS "doneReference";
        RETURN;
    END IF;
    IF v_r.state <> 'refund_pending' THEN
        PERFORM portal_v2.fail('V0409', 'version_conflict', 'Chỉ xác nhận hoàn khi yêu cầu đang ở trạng thái refund_pending.');
    END IF;
    UPDATE commerce.refund SET state = 'refunded', done_reference = v_done_ref, done_by = v_actor, done_at = now(), external_status = 'confirmed'
    WHERE id = v_id;
    INSERT INTO commerce.payment_event_log(order_id, source, reference, event_type, actor, detail)
    VALUES (v_r.order_id, v_r.source, v_r.reference, 'refunded', v_actor, jsonb_build_object('refundId', v_id, 'doneReference', v_done_ref));

    OPEN p_result FOR SELECT v_id::text AS id, 'refunded'::text AS state, v_done_ref AS "doneReference";
END $$;

REVOKE EXECUTE ON FUNCTION commerce.plan_limits(text),
    commerce.trial_milestone_count(uuid),
    commerce.trial_status(uuid),
    commerce.assert_trial_writable(uuid) FROM PUBLIC;
REVOKE EXECUTE ON PROCEDURE commerce.trial_status_v2(text,refcursor),
    commerce.trial_notices_v2(text,refcursor),
    commerce.trial_extend_v2(text,refcursor),
    commerce.trial_extension_list_v1(text,refcursor),
    commerce.trial_extension_decide_v1(text,refcursor),
    commerce.trial_plan_v2(text,refcursor),
    commerce.trial_progress_v2(text,refcursor),
    commerce.trial_sample_v2(text,refcursor),
    commerce.trial_sample_read_v1(text,refcursor),
    commerce.refund_propose_v1(text,refcursor),
    commerce.refund_approve_v1(text,refcursor),
    commerce.refund_confirm_v1(text,refcursor) FROM PUBLIC;
COMMIT;
