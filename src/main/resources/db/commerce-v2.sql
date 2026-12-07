-- TrustBook commerce, second set of changes (BA spec G01-G11). Idempotent: safe to run on every deploy.
-- Apply after commerce.sql, purchase-workflow.sql, purchase-ledger.sql and uat-workflow.sql.
BEGIN;

-- G07: marketing consent is separate from contract consent and defaults to no.
ALTER TABLE commerce.identity ADD COLUMN IF NOT EXISTS marketing boolean NOT NULL DEFAULT false;
ALTER TABLE commerce.identity ADD COLUMN IF NOT EXISTS marketing_at timestamptz;

COMMIT;
