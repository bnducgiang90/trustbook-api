-- Rollback of TASK-BA-1712-UAT-9-FIX-BE. Run as the object owner, on a database where the migrations were applied.
--
-- Step 1. From commit c39ac26c3cdec571eb4baa523721ba795c6cddea, run again in this order:
--   portal-voucher-numbering-v1.sql, portal-read-v1.sql, portal-ba1712-b4r3-v1.sql,
--   portal-ba1712-c2-v1.sql, portal-ba1712-c3-v1.sql, commerce-ba1712-trial-v1.sql, then grants.sql.
-- Step 2. Run this file. Stop the application first: the newer procedures call the functions dropped here.
--
-- Data is not reverted: vouchers posted with catalog cards and next-year opening balances carried by a cost run stay.
-- Restoring the trigger below sends mail to trial workspaces again, for notices created from then on.

DROP TRIGGER IF EXISTS queue_notice ON commerce.notice;
CREATE TRIGGER queue_notice AFTER INSERT ON commerce.notice FOR EACH ROW EXECUTE FUNCTION commerce.enqueue_notice();
DROP FUNCTION IF EXISTS commerce.notice_mail_allowed(uuid, text);

DROP FUNCTION IF EXISTS portal_v2.next_year_carry(text, integer, date, date, jsonb, text);
DROP FUNCTION IF EXISTS portal_v2.stock_item_list(text, integer);
DROP FUNCTION IF EXISTS portal_v2.stock_item_match(text, integer, text, text, text, text, boolean);
