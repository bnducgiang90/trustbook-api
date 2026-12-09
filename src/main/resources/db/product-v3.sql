-- Product wave 3 (BA: TrustBook_Hoan_thien_san_pham_Spec_Plan.md, P3, P4, P5). Safe to run more than once.
-- Run after product-v2.sql, then grants.sql.
BEGIN;

-- P4: staff of TrustBook and their roles. Replaces commerce.operator, which stays for older scripts:
-- a row written there still becomes a staff row with role ops (or ops_approver when it may approve).
CREATE TABLE IF NOT EXISTS commerce.staff(
  user_id text PRIMARY KEY,
  name text NOT NULL,
  roles text[] NOT NULL CHECK (cardinality(roles) > 0
    AND roles <@ ARRAY['admin','ops','ops_approver','sales','sales_approver','legal','finance']::text[]),
  added_by text,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);
INSERT INTO commerce.staff(user_id, name, roles, added_by)
SELECT user_id, name, CASE WHEN can_approve THEN ARRAY['ops_approver'] ELSE ARRAY['ops'] END, 'migration'
FROM commerce.operator
ON CONFLICT (user_id) DO NOTHING;

CREATE OR REPLACE FUNCTION commerce.operator_to_staff() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  INSERT INTO commerce.staff(user_id, name, roles, added_by)
  VALUES (NEW.user_id, NEW.name, CASE WHEN NEW.can_approve THEN ARRAY['ops_approver'] ELSE ARRAY['ops'] END, 'operator')
  ON CONFLICT (user_id) DO UPDATE SET
    roles = (SELECT array_agg(DISTINCT r ORDER BY r) FROM unnest(commerce.staff.roles || excluded.roles) r),
    updated_at = now();
  RETURN NEW;
END $$;
DROP TRIGGER IF EXISTS operator_to_staff ON commerce.operator;
CREATE TRIGGER operator_to_staff AFTER INSERT OR UPDATE ON commerce.operator
  FOR EACH ROW EXECUTE FUNCTION commerce.operator_to_staff();

-- PO decision Q4: the first two staff accounts, when the accounts exist and the email belongs to one account only.
INSERT INTO commerce.staff(user_id, name, roles, added_by)
SELECT u.u_id, coalesce(nullif(u.fullname, ''), u.email), s.roles, 'seed'
FROM (VALUES ('admin@openx.com', ARRAY['admin','ops_approver']),
             ('giangtd@openx.com', ARRAY['ops','legal'])) AS s(email, roles)
JOIN public.k_users u ON lower(u.email) = s.email
WHERE (SELECT count(*) FROM public.k_users x WHERE lower(x.email) = s.email) = 1
ON CONFLICT (user_id) DO UPDATE SET
  roles = (SELECT array_agg(DISTINCT r ORDER BY r) FROM unnest(commerce.staff.roles || excluded.roles) r),
  updated_at = now();

