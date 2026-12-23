-- Rollback of commerce-refund-v1.sql: puts the earlier procedure bodies back. A back end rollback does not need
-- this, the older back end runs with the new database. Columns, rows and the refusal to reopen a refunded order
-- stay. The older bodies cannot finish an order refund, so it refuses while one is waiting.
BEGIN;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM commerce.refund WHERE kind = 'order' AND state IN ('proposed', 'refund_pending')) THEN
        RAISE EXCEPTION 'Còn khoản hoàn đơn đang chờ. Duyệt, từ chối hoặc xác nhận xong rồi mới quay lui.';
    END IF;
END $$;

DROP PROCEDURE IF EXISTS commerce.refund_decide_v1(text, refcursor);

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

CREATE OR REPLACE FUNCTION commerce.notice_mail_allowed(p_workspace uuid, p_event_key text) RETURNS boolean
LANGUAGE sql STABLE AS $$
    SELECT p_event_key NOT LIKE 'trial-%' AND NOT (
        (p_event_key LIKE 'book-request-%' OR p_event_key LIKE 'book-info-%'
         OR p_event_key LIKE 'book-approved-%' OR p_event_key LIKE 'book-declined-%')
        AND EXISTS (SELECT 1 FROM commerce.trial t WHERE t.workspace = p_workspace AND t.converted_order_id IS NULL))
$$;

create or replace procedure commerce.cashdesk_lookup_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    open p_result for select o.id,o.transfer_code,o.buyer_name,o.buyer_tax,o.plan,o.months,o.total,o.allocated,o.total-o.allocated as left_amount,
                   o.state,o.expires,o.bank_name,o.bank_account,o.beneficiary,o.bank_account_id,o.offer_version,w.name as workspace_name,
                   exists(select 1 from commerce.offer f where f.plan=o.plan and f.version=o.offer_version and f.terms_version=o.terms_version
                     and f.enabled and f.effective_from<=now() and (f.effective_to is null or f.effective_to>now())) as price_current
            from commerce.orders o join commerce.workspace w on w.id=o.workspace where o.transfer_code=(payload->>'code');
end $$;

create or replace procedure commerce.cashdesk_refunds_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    open p_result for select f.id,f.source,f.reference,f.amount,f.created_at,o.transfer_code,o.buyer_name
            from commerce.refund f left join commerce.orders o on o.id=f.order_id where f.state='open' order by f.created_at;
end $$;

create or replace procedure commerce.cashdesk_done_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    update commerce.refund set state='done',done_reference=(payload->>'reference'),done_by=(payload->>'uid'),done_at=now() where id=(payload->>'id')::uuid and state='open';
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.console_refund_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.receipt set state='refund',reason=coalesce(reason,'')||' | Hoàn tiền: '||(p->>'evidence') where source=(p->>'source') and reference=(p->>'reference') and state='review';
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.console_activations_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select o.id,o.transfer_code,o.kind,o.plan,o.months,o.total,o.paid_at,o.effective_at,w.name as workspace_name,w.id as workspace,
                   exists(select from commerce.service_request r where r.workspace=w.id and r.kind='retention' and r.state<>'resolved') as recovery_hold
            from commerce.orders o join commerce.workspace w on w.id=o.workspace
            where o.state='paid' and o.period_start is null order by o.paid_at limit 200;
end $$;

create or replace procedure commerce.console_invoices_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select i.order_id,i.state,i.created_at,o.transfer_code,o.buyer_name,o.buyer_tax,o.email,o.total,o.paid_at,w.name as workspace_name,
                   i.series,i.number,i.lookup_code,i.lookup_url,i.issued_at,i.recorded_at,i.file_id is not null as has_file,
                   coalesce(op.name,i.issued_by) as issued_by_name
            from commerce.invoice_request i join commerce.orders o on o.id=i.order_id join commerce.workspace w on w.id=o.workspace
            left join commerce.staff op on op.user_id=i.issued_by
            where i.state in ('pending','error') or (i.issued_by is not null and i.recorded_at>now()-interval '24 hours')
            order by i.state desc,i.created_at limit 200;
end $$;

create or replace procedure commerce.console_issue_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.invoice_request set state='issued',series=(p->>'series'),number=(p->>'number'),reference=(p->>'reference'),issued_at=(p->>'issued')::timestamptz,lookup_url=(p->>'url'),lookup_code=(p->>'code'),file_id=(p->>'fileId')::uuid,
              issued_by=(p->>'uid'),recorded_at=coalesce(recorded_at,now()) where order_id=(p->>'id')::uuid;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.provider_issue_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.invoice_request set state='issued',reference=(p->>'reference'),issued_at=(p->>'issuedAt')::timestamptz,lookup_url=(p->>'lookupUrl') where order_id=(p->>'id')::uuid;
    insert into commerce.notice(workspace,event_key,title,order_id)
            select workspace,'invoice-'||id,'Hóa đơn dịch vụ đã phát hành',id from commerce.orders where id=(p->>'id')::uuid
            on conflict do nothing;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.provider_failed_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.invoice_request set state='error' where order_id=(p->>'id')::uuid;
    open p_result for select found as changed;
end $$;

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

REVOKE ALL ON PROCEDURE commerce.refund_approve_v1(text, refcursor), commerce.refund_confirm_v1(text, refcursor) FROM PUBLIC;
DROP FUNCTION IF EXISTS commerce.refund_check_invoice(uuid);
DROP FUNCTION IF EXISTS commerce.refund_lock(uuid);
COMMIT;
-- Then run grants.sql of the release being restored.
