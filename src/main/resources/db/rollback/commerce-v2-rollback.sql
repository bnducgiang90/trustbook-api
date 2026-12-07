-- Rollback of commerce-v2.sql (BA spec G23). Run only after the previous application version is back in service
-- and only when the steps in docs/deploy-checklist.md section 5 say a schema rollback is needed.
-- The previous version runs on the new schema, so redeploying the old jar is normally enough.
-- This script stops without changes when data exists that the old schema cannot hold.
BEGIN;

DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM commerce.orders WHERE kind IN ('change', 'addon')) THEN
    RAISE EXCEPTION 'Có đơn đổi gói hoặc mua thêm. Không rollback schema, giữ jar cũ trên schema mới.';
  END IF;
  IF EXISTS (SELECT 1 FROM commerce.offer GROUP BY plan HAVING count(*) > 1) THEN
    RAISE EXCEPTION 'Có nhiều phiên bản giá cho một gói. Xóa phiên bản không dùng trước khi rollback.';
  END IF;
  IF EXISTS (SELECT 1 FROM commerce.unit WHERE read_only) THEN
    RAISE EXCEPTION 'Có đơn vị đang chỉ đọc sau hạ gói. Xử lý phạm vi đơn vị trước khi rollback.';
  END IF;
  IF EXISTS (SELECT 1 FROM commerce.receipt_case WHERE state = 'proposed') THEN
    RAISE EXCEPTION 'Còn đề xuất đối soát chờ duyệt. Duyệt hoặc từ chối trước khi rollback.';
  END IF;
END $$;

-- Keep a copy of operator records and the operations log; they are evidence.
CREATE SCHEMA IF NOT EXISTS commerce_archive;
CREATE TABLE IF NOT EXISTS commerce_archive.ops_log AS SELECT * FROM commerce.ops_log WITH NO DATA;
INSERT INTO commerce_archive.ops_log SELECT * FROM commerce.ops_log;
CREATE TABLE IF NOT EXISTS commerce_archive.receipt_case AS SELECT * FROM commerce.receipt_case WITH NO DATA;
INSERT INTO commerce_archive.receipt_case SELECT * FROM commerce.receipt_case;
CREATE TABLE IF NOT EXISTS commerce_archive.quote AS SELECT * FROM commerce.quote WITH NO DATA;
INSERT INTO commerce_archive.quote SELECT * FROM commerce.quote;
CREATE TABLE IF NOT EXISTS commerce_archive.plan_copy AS SELECT * FROM commerce.plan_copy WITH NO DATA;
INSERT INTO commerce_archive.plan_copy SELECT * FROM commerce.plan_copy;

DROP TABLE IF EXISTS commerce.plan_copy;
ALTER TABLE commerce.unit_request DROP COLUMN IF EXISTS created_at;
DROP TABLE IF EXISTS commerce.receipt_case;
ALTER TABLE commerce.unit DROP COLUMN IF EXISTS read_only;
ALTER TABLE commerce.orders DROP COLUMN IF EXISTS quote_id;
DROP TABLE IF EXISTS commerce.quote;
DROP TABLE IF EXISTS commerce.ops_log;
DROP TABLE IF EXISTS commerce.operator;
ALTER TABLE commerce.orders DROP CONSTRAINT IF EXISTS orders_months_check;
ALTER TABLE commerce.orders ADD CONSTRAINT orders_months_check CHECK (months IN (1, 3, 6, 12));
ALTER TABLE commerce.orders DROP COLUMN IF EXISTS effective_at;
ALTER TABLE commerce.orders DROP CONSTRAINT IF EXISTS orders_kind_check;
ALTER TABLE commerce.orders DROP COLUMN IF EXISTS kind;
DROP TRIGGER IF EXISTS offer_no_overlap ON commerce.offer;
DROP FUNCTION IF EXISTS commerce.offer_no_overlap();
ALTER TABLE commerce.offer DROP CONSTRAINT IF EXISTS offer_pkey;
ALTER TABLE commerce.offer ADD PRIMARY KEY (plan);
ALTER TABLE commerce.offer DROP COLUMN IF EXISTS effective_to;
ALTER TABLE commerce.offer DROP COLUMN IF EXISTS effective_from;
ALTER TABLE commerce.identity DROP COLUMN IF EXISTS marketing_at;
ALTER TABLE commerce.identity DROP COLUMN IF EXISTS marketing;

COMMIT;
