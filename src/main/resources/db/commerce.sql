BEGIN;
CREATE SCHEMA IF NOT EXISTS commerce;
ALTER TABLE portal_v2.report_share ADD COLUMN IF NOT EXISTS recipient_id text;
CREATE TABLE IF NOT EXISTS commerce.email_challenge (
    email text PRIMARY KEY, digest text NOT NULL, sent_at timestamptz NOT NULL DEFAULT now(),
    expires timestamptz NOT NULL DEFAULT now()+interval '15 minutes'
);
CREATE TABLE IF NOT EXISTS commerce.identity (
    email text PRIMARY KEY, user_id text UNIQUE NOT NULL
);
CREATE TABLE IF NOT EXISTS commerce.offer (
    plan text PRIMARY KEY CHECK (plan IN ('Mini','Basic','Pro','Partner')),
    version text NOT NULL, monthly bigint NOT NULL CHECK (monthly BETWEEN 1 AND 1000000000000),
    tax_label text NOT NULL, tax_bps integer NOT NULL CHECK (tax_bps BETWEEN 0 AND 10000),
    units integer NOT NULL CHECK (units > 0), seats integer NOT NULL CHECK (seats > 0),
    terms_version text NOT NULL, terms text NOT NULL CHECK (length(trim(terms)) > 0),
    bank_name text NOT NULL, bank_account text NOT NULL, beneficiary text NOT NULL,
    enabled boolean NOT NULL DEFAULT false
);
CREATE TABLE IF NOT EXISTS commerce.workspace (
    id uuid PRIMARY KEY, name text NOT NULL, plan text, begins timestamptz, ends timestamptz,
    anchor integer, unit_limit integer, seat_limit integer
);
CREATE TABLE IF NOT EXISTS commerce.membership (
    workspace uuid REFERENCES commerce.workspace, user_id text NOT NULL,
    role text NOT NULL CHECK (role IN ('owner','billing','viewer','member')),
    PRIMARY KEY(workspace,user_id)
);
CREATE TABLE IF NOT EXISTS commerce.orders (
    id uuid PRIMARY KEY, workspace uuid NOT NULL REFERENCES commerce.workspace, created_by text NOT NULL,
    accepted_at timestamptz NOT NULL DEFAULT now(), expires timestamptz NOT NULL DEFAULT now()+interval '24 hours',
    buyer_name text NOT NULL, buyer_tax text NOT NULL, address text NOT NULL, email text NOT NULL,
    plan text NOT NULL, months integer NOT NULL CHECK (months IN (1,3,6,12)),
    offer_version text NOT NULL, terms_version text NOT NULL, terms text NOT NULL, monthly bigint NOT NULL,
    discount bigint NOT NULL, tax_label text NOT NULL, tax bigint NOT NULL, total bigint NOT NULL,
    units integer NOT NULL, seats integer NOT NULL, bank_name text NOT NULL, bank_account text NOT NULL,
    beneficiary text NOT NULL, transfer_code text UNIQUE NOT NULL CHECK (transfer_code ~ '^TB[0-9]{6}$'),
    allocated bigint NOT NULL DEFAULT 0 CHECK (allocated BETWEEN 0 AND total),
    state text NOT NULL DEFAULT 'pending' CHECK (state IN ('pending','paid','cancelled','expired')),
    paid_at timestamptz, period_start timestamptz, period_end timestamptz
);
CREATE UNIQUE INDEX IF NOT EXISTS commerce_pending_order ON commerce.orders(workspace) WHERE state='pending';
CREATE TABLE IF NOT EXISTS commerce.receipt (
    source text NOT NULL, reference text NOT NULL, amount bigint NOT NULL CHECK(amount>0),
    memo text NOT NULL, source_at timestamptz NOT NULL, received_at timestamptz NOT NULL DEFAULT now(),
    order_id uuid REFERENCES commerce.orders, allocated bigint NOT NULL DEFAULT 0,
    state text NOT NULL DEFAULT 'review', reason text,
    PRIMARY KEY(source,reference)
);
CREATE TABLE IF NOT EXISTS commerce.invoice_request (
    order_id uuid PRIMARY KEY REFERENCES commerce.orders, state text NOT NULL DEFAULT 'pending',
    created_at timestamptz NOT NULL DEFAULT now(), reference text
);
ALTER TABLE commerce.invoice_request ADD COLUMN IF NOT EXISTS issued_at timestamptz;
ALTER TABLE commerce.invoice_request ADD COLUMN IF NOT EXISTS lookup_url text;
CREATE TABLE IF NOT EXISTS commerce.service_request (
    id uuid PRIMARY KEY, workspace uuid REFERENCES commerce.workspace, kind text NOT NULL, email text NOT NULL,
    plan text, description text NOT NULL, applicant text, created_at timestamptz NOT NULL DEFAULT now(),
    state text NOT NULL DEFAULT 'open'
);
CREATE TABLE IF NOT EXISTS commerce.notice (
    workspace uuid NOT NULL REFERENCES commerce.workspace, event_key text NOT NULL, title text NOT NULL,
    order_id uuid, expected_end timestamptz, created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY(workspace,event_key)
);
CREATE TABLE IF NOT EXISTS commerce.unit (
    mst text PRIMARY KEY, workspace uuid NOT NULL REFERENCES commerce.workspace, opened date NOT NULL,
    mode text NOT NULL, name text NOT NULL
);
CREATE TABLE IF NOT EXISTS commerce.cash_period (
    mst text REFERENCES commerce.unit, month date NOT NULL, locked boolean NOT NULL DEFAULT false,
    PRIMARY KEY(mst,month)
);
ALTER TABLE commerce.unit ADD COLUMN IF NOT EXISTS structure text;
ALTER TABLE commerce.unit ADD COLUMN IF NOT EXISTS parent_mst text REFERENCES commerce.unit;
CREATE TABLE IF NOT EXISTS commerce.cash_entry (
    mst text NOT NULL REFERENCES commerce.unit, id uuid NOT NULL, day date NOT NULL,
    direction text NOT NULL CHECK(direction IN ('receipt','expense')),
    amount bigint NOT NULL CHECK(amount>0), memo text NOT NULL, actor text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(), PRIMARY KEY(mst,id)
);
CREATE INDEX IF NOT EXISTS cash_entry_by_day ON commerce.cash_entry(mst,day);
CREATE TABLE IF NOT EXISTS commerce.invitation (
    id uuid PRIMARY KEY, workspace uuid NOT NULL REFERENCES commerce.workspace,
    email text NOT NULL, role text NOT NULL CHECK (role IN ('billing','viewer','member')),
    mst text REFERENCES commerce.unit, issuer text NOT NULL, expires timestamptz NOT NULL DEFAULT now()+interval '7 days',
    accepted_at timestamptz, accepted_by text
);
CREATE TABLE IF NOT EXISTS commerce.unit_request (
    id uuid PRIMARY KEY, workspace uuid NOT NULL REFERENCES commerce.workspace, applicant text NOT NULL,
    mst text NOT NULL, name text NOT NULL, mode text NOT NULL, opened date NOT NULL, email text NOT NULL,
    status text NOT NULL DEFAULT 'pending', evidence text, reviewed_at timestamptz,
    UNIQUE(workspace,mst)
);
COMMIT;
