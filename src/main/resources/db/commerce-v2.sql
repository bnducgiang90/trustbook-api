-- TrustBook commerce, second set of changes (BA spec G01-G12). Idempotent: safe to run on every deploy.
-- Apply after commerce.sql, purchase-workflow.sql, purchase-ledger.sql and uat-workflow.sql.
-- New tables need grants for the application role (see docs/deploy-checklist.md).
BEGIN;

-- G07: marketing consent is separate from contract consent and defaults to no.
ALTER TABLE commerce.identity ADD COLUMN IF NOT EXISTS marketing boolean NOT NULL DEFAULT false;
ALTER TABLE commerce.identity ADD COLUMN IF NOT EXISTS marketing_at timestamptz;

-- G01: price list by version with an effective period. Existing rows become effective from 2026-01-01.
ALTER TABLE commerce.offer ADD COLUMN IF NOT EXISTS effective_from timestamptz NOT NULL DEFAULT '2026-01-01T00:00:00+07:00';
ALTER TABLE commerce.offer ADD COLUMN IF NOT EXISTS effective_to timestamptz;
DO $$
DECLARE key_name text; key_cols name[];
BEGIN
  SELECT c.conname, array_agg(a.attname ORDER BY a.attname) INTO key_name, key_cols
  FROM pg_constraint c JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = ANY(c.conkey)
  WHERE c.conrelid = 'commerce.offer'::regclass AND c.contype = 'p' GROUP BY c.conname;
  IF key_cols = ARRAY['plan']::name[] THEN
    EXECUTE format('ALTER TABLE commerce.offer DROP CONSTRAINT %I', key_name);
    ALTER TABLE commerce.offer ADD PRIMARY KEY (plan, version);
  END IF;
END $$;
-- Two enabled versions of one plan may not be effective at the same moment.
CREATE OR REPLACE FUNCTION commerce.offer_no_overlap() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.enabled AND EXISTS (
    SELECT 1 FROM commerce.offer o
    WHERE o.plan = NEW.plan AND o.version <> NEW.version AND o.enabled
      AND tstzrange(o.effective_from, o.effective_to) && tstzrange(NEW.effective_from, NEW.effective_to)) THEN
    RAISE EXCEPTION 'Bảng giá % chồng thời gian hiệu lực với phiên bản khác của gói %', NEW.version, NEW.plan USING ERRCODE = '23P01';
  END IF;
  RETURN NEW;
END $$;
DROP TRIGGER IF EXISTS offer_no_overlap ON commerce.offer;
CREATE TRIGGER offer_no_overlap BEFORE INSERT OR UPDATE ON commerce.offer FOR EACH ROW EXECUTE FUNCTION commerce.offer_no_overlap();

-- G02: order kind. Orders placed after the workspace already had a service period are renewals.
DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                 WHERE table_schema = 'commerce' AND table_name = 'orders' AND column_name = 'kind') THEN
    ALTER TABLE commerce.orders ADD COLUMN kind text NOT NULL DEFAULT 'new';
    UPDATE commerce.orders o SET kind = 'renew'
    WHERE EXISTS (SELECT 1 FROM commerce.orders p WHERE p.workspace = o.workspace AND p.period_start IS NOT NULL AND p.period_start < o.accepted_at);
    ALTER TABLE commerce.orders ADD CONSTRAINT orders_kind_check CHECK (kind IN ('new', 'renew', 'change', 'addon'));
  END IF;
END $$;
ALTER TABLE commerce.orders ADD COLUMN IF NOT EXISTS effective_at timestamptz;
-- A plan change that keeps the current end date has 0 extra months.
ALTER TABLE commerce.orders DROP CONSTRAINT IF EXISTS orders_months_check;
ALTER TABLE commerce.orders ADD CONSTRAINT orders_months_check CHECK (months IN (0, 1, 3, 6, 12));

-- G12: people allowed into the operations console. can_approve marks the second person for money-related steps.
CREATE TABLE IF NOT EXISTS commerce.operator (
  user_id text PRIMARY KEY, name text NOT NULL, can_approve boolean NOT NULL DEFAULT false,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE IF NOT EXISTS commerce.ops_log (
  id bigserial PRIMARY KEY, at timestamptz NOT NULL DEFAULT now(), actor text NOT NULL,
  action text NOT NULL, ref text NOT NULL, detail jsonb NOT NULL DEFAULT '{}'
);

-- G02: quotes for plan change and add-ons. Prepared by one operator, approved by another, accepted by the buyer.
CREATE TABLE IF NOT EXISTS commerce.quote (
  id uuid PRIMARY KEY, workspace uuid NOT NULL REFERENCES commerce.workspace, request_id uuid REFERENCES commerce.service_request,
  kind text NOT NULL CHECK (kind IN ('change', 'addon')),
  from_plan text, to_plan text NOT NULL CHECK (to_plan IN ('Mini', 'Basic', 'Pro', 'Partner')),
  months integer NOT NULL CHECK (months IN (0, 1, 6, 12)), units integer NOT NULL CHECK (units > 0), seats integer NOT NULL CHECK (seats > 0),
  effective_at timestamptz NOT NULL, lines jsonb NOT NULL, tax bigint NOT NULL, total bigint NOT NULL CHECK (total > 0),
  valid_until timestamptz NOT NULL,
  state text NOT NULL DEFAULT 'draft' CHECK (state IN ('draft', 'sent', 'accepted', 'expired', 'withdrawn')),
  prepared_by text NOT NULL, approved_by text, order_id uuid REFERENCES commerce.orders, keep_units jsonb,
  history jsonb NOT NULL DEFAULT '[]', created_at timestamptz NOT NULL DEFAULT now(),
  CHECK (approved_by IS NULL OR approved_by <> prepared_by)
);
ALTER TABLE commerce.orders ADD COLUMN IF NOT EXISTS quote_id uuid REFERENCES commerce.quote;

-- G02: after a downgrade, units above the new limit stay readable and exportable but take no new entries.
ALTER TABLE commerce.unit ADD COLUMN IF NOT EXISTS read_only boolean NOT NULL DEFAULT false;

-- G12: manual handling of a receipt held for reconciliation. One operator proposes, a second one with can_approve applies it.
CREATE TABLE IF NOT EXISTS commerce.receipt_case (
  id uuid PRIMARY KEY, source text NOT NULL, reference text NOT NULL,
  action text NOT NULL CHECK (action IN ('allocate', 'refund')), order_id uuid REFERENCES commerce.orders,
  evidence text NOT NULL, proposed_by text NOT NULL, decided_by text,
  state text NOT NULL DEFAULT 'proposed' CHECK (state IN ('proposed', 'applied', 'rejected')),
  created_at timestamptz NOT NULL DEFAULT now(), decided_at timestamptz,
  FOREIGN KEY (source, reference) REFERENCES commerce.receipt,
  CHECK (decided_by IS NULL OR decided_by <> proposed_by),
  CHECK (action <> 'allocate' OR order_id IS NOT NULL)
);
CREATE UNIQUE INDEX IF NOT EXISTS receipt_case_open ON commerce.receipt_case (source, reference) WHERE state = 'proposed';
-- G12: when a book opening request arrived, for the review queue target.
ALTER TABLE commerce.unit_request ADD COLUMN IF NOT EXISTS created_at timestamptz NOT NULL DEFAULT now();

COMMIT;
