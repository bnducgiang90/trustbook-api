-- Rollback of product-v2.sql. Keeps the access history in commerce_archive before dropping the wave 2 tables.
-- Profile pictures, job titles and pending codes are dropped; users fill them in again after a new deploy.
BEGIN;
CREATE SCHEMA IF NOT EXISTS commerce_archive;
DO $$
BEGIN
  IF to_regclass('portal_v2.access_log') IS NOT NULL THEN
    EXECUTE 'CREATE TABLE IF NOT EXISTS commerce_archive.access_log AS TABLE portal_v2.access_log WITH NO DATA';
    EXECUTE 'INSERT INTO commerce_archive.access_log SELECT * FROM portal_v2.access_log';
  END IF;
END $$;
DROP TABLE IF EXISTS portal_v2.login_failure;
DROP TABLE IF EXISTS portal_v2.action_code;
DROP TABLE IF EXISTS portal_v2.access_log;
DROP TABLE IF EXISTS portal_v2.user_session;
DROP TABLE IF EXISTS portal_v2.user_profile;
DROP TABLE IF EXISTS portal_v2.user_avatar;
DROP INDEX IF EXISTS public.k_users_email_lower;
COMMIT;
