-- Product wave 1 (BA: TrustBook_Hoan_thien_san_pham_Spec_Plan.md, P1, P2, P5, P6). Safe to run more than once.
-- Run after commerce-v3.sql, then catalog-template-tt99.sql, then grants.sql.
BEGIN;

-- P6: catalog templates copied into a unit when its books open. Units keep their own rows afterwards.
CREATE TABLE IF NOT EXISTS public.dm_template(
  code text PRIMARY KEY,
  name text NOT NULL,
  regime text NOT NULL,
  version integer NOT NULL DEFAULT 1,
  state text NOT NULL DEFAULT 'draft' CHECK (state IN ('draft','published')),
  published_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE IF NOT EXISTS public.dm_template_account(
  template text NOT NULL REFERENCES public.dm_template(code),
  sohieutk varchar NOT NULL,
  ten_tk varchar NOT NULL,
  sohieutk_cha varchar,
  cap_chitet smallint NOT NULL DEFAULT 0,
  chitiet_doituong smallint NOT NULL DEFAULT 0,
  tk_vattu_hanghoa smallint NOT NULL DEFAULT 0,
  ordinal integer NOT NULL DEFAULT 0,
  PRIMARY KEY (template, sohieutk)
);
CREATE TABLE IF NOT EXISTS public.dm_template_currency(
  template text NOT NULL REFERENCES public.dm_template(code),
  ma_ngoaite varchar NOT NULL,
  ten_ngoaite varchar NOT NULL,
  PRIMARY KEY (template, ma_ngoaite)
);
CREATE TABLE IF NOT EXISTS public.dm_template_warehouse(
  template text NOT NULL REFERENCES public.dm_template(code),
  sohieutk varchar NOT NULL,
  ma_kho varchar NOT NULL,
  ten_kho varchar NOT NULL,
  PRIMARY KEY (template, sohieutk, ma_kho)
);

ALTER TABLE portal_v2.unit_profile ADD COLUMN IF NOT EXISTS regime text NOT NULL DEFAULT 'TT99';
ALTER TABLE portal_v2.unit_profile ADD COLUMN IF NOT EXISTS catalog_template text;
ALTER TABLE portal_v2.unit_profile ADD COLUMN IF NOT EXISTS catalog_seeded_at timestamptz;

-- Copies a published template into a unit. Existing rows of the unit are never changed, so it is safe to call again.
-- SECURITY DEFINER: the application role may insert accounts but not currencies; callers authorize the unit first.
CREATE OR REPLACE FUNCTION public.sp_seed_unit_catalog(p_mst text, p_template text DEFAULT 'TT99-2026', p_actor text DEFAULT 'system')
RETURNS integer LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp AS $$
DECLARE
  added integer;
BEGIN
  IF NOT EXISTS (SELECT FROM public.dm_template WHERE code = p_template AND state = 'published') THEN
    RAISE EXCEPTION 'catalog template % is not published', p_template;
  END IF;
  IF NOT EXISTS (SELECT FROM public.k_orgs WHERE tax_code = p_mst) THEN
    RAISE EXCEPTION 'unit % does not exist', p_mst;
  END IF;
  INSERT INTO public.tbldmtaikhoan(mst, sohieutk, ten_tk, sohieutk_cha, cap_chitet, chitiet_doituong, tk_vattu_hanghoa,
                                   co_chitiet, su_dung, trang_thai, du_no_dau_ky, du_co_dau_ky)
  SELECT p_mst, t.sohieutk, t.ten_tk, t.sohieutk_cha, t.cap_chitet, t.chitiet_doituong, t.tk_vattu_hanghoa, 0, 1, 1, 0, 0
  FROM public.dm_template_account t WHERE t.template = p_template ORDER BY t.ordinal
  ON CONFLICT (mst, sohieutk) DO NOTHING;
  GET DIAGNOSTICS added = ROW_COUNT;
  INSERT INTO public.tbldmngoaite(mst, ma_ngoaite, ten_ngoaite, sudung)
  SELECT p_mst, c.ma_ngoaite, c.ten_ngoaite, true FROM public.dm_template_currency c WHERE c.template = p_template
  ON CONFLICT (mst, ma_ngoaite) DO NOTHING;
  INSERT INTO public.tbldmkhohang(mst, sohieutk, ma_kho, ten_kho, trang_thai, created_at, created_by)
  SELECT p_mst, w.sohieutk, w.ma_kho, w.ten_kho, 1, now(), p_actor FROM public.dm_template_warehouse w
  WHERE w.template = p_template
    AND EXISTS (SELECT FROM public.tbldmtaikhoan a WHERE a.mst = p_mst AND a.sohieutk = w.sohieutk)
  ON CONFLICT (mst, sohieutk, ma_kho) DO NOTHING;
  UPDATE portal_v2.unit_profile SET catalog_template = p_template, catalog_seeded_at = now() WHERE mst = p_mst;
  RETURN added;
END $$;
REVOKE ALL ON FUNCTION public.sp_seed_unit_catalog(text, text, text) FROM PUBLIC;

-- P2: the first-run checklist of a unit.
CREATE TABLE IF NOT EXISTS portal_v2.unit_onboarding(
  mst text NOT NULL,
  step text NOT NULL CHECK (step IN ('accounts','balances','partners','invite','voucher','hidden')),
  done_at timestamptz NOT NULL DEFAULT now(),
  done_by text,
  PRIMARY KEY (mst, step)
);

-- P1: service invoices recorded by staff while no e-invoice provider is connected.
ALTER TABLE commerce.invoice_request ADD COLUMN IF NOT EXISTS series text;
ALTER TABLE commerce.invoice_request ADD COLUMN IF NOT EXISTS number text;
ALTER TABLE commerce.invoice_request ADD COLUMN IF NOT EXISTS lookup_code text;
ALTER TABLE commerce.invoice_request ADD COLUMN IF NOT EXISTS file_id uuid;
ALTER TABLE commerce.invoice_request ADD COLUMN IF NOT EXISTS issued_by text;
-- When staff recorded it; the record can be corrected for 24 hours after this.
ALTER TABLE commerce.invoice_request ADD COLUMN IF NOT EXISTS recorded_at timestamptz;
CREATE TABLE IF NOT EXISTS commerce.invoice_file(
  id uuid PRIMARY KEY,
  order_id uuid NOT NULL REFERENCES commerce.orders(id),
  sha256 text NOT NULL,
  name text NOT NULL,
  content_type text NOT NULL,
  size integer NOT NULL CHECK (size > 0 AND size <= 5242880),
  content bytea NOT NULL,
  uploaded_by text NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now()
);

-- P5: notices for staff, and the reason a book request was declined.
CREATE TABLE IF NOT EXISTS commerce.staff_notice(
  id bigserial PRIMARY KEY,
  role text NOT NULL,
  kind text NOT NULL,
  ref text NOT NULL,
  title text NOT NULL,
  link text,
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (kind, ref)
);
CREATE TABLE IF NOT EXISTS commerce.staff_notice_read(
  user_id text PRIMARY KEY,
  read_until timestamptz NOT NULL
);
ALTER TABLE commerce.unit_request ADD COLUMN IF NOT EXISTS decline_code text;

-- Work that arrives from customers shows in the bell of the operations console.
CREATE OR REPLACE FUNCTION commerce.staff_notice_arrived() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_TABLE_NAME = 'unit_request' THEN
    IF NEW.status = 'pending' AND (TG_OP = 'INSERT' OR OLD.status IS DISTINCT FROM 'pending') THEN
      INSERT INTO commerce.staff_notice(role, kind, ref, title, link)
      VALUES ('ops', 'book-request', NEW.id::text, 'Yêu cầu mở sổ: ' || NEW.name || ' (MST ' || NEW.mst || ')', '/van-hanh?tab=books')
      ON CONFLICT (kind, ref) DO UPDATE SET title = excluded.title, created_at = now();
    END IF;
  ELSIF TG_TABLE_NAME = 'service_request' THEN
    INSERT INTO commerce.staff_notice(role, kind, ref, title, link)
    VALUES ('ops', 'service-request', NEW.id::text, 'Yêu cầu mới từ ' || coalesce(nullif(NEW.email, ''), 'khách hàng'), '/van-hanh?tab=requests')
    ON CONFLICT (kind, ref) DO NOTHING;
  ELSIF TG_TABLE_NAME = 'payment_claim' THEN
    INSERT INTO commerce.staff_notice(role, kind, ref, title, link)
    SELECT 'ops', 'payment-claim', NEW.id::text, 'Khách báo đã chuyển khoản đơn ' || o.transfer_code, '/van-hanh?tab=payments'
    FROM commerce.orders o WHERE o.id = NEW.order_id
    ON CONFLICT (kind, ref) DO NOTHING;
  END IF;
  RETURN NEW;
END $$;
DROP TRIGGER IF EXISTS staff_notice_book ON commerce.unit_request;
CREATE TRIGGER staff_notice_book AFTER INSERT OR UPDATE OF status ON commerce.unit_request
  FOR EACH ROW EXECUTE FUNCTION commerce.staff_notice_arrived();
DROP TRIGGER IF EXISTS staff_notice_request ON commerce.service_request;
CREATE TRIGGER staff_notice_request AFTER INSERT ON commerce.service_request
  FOR EACH ROW EXECUTE FUNCTION commerce.staff_notice_arrived();
DROP TRIGGER IF EXISTS staff_notice_claim ON commerce.payment_claim;
CREATE TRIGGER staff_notice_claim AFTER INSERT ON commerce.payment_claim
  FOR EACH ROW EXECUTE FUNCTION commerce.staff_notice_arrived();

COMMIT;