-- P4, R4.4: a staff member confirms an email code before using the staff area; the pass lasts 12 hours.
CREATE TABLE IF NOT EXISTS commerce.staff_pass(
  digest text PRIMARY KEY,
  user_id text NOT NULL,
  expires timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS staff_pass_user ON commerce.staff_pass (user_id);

-- P5: notices reach a role, or one person (the staff member handling a book request).
ALTER TABLE commerce.staff_notice ADD COLUMN IF NOT EXISTS user_id text;
UPDATE commerce.staff_notice SET link = replace(link, '/van-hanh', '/noi-bo') WHERE link LIKE '/van-hanh%';
UPDATE commerce.staff_notice SET role = 'legal' WHERE kind = 'book-request' AND role = 'ops';

-- P5: states of a book request, the person handling it, what the customer must add, and its history.
-- P3: a request placed with an order waits for the money (awaiting_payment) and may open the books on approval.
ALTER TABLE commerce.unit_request ADD COLUMN IF NOT EXISTS order_id uuid REFERENCES commerce.orders(id);
ALTER TABLE commerce.unit_request ADD COLUMN IF NOT EXISTS assignee text;
ALTER TABLE commerce.unit_request ADD COLUMN IF NOT EXISTS info_request text;
ALTER TABLE commerce.unit_request ADD COLUMN IF NOT EXISTS info_reply text;
ALTER TABLE commerce.unit_request ADD COLUMN IF NOT EXISTS history jsonb NOT NULL DEFAULT '[]';
ALTER TABLE commerce.unit_request ADD COLUMN IF NOT EXISTS lookup jsonb;
ALTER TABLE commerce.unit_request ADD COLUMN IF NOT EXISTS open_now boolean NOT NULL DEFAULT false;
ALTER TABLE commerce.unit_request ADD COLUMN IF NOT EXISTS open_note text;
ALTER TABLE commerce.unit_request DROP CONSTRAINT IF EXISTS unit_request_status_check;
ALTER TABLE commerce.unit_request ADD CONSTRAINT unit_request_status_check
  CHECK (status IN ('awaiting_payment','pending','in_review','need_info','approved','declined'));
CREATE UNIQUE INDEX IF NOT EXISTS unit_request_order ON commerce.unit_request (order_id) WHERE order_id IS NOT NULL;

-- P5, R5.2: papers the customer sends with a book request, stored like transfer receipts.
CREATE TABLE IF NOT EXISTS commerce.unit_request_file(
  request_id uuid NOT NULL REFERENCES commerce.unit_request(id),
  file_id uuid NOT NULL REFERENCES commerce.payment_file(id),
  PRIMARY KEY (request_id, file_id)
);

-- Work that arrives from customers shows in the bell of the staff area, for the role that handles it.
CREATE OR REPLACE FUNCTION commerce.staff_notice_arrived() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_TABLE_NAME = 'unit_request' THEN
    IF NEW.status = 'pending' AND (TG_OP = 'INSERT' OR OLD.status IS DISTINCT FROM 'pending') THEN
      INSERT INTO commerce.staff_notice(role, kind, ref, title, link)
      VALUES ('legal', 'book-request', NEW.id::text, 'Yêu cầu mở sổ: ' || NEW.name || ' (MST ' || NEW.mst || ')', '/noi-bo?tab=books')
      ON CONFLICT (kind, ref) DO UPDATE SET title = excluded.title, role = excluded.role, created_at = now();
    END IF;
  ELSIF TG_TABLE_NAME = 'service_request' THEN
    INSERT INTO commerce.staff_notice(role, kind, ref, title, link)
    VALUES (CASE WHEN NEW.kind IN ('consult', 'change') THEN 'sales'
                 WHEN NEW.kind IN ('handover', 'retention') THEN 'legal' ELSE 'ops' END,
            'service-request', NEW.id::text, 'Yêu cầu mới từ ' || coalesce(nullif(NEW.email, ''), 'khách hàng'), '/noi-bo?tab=requests')
    ON CONFLICT (kind, ref) DO NOTHING;
  ELSIF TG_TABLE_NAME = 'payment_claim' THEN
    INSERT INTO commerce.staff_notice(role, kind, ref, title, link)
    SELECT 'ops', 'payment-claim', NEW.id::text, 'Khách báo đã chuyển khoản đơn ' || o.transfer_code, '/noi-bo?tab=payments'
    FROM commerce.orders o WHERE o.id = NEW.order_id
    ON CONFLICT (kind, ref) DO NOTHING;
  END IF;
  RETURN NEW;
END $$;

-- E19: the customer is asked to add papers to a book request. Owner only, like E12 and E13.
CREATE OR REPLACE FUNCTION commerce.mail_template(event_key text, OUT template text, OUT priority smallint)
LANGUAGE sql IMMUTABLE AS $$
  SELECT t, p::smallint FROM (SELECT CASE
    WHEN event_key LIKE 'order-%' THEN 'E05'
    WHEN event_key LIKE 'reminder-%' THEN 'E06'
    WHEN event_key LIKE 'expired-%' THEN 'E07'
    WHEN event_key LIKE 'claim-rejected-%' THEN 'E11'
    WHEN event_key LIKE 'claim-%' THEN 'E08'
    WHEN event_key LIKE 'partial-%' THEN 'E09'
    WHEN event_key LIKE 'paid-%' THEN 'E10'
    WHEN event_key LIKE 'ready-%' THEN 'E10'
    WHEN event_key LIKE 'book-request-%' THEN 'E12'
    WHEN event_key LIKE 'book-approved-%' OR event_key LIKE 'book-declined-%' THEN 'E13'
    WHEN event_key LIKE 'book-info-%' THEN 'E19'
    WHEN event_key LIKE 'invoice-%' THEN 'E14'
    WHEN event_key LIKE 'renew-%' THEN 'E15'
    WHEN event_key LIKE 'quote-%' THEN 'E17'
    WHEN event_key LIKE 'reconcile-%' THEN 'E18'
    ELSE 'G00' END AS t) m,
  LATERAL (SELECT CASE WHEN m.t IN ('E05','E09','E10','E11') THEN 3 WHEN m.t IN ('E08','E13','E19') THEN 4 ELSE 5 END AS p) q
$$;

CREATE OR REPLACE FUNCTION commerce.enqueue_notice() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE m record;
BEGIN
  SELECT * INTO m FROM commerce.mail_template(NEW.event_key);
  INSERT INTO commerce.mail_outbox(event_key,template,recipient,data,priority,next_attempt,workspace,order_id)
  SELECT NEW.event_key||':'||r.email, m.template, r.email,
         jsonb_build_object('workspace',NEW.workspace,'eventKey',NEW.event_key,'title',NEW.title,'order',NEW.order_id,
                            'expectedEnd',NEW.expected_end),
         m.priority, CASE WHEN NEW.event_key LIKE 'paid-%' THEN now()+interval '5 minutes' ELSE now() END,
         NEW.workspace, NEW.order_id
  FROM (
    SELECT DISTINCT lower(u.email) AS email FROM commerce.membership ms JOIN public.k_users u ON u.u_id=ms.user_id
    WHERE ms.workspace=NEW.workspace AND u.email IS NOT NULL AND u.email<>''
      AND (ms.role='owner' OR (ms.role='billing' AND m.template NOT IN ('E12','E13','E19')))
    UNION
    SELECT lower(o.email) FROM commerce.orders o
    WHERE o.id=NEW.order_id AND m.template IN ('E05','E09','E10','E14') AND o.email IS NOT NULL AND o.email<>''
  ) r
  WHERE NOT EXISTS (SELECT 1 FROM commerce.mail_bounce b WHERE b.email=r.email)
  ON CONFLICT (event_key) DO NOTHING;
  IF NEW.event_key LIKE 'ready-%' THEN
    UPDATE commerce.mail_outbox SET state='skipped', last_error='merged into ready'
    WHERE state='queued' AND event_key LIKE 'paid-'||substr(NEW.event_key,7)||':%';
  END IF;
  RETURN NEW;
END $$;

COMMIT;
