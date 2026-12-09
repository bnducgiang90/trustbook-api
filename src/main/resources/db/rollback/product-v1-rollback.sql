-- Rollback of product-v1.sql and catalog-template-tt99.sql. Run only after the previous application version is back
-- in service and only when docs/deploy-checklist.md section 5 says a schema rollback is needed.
-- Catalog rows already copied into units stay: they belong to the units now.
-- Manually recorded invoices are copied to commerce_archive before their columns are dropped.
BEGIN;

CREATE SCHEMA IF NOT EXISTS commerce_archive;
CREATE TABLE IF NOT EXISTS commerce_archive.invoice_file AS SELECT * FROM commerce.invoice_file WITH NO DATA;
INSERT INTO commerce_archive.invoice_file SELECT * FROM commerce.invoice_file;
CREATE TABLE IF NOT EXISTS commerce_archive.invoice_manual AS
  SELECT order_id, series, number, lookup_code, file_id, issued_by, recorded_at FROM commerce.invoice_request WITH NO DATA;
INSERT INTO commerce_archive.invoice_manual
  SELECT order_id, series, number, lookup_code, file_id, issued_by, recorded_at FROM commerce.invoice_request WHERE issued_by IS NOT NULL;
CREATE TABLE IF NOT EXISTS commerce_archive.unit_request_decline AS SELECT id, decline_code FROM commerce.unit_request WITH NO DATA;
INSERT INTO commerce_archive.unit_request_decline SELECT id, decline_code FROM commerce.unit_request WHERE decline_code IS NOT NULL;

DROP TRIGGER IF EXISTS staff_notice_book ON commerce.unit_request;
DROP TRIGGER IF EXISTS staff_notice_request ON commerce.service_request;
DROP TRIGGER IF EXISTS staff_notice_claim ON commerce.payment_claim;
DROP FUNCTION IF EXISTS commerce.staff_notice_arrived();
ALTER TABLE commerce.unit_request DROP COLUMN IF EXISTS decline_code;
DROP TABLE IF EXISTS commerce.staff_notice_read;
DROP TABLE IF EXISTS commerce.staff_notice;
ALTER TABLE commerce.invoice_request DROP COLUMN IF EXISTS series, DROP COLUMN IF EXISTS number,
  DROP COLUMN IF EXISTS lookup_code, DROP COLUMN IF EXISTS file_id, DROP COLUMN IF EXISTS issued_by, DROP COLUMN IF EXISTS recorded_at;
DROP TABLE IF EXISTS commerce.invoice_file;
DROP TABLE IF EXISTS portal_v2.unit_onboarding;

DROP FUNCTION IF EXISTS public.sp_seed_unit_catalog(text, text, text);
ALTER TABLE portal_v2.unit_profile DROP COLUMN IF EXISTS catalog_seeded_at, DROP COLUMN IF EXISTS catalog_template,
  DROP COLUMN IF EXISTS regime;
DROP TABLE IF EXISTS public.dm_template_warehouse;
DROP TABLE IF EXISTS public.dm_template_currency;
DROP TABLE IF EXISTS public.dm_template_account;
DROP TABLE IF EXISTS public.dm_template;

COMMIT;
