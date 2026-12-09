-- Product wave 4 (BA: TrustBook_Hoan_thien_san_pham_Spec_Plan.md, P10, P12, P13, P14, P16). Safe to run more than once.
-- Run after product-v3.sql, then grants.sql.
BEGIN;

-- ---- P12: monthly lock of the books and the history of edited vouchers ----
-- A locked month refuses every insert, change or removal of a voucher dated in it, whichever screen or script writes it.
CREATE TABLE IF NOT EXISTS portal_v2.period_lock(
  mst text NOT NULL,
  month date NOT NULL CHECK (extract(day FROM month) = 1),
  locked_by text NOT NULL,
  locked_at timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (mst, month)
);
CREATE TABLE IF NOT EXISTS portal_v2.period_log(
  id bigserial PRIMARY KEY,
  mst text NOT NULL,
  month date NOT NULL,
  action text NOT NULL CHECK (action IN ('lock','unlock')),
  reason text NOT NULL DEFAULT '',
  actor text NOT NULL,
  at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS period_log_unit ON portal_v2.period_log (mst, at DESC);

CREATE OR REPLACE FUNCTION portal_v2.period_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
  day timestamp;
  unit text;
BEGIN
  IF TG_OP IN ('UPDATE','DELETE') THEN
    unit := OLD.mst; day := OLD.ngay_ct;
    IF day IS NOT NULL AND EXISTS (SELECT FROM portal_v2.period_lock WHERE mst = unit AND month = date_trunc('month', day)::date) THEN
      RAISE EXCEPTION 'Kỳ %/% đã khóa sổ. Nhờ quản trị đơn vị mở khóa kỳ trước khi sửa chứng từ.',
        to_char(day, 'MM'), to_char(day, 'YYYY') USING ERRCODE = 'TBLCK';
    END IF;
  END IF;
  IF TG_OP IN ('INSERT','UPDATE') THEN
    unit := NEW.mst; day := NEW.ngay_ct;
    IF day IS NOT NULL AND EXISTS (SELECT FROM portal_v2.period_lock WHERE mst = unit AND month = date_trunc('month', day)::date) THEN
      RAISE EXCEPTION 'Kỳ %/% đã khóa sổ. Chọn ngày chứng từ trong kỳ đang mở.',
        to_char(day, 'MM'), to_char(day, 'YYYY') USING ERRCODE = 'TBLCK';
    END IF;
  END IF;
  RETURN COALESCE(NEW, OLD);
END $$;

-- Every voucher table that carries the unit and the voucher date.
DO $$
DECLARE t record;
BEGIN
  FOR t IN
    SELECT c.table_name FROM information_schema.columns c
    WHERE c.table_schema = 'public' AND (c.table_name = 'tblchungtu_hdr' OR c.table_name LIKE 'tblchungtu\_dtl\_%')
      AND c.column_name = 'ngay_ct'
      AND EXISTS (SELECT FROM information_schema.columns m WHERE m.table_schema = 'public' AND m.table_name = c.table_name AND m.column_name = 'mst')
      AND EXISTS (SELECT FROM information_schema.tables x WHERE x.table_schema = 'public' AND x.table_name = c.table_name AND x.table_type = 'BASE TABLE')
  LOOP
    EXECUTE format('DROP TRIGGER IF EXISTS period_guard ON public.%I', t.table_name);
    EXECUTE format('CREATE TRIGGER period_guard BEFORE INSERT OR UPDATE OR DELETE ON public.%I FOR EACH ROW EXECUTE FUNCTION portal_v2.period_guard()', t.table_name);
  END LOOP;
END $$;

-- The state of a voucher before each change: header and accounting lines, who saved it and when.
-- The state after a change is the next entry, or the voucher as it is now.
CREATE TABLE IF NOT EXISTS portal_v2.voucher_history(
  id bigserial PRIMARY KEY,
  mst text NOT NULL,
  hdr_id text NOT NULL,
  op text NOT NULL CHECK (op IN ('update','delete')),
  actor text NOT NULL DEFAULT '',
  at timestamptz NOT NULL DEFAULT now(),
  before jsonb NOT NULL
);
CREATE INDEX IF NOT EXISTS voucher_history_voucher ON portal_v2.voucher_history (mst, hdr_id, id);

CREATE OR REPLACE FUNCTION portal_v2.voucher_history_capture() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  INSERT INTO portal_v2.voucher_history(mst, hdr_id, op, actor, before)
  VALUES (OLD.mst, OLD.id, lower(TG_OP),
    coalesce(nullif(CASE WHEN TG_OP = 'UPDATE' THEN NEW.nsd END, ''), nullif(current_setting('trustbook.actor', true), ''), OLD.nsd, ''),
    jsonb_build_object('header', to_jsonb(OLD), 'lines',
      coalesce((SELECT jsonb_agg(to_jsonb(h) ORDER BY h.dong_ct, h.id) FROM public.tblchungtu_dtl_hachtoan h WHERE h.mst = OLD.mst AND h.hdr_id = OLD.id), '[]'::jsonb)));
  RETURN COALESCE(NEW, OLD);
END $$;
DROP TRIGGER IF EXISTS voucher_history ON public.tblchungtu_hdr;
-- Runs after the period guard (triggers fire in name order), so a refused change leaves no history.
CREATE TRIGGER voucher_history BEFORE UPDATE OR DELETE ON public.tblchungtu_hdr
  FOR EACH ROW EXECUTE FUNCTION portal_v2.voucher_history_capture();

-- ---- P10: opening balances, checked and locked by the unit manager ----
CREATE TABLE IF NOT EXISTS portal_v2.opening_lock(
  mst text PRIMARY KEY,
  locked_by text NOT NULL,
  locked_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE IF NOT EXISTS portal_v2.opening_log(
  id bigserial PRIMARY KEY,
  mst text NOT NULL,
  action text NOT NULL CHECK (action IN ('lock','unlock')),
  reason text NOT NULL DEFAULT '',
  actor text NOT NULL,
  at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS opening_log_unit ON portal_v2.opening_log (mst, at DESC);

-- After the lock, no screen or script changes an opening figure; other catalog fields stay editable.
CREATE OR REPLACE FUNCTION portal_v2.opening_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
  unit text := COALESCE(NEW.mst, OLD.mst);
  old_row jsonb := CASE WHEN TG_OP = 'INSERT' THEN '{}'::jsonb ELSE to_jsonb(OLD) END;
  new_row jsonb := CASE WHEN TG_OP = 'DELETE' THEN '{}'::jsonb ELSE to_jsonb(NEW) END;
  f text;
  moved boolean := false;
BEGIN
  IF NOT EXISTS (SELECT FROM portal_v2.opening_lock WHERE mst = unit) THEN RETURN COALESCE(NEW, OLD); END IF;
  FOREACH f IN ARRAY TG_ARGV LOOP
    IF coalesce((old_row ->> f)::numeric, 0) <> coalesce((new_row ->> f)::numeric, 0) THEN moved := true; END IF;
  END LOOP;
  IF moved THEN
    RAISE EXCEPTION 'Số dư đầu kỳ đã chốt. Quản trị đơn vị cần mở lại số dư đầu kỳ trước khi sửa.' USING ERRCODE = 'TBLCK';
  END IF;
  RETURN COALESCE(NEW, OLD);
END $$;
DROP TRIGGER IF EXISTS opening_guard ON public.tbldmtaikhoan;
CREATE TRIGGER opening_guard BEFORE INSERT OR UPDATE OR DELETE ON public.tbldmtaikhoan
  FOR EACH ROW EXECUTE FUNCTION portal_v2.opening_guard('du_no_dau_ky', 'du_co_dau_ky');
DROP TRIGGER IF EXISTS opening_guard ON public.tbldmtaikhoan_chitiet;
CREATE TRIGGER opening_guard BEFORE INSERT OR UPDATE OR DELETE ON public.tbldmtaikhoan_chitiet
  FOR EACH ROW EXECUTE FUNCTION portal_v2.opening_guard('du_no_dau_ky', 'du_co_dau_ky');
DROP TRIGGER IF EXISTS opening_guard ON public.tbldmvattu_hanghoa;
CREATE TRIGGER opening_guard BEFORE INSERT OR UPDATE OR DELETE ON public.tbldmvattu_hanghoa
  FOR EACH ROW EXECUTE FUNCTION portal_v2.opening_guard('luong_dau_ky', 'gia_tri_dau_ky');
DROP TRIGGER IF EXISTS opening_guard ON public.tbldmtaisan;
CREATE TRIGGER opening_guard BEFORE INSERT OR UPDATE OR DELETE ON public.tbldmtaisan
  FOR EACH ROW EXECUTE FUNCTION portal_v2.opening_guard('nguyengia', 'haomon_luyke');

-- ---- P13: one bell for the customer. When each person last read it, and the groups they muted in the app.
-- Muting never stops transactional mail.
CREATE TABLE IF NOT EXISTS portal_v2.notice_state(
  user_id text PRIMARY KEY,
  read_until timestamptz,
  muted text[] NOT NULL DEFAULT '{}' CHECK (muted <@ ARRAY['service','books','access','vouchers']::text[]),
  updated_at timestamptz NOT NULL DEFAULT now()
);

-- ---- P14 (R3.8, Q2): a 14-day trial, one unit and two users, once per tax code and per email.
-- When it ends the books turn read-only and stay readable for TRUSTBOOK_EXPORT_DAYS (30), like any lapsed plan.
CREATE TABLE IF NOT EXISTS commerce.trial(
  workspace uuid PRIMARY KEY REFERENCES commerce.workspace(id),
  user_id text NOT NULL,
  mst text NOT NULL,
  email text NOT NULL,
  plan text NOT NULL,
  terms_version text NOT NULL,
  started_at timestamptz NOT NULL DEFAULT now(),
  ends timestamptz NOT NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS trial_once_per_mst ON commerce.trial (replace(mst, '-', ''));
CREATE UNIQUE INDEX IF NOT EXISTS trial_once_per_email ON commerce.trial (lower(email));

-- Open first, check after: a signup or trial opens its book at once unless the registry says the tax code is not active.
-- What staff still need to look at is kept here and leaves the list when someone records the check.
ALTER TABLE commerce.unit_request ADD COLUMN IF NOT EXISTS verify_note text,
  ADD COLUMN IF NOT EXISTS verified_at timestamptz, ADD COLUMN IF NOT EXISTS verified_by text, ADD COLUMN IF NOT EXISTS verify_result text;
CREATE INDEX IF NOT EXISTS unit_request_check_later ON commerce.unit_request (reviewed_at) WHERE verify_note IS NOT NULL AND verified_at IS NULL;

COMMIT;
