-- FEAT-BA-1712 / TASK-BA-1712-FIX-B, refund of a paid order that could not be activated (P2-01).
-- Last in ORDER: it replaces bodies from earlier files. Safe to run again.
BEGIN;

ALTER TABLE commerce.refund
    ADD COLUMN IF NOT EXISTS kind text NOT NULL DEFAULT 'unapplied' CHECK (kind IN ('order', 'unapplied')),
    ADD COLUMN IF NOT EXISTS rejected_by text,
    ADD COLUMN IF NOT EXISTS rejected_at timestamptz,
    ADD COLUMN IF NOT EXISTS decision_note text;
-- 'open' and 'done' are money never applied to an order; the other states only come from refunding an order.
UPDATE commerce.refund SET kind = 'order' WHERE state IN ('proposed', 'refund_pending', 'refunded') AND kind <> 'order';

DO $$
BEGIN
    IF position('rejected' IN (SELECT pg_get_constraintdef(oid) FROM pg_constraint
            WHERE conrelid = 'commerce.refund'::regclass AND conname = 'refund_state_check')) = 0 THEN
        ALTER TABLE commerce.refund DROP CONSTRAINT refund_state_check;
        ALTER TABLE commerce.refund ADD CONSTRAINT refund_state_check
            CHECK (state IN ('open', 'done', 'proposed', 'refund_pending', 'refunded', 'rejected'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conrelid = 'commerce.refund'::regclass AND conname = 'refund_two_people') THEN
        ALTER TABLE commerce.refund ADD CONSTRAINT refund_two_people CHECK (approved_by <> proposed_by AND rejected_by <> proposed_by);
    END IF;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS refund_order_receipt_uq ON commerce.refund (source, reference)
    WHERE kind = 'order' AND state <> 'rejected';

ALTER TABLE commerce.invoice_request ADD COLUMN IF NOT EXISTS needs_adjustment boolean NOT NULL DEFAULT false;

-- Locks the workspace then the order, the same order activation uses. NO KEY UPDATE still excludes activation
-- and lets an invoice writer that holds the invoice row insert its notice.
CREATE OR REPLACE FUNCTION commerce.refund_lock(p_order uuid) RETURNS commerce.orders
LANGUAGE plpgsql AS $$
DECLARE o commerce.orders%rowtype;
BEGIN
    PERFORM 1 FROM commerce.workspace WHERE id = (SELECT workspace FROM commerce.orders WHERE id = p_order) FOR NO KEY UPDATE;
    SELECT * INTO o FROM commerce.orders WHERE id = p_order FOR NO KEY UPDATE;
    IF NOT FOUND THEN PERFORM portal_v2.fail('V0404', 'not_found', 'Không tìm thấy đơn.'); END IF;
    RETURN o;
END $$;

-- H4 waits for the accountant: an order with an issued invoice cannot be refunded here yet.
CREATE OR REPLACE FUNCTION commerce.refund_check_invoice(p_order uuid) RETURNS void
LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (SELECT 1 FROM commerce.invoice_request WHERE order_id = p_order AND state = 'issued') THEN
        PERFORM portal_v2.fail('V0409', 'invoice_issued', 'Đơn đã xuất hóa đơn. Tạm chưa hoàn được trên hệ thống, liên hệ kế toán.');
    END IF;
END $$;

-- The amounts come from the receipts applied to the order, one refund row for each, always in full.
CREATE OR REPLACE PROCEDURE commerce.refund_propose_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    target uuid := (p->>'orderId')::uuid;
    why text := btrim(coalesce(p->>'reason', ''));
    o commerce.orders%rowtype;
    lines integer;
    total bigint;
BEGIN
    IF length(why) < 5 OR length(why) > 500 THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Ghi lý do hoàn tiền, từ 5 đến 500 ký tự.');
    END IF;
    o := commerce.refund_lock(target);
    IF o.state <> 'paid' OR o.period_start IS NOT NULL THEN
        PERFORM portal_v2.fail('V0409', 'not_refundable', 'Chỉ đề nghị hoàn được đơn đã thu đủ và chưa kích hoạt.');
    END IF;
    IF o.effective_at > now() THEN
        PERFORM portal_v2.fail('V0409', 'not_due', 'Đơn hẹn ngày hiệu lực chưa tới hạn, chưa hoàn được.');
    END IF;
    PERFORM commerce.refund_check_invoice(target);
    IF EXISTS (SELECT 1 FROM commerce.refund WHERE order_id = target AND kind = 'order' AND state <> 'rejected') THEN
        PERFORM portal_v2.fail('V0409', 'refund_exists', 'Đơn đã có đề nghị hoàn tiền.');
    END IF;

    INSERT INTO commerce.refund(id, source, reference, amount, order_id, state, kind, proposed_by, reason, refund_code)
    SELECT gen_random_uuid(), r.source, r.reference, r.allocated, target, 'proposed', 'order', p->>'uid', why,
           'RF-' || upper(substr(replace(gen_random_uuid()::text, '-', ''), 1, 16))
    FROM commerce.receipt r WHERE r.order_id = target AND r.state = 'allocated' AND r.allocated > 0;
    GET DIAGNOSTICS lines = ROW_COUNT;
    SELECT sum(amount) INTO total FROM commerce.refund WHERE order_id = target AND kind = 'order' AND state = 'proposed';
    IF lines = 0 OR total IS DISTINCT FROM o.allocated THEN
        PERFORM portal_v2.fail('V0409', 'receipts_mismatch', 'Khoản thu của đơn không khớp số đã ghi. Liên hệ quản trị hệ thống.');
    END IF;

    INSERT INTO commerce.payment_event_log(order_id, workspace, event_type, actor, detail)
    VALUES (target, o.workspace, 'refund_proposed', p->>'uid', jsonb_build_object('amount', total, 'reason', why));
    OPEN p_result FOR SELECT target AS "orderId", 'proposed'::text AS state, total AS amount, lines AS receipts;
END $$;

-- Approve or reject, always by someone other than the proposer. Approving closes the order.
CREATE OR REPLACE PROCEDURE commerce.refund_decide_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    target uuid := (p->>'orderId')::uuid;
    who text := p->>'uid';
    approved boolean := (p->>'approve')::boolean;
    remark text := nullif(btrim(coalesce(p->>'note', '')), '');
    o commerce.orders%rowtype;
    proposer text;
    total bigint;
    outcome text;
BEGIN
    o := commerce.refund_lock(target);
    SELECT min(proposed_by), sum(amount) INTO proposer, total FROM commerce.refund
    WHERE order_id = target AND kind = 'order' AND state = 'proposed';
    IF total IS NULL THEN
        PERFORM portal_v2.fail('V0409', 'no_proposal', 'Không có đề nghị hoàn nào đang chờ duyệt.');
    END IF;
    IF proposer = who THEN
        PERFORM portal_v2.fail('V0403', 'same_person', 'Người duyệt phải khác người đề nghị.');
    END IF;

    IF NOT approved THEN
        IF length(coalesce(remark, '')) < 5 THEN
            PERFORM portal_v2.fail('V0400', 'validation_failed', 'Ghi lý do từ chối, tối thiểu 5 ký tự.');
        END IF;
        outcome := 'rejected';
        UPDATE commerce.refund SET state = 'rejected', rejected_by = who, rejected_at = now(), decision_note = remark
        WHERE order_id = target AND kind = 'order' AND state = 'proposed';
    ELSE
        IF o.state <> 'paid' OR o.period_start IS NOT NULL THEN
            PERFORM portal_v2.fail('V0409', 'not_refundable', 'Đơn không còn chờ kích hoạt, không hoàn được.');
        END IF;
        -- Read again under a lock: the invoice may have been issued since the proposal.
        PERFORM 1 FROM commerce.invoice_request WHERE order_id = target FOR UPDATE;
        PERFORM commerce.refund_check_invoice(target);
        outcome := 'refund_pending';
        UPDATE commerce.refund SET state = 'refund_pending', approved_by = who, approved_at = now(), decision_note = remark
        WHERE order_id = target AND kind = 'order' AND state = 'proposed';
        UPDATE commerce.orders SET state = 'cancelled' WHERE id = target;
        UPDATE commerce.invoice_request SET state = 'cancelled' WHERE order_id = target AND state IN ('pending', 'error');
        UPDATE commerce.activation_queue SET state = 'exception', last_error = 'refund_pending', updated_at = now() WHERE order_id = target;
        INSERT INTO commerce.notice(workspace, event_key, title, order_id)
        VALUES (o.workspace, 'refund-' || target, 'Đơn đã đóng, đang hoàn tiền', target) ON CONFLICT DO NOTHING;
    END IF;

    INSERT INTO commerce.payment_event_log(order_id, workspace, event_type, actor, detail)
    VALUES (target, o.workspace, CASE WHEN approved THEN 'refund_approved' ELSE 'refund_rejected' END, who,
            jsonb_build_object('amount', total, 'note', remark));
    OPEN p_result FOR SELECT target AS "orderId", outcome AS state, total AS amount;
END $$;

-- "Đã hoàn tiền" for one row. For an order refund the order is locked before the remaining rows are counted,
-- so two people confirming two transfers cannot both miss the last one.
CREATE OR REPLACE PROCEDURE commerce.cashdesk_done_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    payload jsonb := p_params::jsonb;
    item uuid := (payload->>'id')::uuid;
    line commerce.refund%rowtype;
    o commerce.orders%rowtype;
    changed boolean := false;
    outcome text := 'done';
BEGIN
    SELECT * INTO line FROM commerce.refund WHERE id = item;
    IF line.kind = 'order' THEN
        o := commerce.refund_lock(line.order_id);
        outcome := 'refunded';
        UPDATE commerce.refund SET state = 'refunded', done_reference = payload->>'reference', done_by = payload->>'uid',
               done_at = now(), external_status = 'confirmed'
        WHERE id = item AND state = 'refund_pending';
        changed := FOUND;
        IF changed THEN
            INSERT INTO commerce.payment_event_log(order_id, workspace, source, reference, event_type, actor, detail)
            VALUES (o.id, o.workspace, line.source, line.reference, 'refund_confirmed', payload->>'uid',
                    jsonb_build_object('amount', line.amount, 'doneReference', payload->>'reference'));
            IF NOT EXISTS (SELECT 1 FROM commerce.refund WHERE order_id = o.id AND kind = 'order' AND state = 'refund_pending') THEN
                UPDATE commerce.activation_queue SET state = 'refunded', last_error = NULL, updated_at = now() WHERE order_id = o.id;
                INSERT INTO commerce.notice(workspace, event_key, title, order_id)
                VALUES (o.workspace, 'refunded-' || o.id, 'Đã hoàn tiền', o.id) ON CONFLICT DO NOTHING;
            END IF;
        END IF;
    ELSE
        UPDATE commerce.refund SET state = 'done', done_reference = payload->>'reference', done_by = payload->>'uid', done_at = now()
        WHERE id = item AND state = 'open';
        changed := FOUND;
    END IF;
    OPEN p_result FOR SELECT changed AS changed, outcome AS state;
END $$;

-- Replaced by refund_decide_v1 and cashdesk_done_v1; no back end called them. They stay, refusing, so that the
-- grants.sql of the earlier release still runs on this database.
CREATE OR REPLACE PROCEDURE commerce.refund_approve_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
BEGIN
    PERFORM portal_v2.fail('V0409', 'procedure_replaced', 'Thao tác hoàn tiền cũ không còn dùng.');
END $$;

CREATE OR REPLACE PROCEDURE commerce.refund_confirm_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
BEGIN
    PERFORM portal_v2.fail('V0409', 'procedure_replaced', 'Thao tác hoàn tiền cũ không còn dùng.');
END $$;

-- Activation: only a refund of the order money blocks it, and success closes a waiting proposal.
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

    -- P09: never activate an order whose own money is being or has been refunded. Money that was never
    -- applied to the order (overpayment, late transfer) does not block it.
    IF EXISTS (SELECT 1 FROM commerce.refund WHERE order_id = target AND kind = 'order' AND state IN ('refund_pending', 'refunded')) THEN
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

    -- A refund still waiting for approval is closed once the order is active.
    UPDATE commerce.refund SET state = 'rejected', rejected_at = now(), decision_note = 'Đơn đã kích hoạt'
    WHERE order_id = target AND kind = 'order' AND state = 'proposed';
    IF FOUND THEN
        INSERT INTO commerce.payment_event_log(order_id, workspace, event_type, detail)
        VALUES (target, wid, 'refund_closed', jsonb_build_object('reason', 'activated'));
    END IF;

    INSERT INTO commerce.activation_queue(order_id, workspace, state, lookup_code)
    VALUES (target, wid, 'activated', 'ACT-' || upper(left(target::text, 8)))
    ON CONFLICT (order_id) DO UPDATE SET state = 'activated', updated_at = now();

    INSERT INTO commerce.payment_event_log(order_id, workspace, event_type, detail)
    VALUES (target, wid, 'activated', jsonb_build_object('fromTrial', v_is_trial, 'periodStart', begins_at, 'periodEnd', ends_at));

    INSERT INTO commerce.notice(workspace, event_key, title, order_id)
    VALUES (wid, 'ready-' || target, p->>'title', target) ON CONFLICT DO NOTHING;

    OPEN p_result FOR SELECT true AS activated;
END $$;

-- The customer sees where the refund stands.
CREATE OR REPLACE PROCEDURE commerce.billing_orders_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE p jsonb := p_params::jsonb;
BEGIN
    OPEN p_result FOR
    SELECT o.*,
           CASE WHEN EXISTS (SELECT 1 FROM commerce.refund f WHERE f.order_id = o.id AND f.kind = 'order' AND f.state = 'refund_pending') THEN 'refund_pending'
                WHEN EXISTS (SELECT 1 FROM commerce.refund f WHERE f.order_id = o.id AND f.kind = 'order' AND f.state = 'refunded') THEN 'refunded'
                WHEN o.state = 'paid' AND o.period_start IS NULL THEN 'paid_pending_activation' ELSE o.state END AS display_state,
           aq.lookup_code,
           aq.state AS activation_state,
           i.state AS invoice_state, i.reference AS invoice_reference, i.lookup_url, i.issued_at
    FROM commerce.orders o
    LEFT JOIN commerce.activation_queue aq ON aq.order_id = o.id
    LEFT JOIN commerce.invoice_request i ON i.order_id = o.id
    WHERE o.workspace = (p->>'wid')::uuid
    ORDER BY o.accepted_at DESC;
END $$;

-- Refunds are told in the app only for now, no mail.
CREATE OR REPLACE FUNCTION commerce.notice_mail_allowed(p_workspace uuid, p_event_key text) RETURNS boolean
LANGUAGE sql STABLE AS $$
    SELECT p_event_key NOT LIKE 'trial-%' AND p_event_key NOT LIKE 'refund%' AND NOT (
        (p_event_key LIKE 'book-request-%' OR p_event_key LIKE 'book-info-%'
         OR p_event_key LIKE 'book-approved-%' OR p_event_key LIKE 'book-declined-%')
        AND EXISTS (SELECT 1 FROM commerce.trial t WHERE t.workspace = p_workspace AND t.converted_order_id IS NULL))
$$;

-- Cash desk: a refunded order takes new money as money to send back and is never reopened.
create or replace procedure commerce.cashdesk_lookup_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    open p_result for select o.id,o.transfer_code,o.buyer_name,o.buyer_tax,o.plan,o.months,o.total,o.allocated,o.total-o.allocated as left_amount,
                   o.state,o.expires,o.bank_name,o.bank_account,o.beneficiary,o.bank_account_id,o.offer_version,w.name as workspace_name,
                   exists(select 1 from commerce.refund r where r.order_id=o.id and r.kind='order'
                     and r.state in ('refund_pending','refunded')) as refunded,
                   exists(select 1 from commerce.offer f where f.plan=o.plan and f.version=o.offer_version and f.terms_version=o.terms_version
                     and f.enabled and f.effective_from<=now() and (f.effective_to is null or f.effective_to>now())) as price_current
            from commerce.orders o join commerce.workspace w on w.id=o.workspace where o.transfer_code=(payload->>'code');
end $$;

create or replace procedure commerce.cashdesk_reopen_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    -- Held here so that a back end without the check is refused as well.
    if exists(select 1 from commerce.refund where order_id=(payload->>'order')::uuid and kind='order'
              and state in ('refund_pending','refunded')) then
        perform portal_v2.fail('V0409', 'order_refunded', 'Đơn đã hoàn tiền, không mở lại được.');
    end if;
    update commerce.orders set state='pending',expires=now()+((payload->>'hours')::int * interval '1 hour') where id=(payload->>'order')::uuid;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.cashdesk_refunds_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare payload jsonb := p_params::jsonb;
begin
    open p_result for select f.id,f.source,f.reference,f.amount,f.created_at,o.transfer_code,o.buyer_name,f.kind,f.state,f.reason
            from commerce.refund f left join commerce.orders o on o.id=f.order_id
            where f.state='open' or (f.kind='order' and f.state='refund_pending') order by f.created_at;
end $$;

-- A transfer refunded from the reconciliation queue joins the list of transfers to make.
create or replace procedure commerce.console_refund_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    -- The money also enters the list of transfers to make, so that sending it back is confirmed.
    with moved as (
        update commerce.receipt set state='refund',reason=coalesce(reason,'')||' | Hoàn tiền: '||(p->>'evidence')
        where source=(p->>'source') and reference=(p->>'reference') and state='review'
        returning source,reference,amount,order_id)
    insert into commerce.refund(id,source,reference,amount,order_id,reason)
        select gen_random_uuid(),source,reference,amount,order_id,p->>'evidence' from moved;
    open p_result for select found as changed;
end $$;

-- Staff see why activation failed and the refund waiting for approval.
create or replace procedure commerce.console_activations_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select o.id,o.transfer_code,o.kind,o.plan,o.months,o.total,o.paid_at,o.effective_at,w.name as workspace_name,w.id as workspace,
                   exists(select from commerce.service_request r where r.workspace=w.id and r.kind='retention' and r.state<>'resolved') as recovery_hold,
                   q.lookup_code,q.last_error,i.state as invoice_state,
                   f.amount as refund_amount,f.proposed_by as refund_proposed_by,coalesce(s.name,f.proposed_by) as refund_proposed_name,
                   f.reason as refund_reason,f.proposed_at as refund_proposed_at,
                   case when f.amount is not null then 'proposed' end as refund_state
            from commerce.orders o join commerce.workspace w on w.id=o.workspace
            left join commerce.activation_queue q on q.order_id=o.id
            left join commerce.invoice_request i on i.order_id=o.id
            left join lateral (select sum(r.amount)::bigint as amount,min(r.proposed_by) as proposed_by,min(r.reason) as reason,
                                      min(r.created_at) as proposed_at
                               from commerce.refund r where r.order_id=o.id and r.kind='order' and r.state='proposed') f on true
            left join commerce.staff s on s.user_id=f.proposed_by
            where o.state='paid' and o.period_start is null order by o.paid_at limit 200;
end $$;

-- Invoices: a cancelled request is never silently turned into an error, and a real invoice is not lost.
create or replace procedure commerce.console_invoices_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select i.order_id,i.state,i.created_at,o.transfer_code,o.buyer_name,o.buyer_tax,o.email,o.total,o.paid_at,w.name as workspace_name,
                   i.series,i.number,i.lookup_code,i.lookup_url,i.issued_at,i.recorded_at,i.file_id is not null as has_file,
                   coalesce(op.name,i.issued_by) as issued_by_name,i.needs_adjustment
            from commerce.invoice_request i join commerce.orders o on o.id=i.order_id join commerce.workspace w on w.id=o.workspace
            left join commerce.staff op on op.user_id=i.issued_by
            where i.state in ('pending','error') or i.needs_adjustment or (i.issued_by is not null and i.recorded_at>now()-interval '24 hours')
            order by i.state desc,i.created_at limit 200;
end $$;

create or replace procedure commerce.console_issue_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb; flagged boolean;
begin
    -- An invoice that was really issued is kept even when the order was refunded meanwhile, and marked for
    -- adjustment or replacement.
    update commerce.invoice_request set needs_adjustment=needs_adjustment or state='cancelled',state='issued',series=(p->>'series'),number=(p->>'number'),reference=(p->>'reference'),issued_at=(p->>'issued')::timestamptz,lookup_url=(p->>'url'),lookup_code=(p->>'code'),file_id=(p->>'fileId')::uuid,
              issued_by=(p->>'uid'),recorded_at=coalesce(recorded_at,now()) where order_id=(p->>'id')::uuid
              returning needs_adjustment into flagged;
    open p_result for select flagged is not null as changed, coalesce(flagged,false) as needs_adjustment;
end $$;

create or replace procedure commerce.provider_issue_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.invoice_request set needs_adjustment=needs_adjustment or state='cancelled',state='issued',reference=(p->>'reference'),issued_at=(p->>'issuedAt')::timestamptz,lookup_url=(p->>'lookupUrl') where order_id=(p->>'id')::uuid;
    insert into commerce.notice(workspace,event_key,title,order_id)
            select workspace,'invoice-'||id,'Hóa đơn dịch vụ đã phát hành',id from commerce.orders where id=(p->>'id')::uuid
            on conflict do nothing;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.provider_failed_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.invoice_request set state='error' where order_id=(p->>'id')::uuid and state in ('pending','error');
    open p_result for select found as changed;
end $$;

REVOKE ALL ON FUNCTION commerce.refund_lock(uuid), commerce.refund_check_invoice(uuid) FROM PUBLIC;
REVOKE ALL ON PROCEDURE commerce.refund_propose_v1(text, refcursor), commerce.refund_decide_v1(text, refcursor),
    commerce.cashdesk_done_v1(text, refcursor), commerce.refund_approve_v1(text, refcursor),
    commerce.refund_confirm_v1(text, refcursor) FROM PUBLIC;
COMMIT;
