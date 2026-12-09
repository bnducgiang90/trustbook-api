-- Rollback of product-v3.sql. Book requests keep their rows; the new states fall back to pending so the old console sees them.
-- Staff rows are kept in commerce_archive for audit before the table is dropped.
BEGIN;
CREATE SCHEMA IF NOT EXISTS commerce_archive;
CREATE TABLE IF NOT EXISTS commerce_archive.staff AS SELECT * FROM commerce.staff WITH NO DATA;
INSERT INTO commerce_archive.staff SELECT * FROM commerce.staff;
DROP TRIGGER IF EXISTS operator_to_staff ON commerce.operator;
DROP FUNCTION IF EXISTS commerce.operator_to_staff();
DROP TABLE IF EXISTS commerce.staff_pass;
DROP TABLE IF EXISTS commerce.staff;
DROP TABLE IF EXISTS commerce.unit_request_file;
ALTER TABLE commerce.unit_request DROP CONSTRAINT IF EXISTS unit_request_status_check;
UPDATE commerce.unit_request SET status = 'pending' WHERE status IN ('awaiting_payment', 'in_review', 'need_info');
DROP INDEX IF EXISTS commerce.unit_request_order;
ALTER TABLE commerce.unit_request DROP COLUMN IF EXISTS order_id, DROP COLUMN IF EXISTS assignee, DROP COLUMN IF EXISTS info_request,
  DROP COLUMN IF EXISTS info_reply, DROP COLUMN IF EXISTS history, DROP COLUMN IF EXISTS lookup, DROP COLUMN IF EXISTS open_now,
  DROP COLUMN IF EXISTS open_note;
ALTER TABLE commerce.staff_notice DROP COLUMN IF EXISTS user_id;
UPDATE commerce.staff_notice SET link = replace(link, '/noi-bo', '/van-hanh') WHERE link LIKE '/noi-bo%';
UPDATE commerce.staff_notice SET role = 'ops';
COMMIT;
-- Then run product-v1.sql again to restore commerce.staff_notice_arrived(), and commerce-v3.sql's mail functions
-- (commerce.mail_template, commerce.enqueue_notice) if E19 must stop.
