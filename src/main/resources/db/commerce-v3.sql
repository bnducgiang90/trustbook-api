-- TrustBook commerce, third set of changes: signup, customer mail and bank transfers confirmed by operations
-- (spec TrustBook_Dang_ky_Thanh_toan_Spec_Plan.md, plan TrustBook_Dang_ky_Thanh_toan_Ke_hoach_trien_khai.md section 3).
-- Idempotent: safe to run on every deploy. Apply after commerce-v2.sql. Run grants.sql again afterwards.
BEGIN;

-- 3.1 Signup (R1): 6-digit code, wrong-attempt counter, purpose, 10 minutes.
ALTER TABLE commerce.email_challenge ADD COLUMN IF NOT EXISTS attempts integer NOT NULL DEFAULT 0;
ALTER TABLE commerce.email_challenge ADD COLUMN IF NOT EXISTS purpose text NOT NULL DEFAULT 'signup';
ALTER TABLE commerce.email_challenge DROP CONSTRAINT IF EXISTS email_challenge_purpose_check;
ALTER TABLE commerce.email_challenge ADD CONSTRAINT email_challenge_purpose_check CHECK (purpose IN ('signup','reset'));
ALTER TABLE commerce.email_challenge ALTER COLUMN expires SET DEFAULT now()+interval '10 minutes';

ALTER TABLE commerce.identity ADD COLUMN IF NOT EXISTS phone text;
ALTER TABLE commerce.identity ADD COLUMN IF NOT EXISTS terms_version text;
ALTER TABLE commerce.identity ADD COLUMN IF NOT EXISTS terms_at timestamptz;
ALTER TABLE commerce.identity ADD COLUMN IF NOT EXISTS terms_ip text;

