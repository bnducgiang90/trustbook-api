-- Rollback of commerce-v3.sql. Run only after the previous application version is back in service
-- and only when docs/deploy-checklist.md section 5 says a schema rollback is needed.
-- Stops without changes when data exists that the old schema cannot hold.
BEGIN;

DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM commerce.orders WHERE state = 'confirming') THEN
    RAISE EXCEPTION 'Còn đơn đang xác nhận thanh toán. Xử lý xong các báo chuyển khoản trước khi rollback.';
  END IF;
  IF EXISTS (SELECT 1 FROM commerce.payment_entry WHERE state = 'proposed') THEN
    RAISE EXCEPTION 'Còn ghi nhận chuyển khoản chờ duyệt. Duyệt hoặc trả lại trước khi rollback.';
  END IF;
  IF EXISTS (SELECT 1 FROM commerce.refund WHERE state = 'open') THEN
    RAISE EXCEPTION 'Còn hồ sơ hoàn tiền đang mở. Hoàn tất trước khi rollback.';
  END IF;
END $$;

-- Keep a copy of every new record; payment evidence and mail history are records of what happened.
CREATE SCHEMA IF NOT EXISTS commerce_archive;
CREATE TABLE IF NOT EXISTS commerce_archive.bank_account AS SELECT * FROM commerce.bank_account WITH NO DATA;
INSERT INTO commerce_archive.bank_account SELECT * FROM commerce.bank_account;
CREATE TABLE IF NOT EXISTS commerce_archive.payment_file AS SELECT * FROM commerce.payment_file WITH NO DATA;
INSERT INTO commerce_archive.payment_file SELECT * FROM commerce.payment_file;
CREATE TABLE IF NOT EXISTS commerce_archive.payment_claim AS SELECT * FROM commerce.payment_claim WITH NO DATA;
INSERT INTO commerce_archive.payment_claim SELECT * FROM commerce.payment_claim;
CREATE TABLE IF NOT EXISTS commerce_archive.payment_entry AS SELECT * FROM commerce.payment_entry WITH NO DATA;
INSERT INTO commerce_archive.payment_entry SELECT * FROM commerce.payment_entry;
CREATE TABLE IF NOT EXISTS commerce_archive.payment_entry_file AS SELECT * FROM commerce.payment_entry_file WITH NO DATA;
INSERT INTO commerce_archive.payment_entry_file SELECT * FROM commerce.payment_entry_file;
CREATE TABLE IF NOT EXISTS commerce_archive.refund AS SELECT * FROM commerce.refund WITH NO DATA;
INSERT INTO commerce_archive.refund SELECT * FROM commerce.refund;
CREATE TABLE IF NOT EXISTS commerce_archive.mail_outbox AS SELECT * FROM commerce.mail_outbox WITH NO DATA;
INSERT INTO commerce_archive.mail_outbox SELECT * FROM commerce.mail_outbox;
CREATE TABLE IF NOT EXISTS commerce_archive.billing_profile AS SELECT * FROM commerce.billing_profile WITH NO DATA;
INSERT INTO commerce_archive.billing_profile SELECT * FROM commerce.billing_profile;
-- Columns dropped below: terms consent is legal evidence, and orders keep buyer kind, phone and receiving account.
CREATE TABLE IF NOT EXISTS commerce_archive.identity_v3 AS
  SELECT email, user_id, phone, terms_version, terms_at, terms_ip, now() AS archived_at FROM commerce.identity WITH NO DATA;
INSERT INTO commerce_archive.identity_v3
  SELECT email, user_id, phone, terms_version, terms_at, terms_ip, now() FROM commerce.identity
  WHERE phone IS NOT NULL OR terms_version IS NOT NULL;
CREATE TABLE IF NOT EXISTS commerce_archive.orders_v3 AS
  SELECT id, buyer_kind, phone, bank_account_id, bank_bin, now() AS archived_at FROM commerce.orders WITH NO DATA;
INSERT INTO commerce_archive.orders_v3
  SELECT id, buyer_kind, phone, bank_account_id, bank_bin, now() FROM commerce.orders
  WHERE buyer_kind IS NOT NULL OR phone IS NOT NULL OR bank_account_id IS NOT NULL;
-- Mail still queued is not sent by the previous version; it stays in commerce_archive.mail_outbox.

-- Old notice trigger: one row per owner and billing member in notice_mail.
CREATE OR REPLACE FUNCTION commerce.enqueue_notice() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 INSERT INTO commerce.notice_mail(workspace,event_key,uid)
 SELECT NEW.workspace,NEW.event_key,m.user_id FROM commerce.membership m WHERE m.workspace=NEW.workspace AND m.role IN ('owner','billing')
 ON CONFLICT DO NOTHING;
 RETURN NEW;
END $$;
DROP FUNCTION IF EXISTS commerce.mail_template(text);

DROP TABLE IF EXISTS commerce.notice_read;
DROP TABLE IF EXISTS commerce.mail_bounce;
DROP TABLE IF EXISTS commerce.mail_outbox;
DROP TABLE IF EXISTS commerce.refund;
DROP TABLE IF EXISTS commerce.payment_entry_file;
DROP TABLE IF EXISTS commerce.payment_entry;
DROP TABLE IF EXISTS commerce.payment_claim;
DROP TABLE IF EXISTS commerce.payment_file;
DROP TABLE IF EXISTS commerce.billing_profile;

DROP INDEX IF EXISTS commerce.commerce_open_order;
CREATE UNIQUE INDEX IF NOT EXISTS commerce_pending_order ON commerce.orders(workspace) WHERE state='pending';
ALTER TABLE commerce.orders DROP CONSTRAINT IF EXISTS orders_state_check;
ALTER TABLE commerce.orders ADD CONSTRAINT orders_state_check CHECK (state IN ('pending','paid','cancelled','expired'));
ALTER TABLE commerce.orders DROP CONSTRAINT IF EXISTS orders_buyer_kind_check;
ALTER TABLE commerce.orders DROP COLUMN IF EXISTS bank_bin;
ALTER TABLE commerce.orders DROP COLUMN IF EXISTS bank_account_id;
ALTER TABLE commerce.orders DROP COLUMN IF EXISTS phone;
ALTER TABLE commerce.orders DROP COLUMN IF EXISTS buyer_kind;
DROP TABLE IF EXISTS commerce.bank_account;

DROP TABLE IF EXISTS commerce.rate_event;
ALTER TABLE commerce.identity DROP COLUMN IF EXISTS terms_ip;
ALTER TABLE commerce.identity DROP COLUMN IF EXISTS terms_at;
ALTER TABLE commerce.identity DROP COLUMN IF EXISTS terms_version;
ALTER TABLE commerce.identity DROP COLUMN IF EXISTS phone;
ALTER TABLE commerce.email_challenge ALTER COLUMN expires SET DEFAULT now()+interval '15 minutes';
ALTER TABLE commerce.email_challenge DROP CONSTRAINT IF EXISTS email_challenge_purpose_check;
ALTER TABLE commerce.email_challenge DROP COLUMN IF EXISTS purpose;
ALTER TABLE commerce.email_challenge DROP COLUMN IF EXISTS attempts;

COMMIT;
