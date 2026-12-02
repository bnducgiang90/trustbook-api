-- Supplemental workspace records. Existing accounting tables are read by the portal.
BEGIN;
CREATE SCHEMA IF NOT EXISTS portal_v2;
CREATE TABLE IF NOT EXISTS portal_v2.work_item (
    mst text NOT NULL,
    owner_id text NOT NULL,
    category text NOT NULL,
    item_id uuid NOT NULL,
    title text NOT NULL,
    work_date date NOT NULL,
    details jsonb NOT NULL DEFAULT '{}',
    version integer NOT NULL DEFAULT 1,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (mst, owner_id, category, item_id)
);
CREATE INDEX IF NOT EXISTS work_item_calendar ON portal_v2.work_item (mst, owner_id, category, work_date);
CREATE TABLE IF NOT EXISTS portal_v2.invoice_inbox (
    mst text NOT NULL, seller text NOT NULL, buyer text NOT NULL, series text NOT NULL,
    form text NOT NULL, number text NOT NULL, invoice_date date NOT NULL, partner text,
    net numeric, tax numeric, gross numeric NOT NULL, currency text NOT NULL,
    imported_by text NOT NULL, imported_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (mst, seller, series, form, number)
);
CREATE TABLE IF NOT EXISTS portal_v2.report_share (
    id uuid PRIMARY KEY, mst text NOT NULL, owner_id text NOT NULL, report_id uuid NOT NULL,
    title text NOT NULL, details jsonb NOT NULL, valid_until date NOT NULL, created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS share_owner ON portal_v2.report_share (mst,owner_id,valid_until);
CREATE TABLE IF NOT EXISTS portal_v2.unit_access (
    mst text NOT NULL, user_id text NOT NULL,
    role text NOT NULL CHECK (role IN ('accountant','manager')),
    may_create_unit boolean NOT NULL DEFAULT false,
    PRIMARY KEY (mst,user_id)
);
CREATE TABLE IF NOT EXISTS portal_v2.provisioned_login (
    username text PRIMARY KEY
);
CREATE TABLE IF NOT EXISTS portal_v2.unit_profile (
    mst text PRIMARY KEY, mode text NOT NULL CHECK (mode IN ('household','sme','enterprise','agency'))
);
CREATE TABLE IF NOT EXISTS portal_v2.invoice_connection (
    id uuid PRIMARY KEY, mst text NOT NULL, title text NOT NULL, digest text UNIQUE NOT NULL,
    owner_id text NOT NULL, expires_at timestamptz NOT NULL,
    last_received timestamptz, received bigint NOT NULL DEFAULT 0, revoked boolean NOT NULL DEFAULT false
);
COMMIT;