-- Rate limits (R1.2, R8.7). Rows older than 2 days are removed by the mail sender.
CREATE TABLE IF NOT EXISTS commerce.rate_event (
  kind text NOT NULL, key text NOT NULL, at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS rate_event_lookup ON commerce.rate_event (kind, key, at);

-- 3.2 Receiving bank account (R2.6) and orders (R2).
CREATE TABLE IF NOT EXISTS commerce.bank_account (
  id uuid PRIMARY KEY, bin text CHECK (bin ~ '^[0-9]{6}$'), bank_name text NOT NULL,
  account_no text NOT NULL CHECK (account_no ~ '^[0-9A-Za-z]{4,19}$'), holder text NOT NULL,
  state text NOT NULL DEFAULT 'proposed' CHECK (state IN ('proposed','active','retired','rejected')),
  note text NOT NULL DEFAULT '', proposed_by text NOT NULL, decided_by text, decided_at timestamptz,
  decision_note text NOT NULL DEFAULT '', created_at timestamptz NOT NULL DEFAULT now(),
  CHECK (decided_by IS NULL OR decided_by <> proposed_by)
);
CREATE UNIQUE INDEX IF NOT EXISTS bank_account_one_active ON commerce.bank_account ((true)) WHERE state='active';
CREATE UNIQUE INDEX IF NOT EXISTS bank_account_one_proposed ON commerce.bank_account ((true)) WHERE state='proposed';
-- First run: the account printed on the price list becomes the active account. BIN stays empty until the PO provides it.
INSERT INTO commerce.bank_account (id, bank_name, account_no, holder, state, proposed_by, decided_by, decided_at, note)
SELECT gen_random_uuid(), o.bank_name, regexp_replace(o.bank_account, '[^0-9A-Za-z]', '', 'g'), o.beneficiary,
       'active', 'migration', 'migration-approved', now(), 'Lấy từ commerce.offer'
FROM (SELECT bank_name, bank_account, beneficiary FROM commerce.offer
      WHERE enabled ORDER BY effective_from DESC LIMIT 1) o
WHERE NOT EXISTS (SELECT 1 FROM commerce.bank_account)
  AND regexp_replace(o.bank_account, '[^0-9A-Za-z]', '', 'g') ~ '^[0-9A-Za-z]{4,19}$';

ALTER TABLE commerce.orders ADD COLUMN IF NOT EXISTS buyer_kind text;
ALTER TABLE commerce.orders ADD COLUMN IF NOT EXISTS phone text;
ALTER TABLE commerce.orders ADD COLUMN IF NOT EXISTS bank_account_id uuid REFERENCES commerce.bank_account;
ALTER TABLE commerce.orders ADD COLUMN IF NOT EXISTS bank_bin text;
ALTER TABLE commerce.orders DROP CONSTRAINT IF EXISTS orders_buyer_kind_check;
ALTER TABLE commerce.orders ADD CONSTRAINT orders_buyer_kind_check CHECK (buyer_kind IS NULL OR buyer_kind IN ('company','household','person'));
-- New state 'confirming': the buyer reported a transfer; the order no longer expires on its own (Q1).
DO $$ DECLARE c text; BEGIN
  FOR c IN SELECT conname FROM pg_constraint WHERE conrelid='commerce.orders'::regclass AND contype='c'
    AND pg_get_constraintdef(oid) LIKE '%state%pending%paid%' LOOP
    EXECUTE format('ALTER TABLE commerce.orders DROP CONSTRAINT %I', c);
  END LOOP;
END $$;
ALTER TABLE commerce.orders ADD CONSTRAINT orders_state_check CHECK (state IN ('pending','confirming','paid','cancelled','expired'));
DROP INDEX IF EXISTS commerce.commerce_pending_order;
CREATE UNIQUE INDEX IF NOT EXISTS commerce_open_order ON commerce.orders(workspace) WHERE state IN ('pending','confirming');

-- Invoice details saved as the default for the next order (R2.2).
CREATE TABLE IF NOT EXISTS commerce.billing_profile (
  workspace uuid PRIMARY KEY REFERENCES commerce.workspace, buyer_kind text NOT NULL, buyer_name text NOT NULL,
  buyer_tax text NOT NULL DEFAULT '', address text NOT NULL, email text NOT NULL, phone text NOT NULL,
  updated_at timestamptz NOT NULL DEFAULT now()
);

-- 3.3 Transfer reports, manual entries and evidence files (R3, R4, R8.1).
CREATE TABLE IF NOT EXISTS commerce.payment_file (
  id uuid PRIMARY KEY, sha256 text NOT NULL, name text NOT NULL,
  content_type text NOT NULL CHECK (content_type IN ('image/jpeg','image/png','application/pdf')),
  size integer NOT NULL CHECK (size BETWEEN 1 AND 10485760), content bytea NOT NULL,
  uploaded_by text NOT NULL, uploader_kind text NOT NULL CHECK (uploader_kind IN ('customer','operator')),
  workspace uuid REFERENCES commerce.workspace, created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS payment_file_sha ON commerce.payment_file (sha256);

CREATE TABLE IF NOT EXISTS commerce.payment_claim (
  id uuid PRIMARY KEY, order_id uuid NOT NULL REFERENCES commerce.orders, user_id text NOT NULL,
  amount bigint NOT NULL CHECK (amount > 0), paid_at timestamptz NOT NULL, bank text NOT NULL DEFAULT '',
  file_id uuid REFERENCES commerce.payment_file,
  state text NOT NULL DEFAULT 'open' CHECK (state IN ('open','used','rejected')),
  reject_code text, reject_message text NOT NULL DEFAULT '', handled_by text, handled_at timestamptz,
  ip text NOT NULL DEFAULT '', user_agent text NOT NULL DEFAULT '', created_at timestamptz NOT NULL DEFAULT now()
);
ALTER TABLE commerce.payment_claim ADD COLUMN IF NOT EXISTS user_agent text NOT NULL DEFAULT '';
CREATE INDEX IF NOT EXISTS payment_claim_open ON commerce.payment_claim (created_at) WHERE state='open';
CREATE INDEX IF NOT EXISTS payment_claim_order ON commerce.payment_claim (order_id);

-- An operator's proposal. A commerce.receipt is created only when a second person approves it.
CREATE TABLE IF NOT EXISTS commerce.payment_entry (
  id uuid PRIMARY KEY, bank_account_id uuid NOT NULL REFERENCES commerce.bank_account,
  reference text NOT NULL CHECK (length(reference) BETWEEN 3 AND 80), amount bigint NOT NULL CHECK (amount > 0),
  paid_at timestamptz NOT NULL, memo text NOT NULL CHECK (length(memo) BETWEEN 1 AND 500),
  order_id uuid NOT NULL REFERENCES commerce.orders, claim_id uuid REFERENCES commerce.payment_claim,
  action text NOT NULL CHECK (action IN ('allocate','split','reopen')),
  memo_override text NOT NULL DEFAULT '', note text NOT NULL DEFAULT '',
  proposed_by text NOT NULL, decided_by text, decided_at timestamptz, decision_note text NOT NULL DEFAULT '',
  state text NOT NULL DEFAULT 'proposed' CHECK (state IN ('proposed','approved','returned')),
  receipt_source text, receipt_reference text, created_at timestamptz NOT NULL DEFAULT now(),
  CHECK (decided_by IS NULL OR decided_by <> proposed_by)
);
-- One bank reference has at most one open or approved entry per receiving account (R4.4).
CREATE UNIQUE INDEX IF NOT EXISTS payment_entry_reference ON commerce.payment_entry (bank_account_id, lower(reference))
  WHERE state IN ('proposed','approved');
CREATE TABLE IF NOT EXISTS commerce.payment_entry_file (
  entry_id uuid NOT NULL REFERENCES commerce.payment_entry, file_id uuid NOT NULL REFERENCES commerce.payment_file,
  PRIMARY KEY (entry_id, file_id)
);
-- Overpayment waiting for a refund (R4.9) and money that arrived after the buyer chose a refund (R4.10).
CREATE TABLE IF NOT EXISTS commerce.refund (
  id uuid PRIMARY KEY, source text NOT NULL, reference text NOT NULL, amount bigint NOT NULL CHECK (amount > 0),
  order_id uuid REFERENCES commerce.orders, state text NOT NULL DEFAULT 'open' CHECK (state IN ('open','done')),
  done_reference text, done_by text, done_at timestamptz, created_at timestamptz NOT NULL DEFAULT now(),
  FOREIGN KEY (source, reference) REFERENCES commerce.receipt
);

-- 3.4 Mail queue (R5.3).
CREATE TABLE IF NOT EXISTS commerce.mail_outbox (
  id bigserial PRIMARY KEY, event_key text NOT NULL UNIQUE, template text NOT NULL, recipient text NOT NULL,
  data jsonb NOT NULL DEFAULT '{}', priority smallint NOT NULL DEFAULT 5,
  state text NOT NULL DEFAULT 'queued' CHECK (state IN ('queued','sent','failed','skipped')),
  attempts integer NOT NULL DEFAULT 0, next_attempt timestamptz NOT NULL DEFAULT now(),
  sent_at timestamptz, message_id text, last_error text, workspace uuid, order_id uuid,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS mail_outbox_due ON commerce.mail_outbox (priority, next_attempt) WHERE state='queued';
CREATE INDEX IF NOT EXISTS mail_outbox_order ON commerce.mail_outbox (order_id);
CREATE INDEX IF NOT EXISTS mail_outbox_sent ON commerce.mail_outbox (sent_at) WHERE state='sent';
CREATE TABLE IF NOT EXISTS commerce.mail_bounce (email text PRIMARY KEY, reason text NOT NULL, at timestamptz NOT NULL DEFAULT now());

-- In-app notices read marker (R8.3).
CREATE TABLE IF NOT EXISTS commerce.notice_read (
  workspace uuid NOT NULL REFERENCES commerce.workspace, user_id text NOT NULL, read_until timestamptz NOT NULL,
  PRIMARY KEY (workspace, user_id)
);

-- Template and priority for an in-app notice, by event key prefix (plan section 3.4).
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
    WHEN event_key LIKE 'invoice-%' THEN 'E14'
    WHEN event_key LIKE 'renew-%' THEN 'E15'
    WHEN event_key LIKE 'quote-%' THEN 'E17'
    WHEN event_key LIKE 'reconcile-%' THEN 'E18'
    ELSE 'G00' END AS t) m,
  LATERAL (SELECT CASE WHEN m.t IN ('E05','E09','E10','E11') THEN 3 WHEN m.t IN ('E08','E13') THEN 4 ELSE 5 END AS p) q
$$;

-- Notices become mail through the shared queue. Owners and billing managers receive them;
-- the invoice email of the order also receives E05, E09, E10 and E14. Book requests go to the owner only.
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
      AND (ms.role='owner' OR (ms.role='billing' AND m.template NOT IN ('E12','E13')))
    UNION
    SELECT lower(o.email) FROM commerce.orders o
    WHERE o.id=NEW.order_id AND m.template IN ('E05','E09','E10','E14') AND o.email IS NOT NULL AND o.email<>''
  ) r
  WHERE NOT EXISTS (SELECT 1 FROM commerce.mail_bounce b WHERE b.email=r.email)
  ON CONFLICT (event_key) DO NOTHING;
  -- G10: when the service is ready, a "paid" mail still held for the same order is folded into this one.
  IF NEW.event_key LIKE 'ready-%' THEN
    UPDATE commerce.mail_outbox SET state='skipped', last_error='merged into ready'
    WHERE state='queued' AND event_key LIKE 'paid-'||substr(NEW.event_key,7)||':%';
  END IF;
  RETURN NEW;
END $$;
DROP TRIGGER IF EXISTS queue_notice ON commerce.notice;
CREATE TRIGGER queue_notice AFTER INSERT ON commerce.notice FOR EACH ROW EXECUTE FUNCTION commerce.enqueue_notice();

-- One-time copy of notice mail that was still waiting in the old queue. notice_mail stays for reference only.
INSERT INTO commerce.mail_outbox(event_key,template,recipient,data,priority,next_attempt,workspace,order_id)
SELECT q.event_key||':'||lower(u.email), (commerce.mail_template(q.event_key)).template, lower(u.email),
       jsonb_build_object('workspace',n.workspace,'eventKey',n.event_key,'title',n.title,'order',n.order_id,'expectedEnd',n.expected_end),
       (commerce.mail_template(q.event_key)).priority, q.next_attempt, n.workspace, n.order_id
FROM commerce.notice_mail q JOIN commerce.notice n USING (workspace,event_key) JOIN public.k_users u ON u.u_id=q.uid
WHERE q.sent_at IS NULL AND u.email IS NOT NULL AND u.email<>''
  AND NOT EXISTS (SELECT 1 FROM commerce.mail_outbox x WHERE x.event_key=q.event_key||':'||lower(u.email))
ON CONFLICT (event_key) DO NOTHING;
UPDATE commerce.notice_mail SET sent_at=now() WHERE sent_at IS NULL;

COMMIT;
