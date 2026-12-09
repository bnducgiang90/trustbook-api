-- Rollback of product-v4.sql. Guards and history capture stop; the logs, voucher history and trial rows are kept
-- in the archive schemas for audit before their tables are dropped. Vouchers and opening balances are not touched.
BEGIN;

-- Period locks and voucher history.
DO $$
DECLARE t record;
BEGIN
  FOR t IN SELECT event_object_table AS name FROM information_schema.triggers
           WHERE trigger_schema = 'public' AND trigger_name IN ('period_guard', 'voucher_history', 'opening_guard')
           GROUP BY event_object_table
  LOOP
    EXECUTE format('DROP TRIGGER IF EXISTS period_guard ON public.%I', t.name);
    EXECUTE format('DROP TRIGGER IF EXISTS voucher_history ON public.%I', t.name);
    EXECUTE format('DROP TRIGGER IF EXISTS opening_guard ON public.%I', t.name);
  END LOOP;
END $$;
DROP FUNCTION IF EXISTS portal_v2.period_guard();
DROP FUNCTION IF EXISTS portal_v2.voucher_history_capture();
DROP FUNCTION IF EXISTS portal_v2.opening_guard();

CREATE SCHEMA IF NOT EXISTS portal_v2_archive;
CREATE TABLE IF NOT EXISTS portal_v2_archive.period_lock AS SELECT * FROM portal_v2.period_lock WITH NO DATA;
INSERT INTO portal_v2_archive.period_lock SELECT * FROM portal_v2.period_lock;
CREATE TABLE IF NOT EXISTS portal_v2_archive.period_log AS SELECT * FROM portal_v2.period_log WITH NO DATA;
INSERT INTO portal_v2_archive.period_log SELECT * FROM portal_v2.period_log;
CREATE TABLE IF NOT EXISTS portal_v2_archive.voucher_history AS SELECT * FROM portal_v2.voucher_history WITH NO DATA;
INSERT INTO portal_v2_archive.voucher_history SELECT * FROM portal_v2.voucher_history;
CREATE TABLE IF NOT EXISTS portal_v2_archive.opening_lock AS SELECT * FROM portal_v2.opening_lock WITH NO DATA;
INSERT INTO portal_v2_archive.opening_lock SELECT * FROM portal_v2.opening_lock;
CREATE TABLE IF NOT EXISTS portal_v2_archive.opening_log AS SELECT * FROM portal_v2.opening_log WITH NO DATA;
INSERT INTO portal_v2_archive.opening_log SELECT * FROM portal_v2.opening_log;
DROP TABLE IF EXISTS portal_v2.period_lock, portal_v2.period_log, portal_v2.voucher_history,
  portal_v2.opening_lock, portal_v2.opening_log, portal_v2.notice_state;

-- Trials: workspaces keep their plan and end date, the old application treats them as a paid plan until it ends.
CREATE SCHEMA IF NOT EXISTS commerce_archive;
CREATE TABLE IF NOT EXISTS commerce_archive.trial AS SELECT * FROM commerce.trial WITH NO DATA;
INSERT INTO commerce_archive.trial SELECT * FROM commerce.trial;
DROP TABLE IF EXISTS commerce.trial;
DROP INDEX IF EXISTS commerce.unit_request_check_later;
ALTER TABLE commerce.unit_request DROP COLUMN IF EXISTS verify_note, DROP COLUMN IF EXISTS verified_at,
  DROP COLUMN IF EXISTS verified_by, DROP COLUMN IF EXISTS verify_result;

COMMIT;
