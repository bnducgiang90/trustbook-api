-- TrustBook commerce, second set of changes (BA spec G01-G12). Idempotent: safe to run on every deploy.
-- Apply after commerce.sql, purchase-workflow.sql, purchase-ledger.sql and uat-workflow.sql.
-- New tables need grants for the application role (see docs/deploy-checklist.md).
BEGIN;

-- G07: marketing consent is separate from contract consent and defaults to no.
ALTER TABLE commerce.identity ADD COLUMN IF NOT EXISTS marketing boolean NOT NULL DEFAULT false;
ALTER TABLE commerce.identity ADD COLUMN IF NOT EXISTS marketing_at timestamptz;

-- G01: price list by version with an effective period. Existing rows become effective from 2026-01-01.
ALTER TABLE commerce.offer ADD COLUMN IF NOT EXISTS effective_from timestamptz NOT NULL DEFAULT '2026-01-01T00:00:00+07:00';
ALTER TABLE commerce.offer ADD COLUMN IF NOT EXISTS effective_to timestamptz;
DO $$
DECLARE key_name text; key_cols name[];
BEGIN
  SELECT c.conname, array_agg(a.attname ORDER BY a.attname) INTO key_name, key_cols
  FROM pg_constraint c JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = ANY(c.conkey)
  WHERE c.conrelid = 'commerce.offer'::regclass AND c.contype = 'p' GROUP BY c.conname;
  IF key_cols = ARRAY['plan']::name[] THEN
    EXECUTE format('ALTER TABLE commerce.offer DROP CONSTRAINT %I', key_name);
    ALTER TABLE commerce.offer ADD PRIMARY KEY (plan, version);
  END IF;
END $$;
-- Two enabled versions of one plan may not be effective at the same moment.
CREATE OR REPLACE FUNCTION commerce.offer_no_overlap() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.enabled AND EXISTS (
    SELECT 1 FROM commerce.offer o
    WHERE o.plan = NEW.plan AND o.version <> NEW.version AND o.enabled
      AND tstzrange(o.effective_from, o.effective_to) && tstzrange(NEW.effective_from, NEW.effective_to)) THEN
    RAISE EXCEPTION 'Bảng giá % chồng thời gian hiệu lực với phiên bản khác của gói %', NEW.version, NEW.plan USING ERRCODE = '23P01';
  END IF;
  RETURN NEW;
END $$;
DROP TRIGGER IF EXISTS offer_no_overlap ON commerce.offer;
CREATE TRIGGER offer_no_overlap BEFORE INSERT OR UPDATE ON commerce.offer FOR EACH ROW EXECUTE FUNCTION commerce.offer_no_overlap();

-- G02: order kind. Orders placed after the workspace already had a service period are renewals.
DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                 WHERE table_schema = 'commerce' AND table_name = 'orders' AND column_name = 'kind') THEN
    ALTER TABLE commerce.orders ADD COLUMN kind text NOT NULL DEFAULT 'new';
    UPDATE commerce.orders o SET kind = 'renew'
    WHERE EXISTS (SELECT 1 FROM commerce.orders p WHERE p.workspace = o.workspace AND p.period_start IS NOT NULL AND p.period_start < o.accepted_at);
    ALTER TABLE commerce.orders ADD CONSTRAINT orders_kind_check CHECK (kind IN ('new', 'renew', 'change', 'addon'));
  END IF;
END $$;
ALTER TABLE commerce.orders ADD COLUMN IF NOT EXISTS effective_at timestamptz;
-- A plan change that keeps the current end date has 0 extra months.
ALTER TABLE commerce.orders DROP CONSTRAINT IF EXISTS orders_months_check;
ALTER TABLE commerce.orders ADD CONSTRAINT orders_months_check CHECK (months IN (0, 1, 3, 6, 12));

-- G12: people allowed into the operations console. can_approve marks the second person for money-related steps.
CREATE TABLE IF NOT EXISTS commerce.operator (
  user_id text PRIMARY KEY, name text NOT NULL, can_approve boolean NOT NULL DEFAULT false,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE IF NOT EXISTS commerce.ops_log (
  id bigserial PRIMARY KEY, at timestamptz NOT NULL DEFAULT now(), actor text NOT NULL,
  action text NOT NULL, ref text NOT NULL, detail jsonb NOT NULL DEFAULT '{}'
);

-- G02: quotes for plan change and add-ons. Prepared by one operator, approved by another, accepted by the buyer.
CREATE TABLE IF NOT EXISTS commerce.quote (
  id uuid PRIMARY KEY, workspace uuid NOT NULL REFERENCES commerce.workspace, request_id uuid REFERENCES commerce.service_request,
  kind text NOT NULL CHECK (kind IN ('change', 'addon')),
  from_plan text, to_plan text NOT NULL CHECK (to_plan IN ('Mini', 'Basic', 'Pro', 'Partner')),
  months integer NOT NULL CHECK (months IN (0, 1, 6, 12)), units integer NOT NULL CHECK (units > 0), seats integer NOT NULL CHECK (seats > 0),
  effective_at timestamptz NOT NULL, lines jsonb NOT NULL, tax bigint NOT NULL, total bigint NOT NULL CHECK (total > 0),
  valid_until timestamptz NOT NULL,
  state text NOT NULL DEFAULT 'draft' CHECK (state IN ('draft', 'sent', 'accepted', 'expired', 'withdrawn')),
  prepared_by text NOT NULL, approved_by text, order_id uuid REFERENCES commerce.orders, keep_units jsonb,
  history jsonb NOT NULL DEFAULT '[]', created_at timestamptz NOT NULL DEFAULT now(),
  CHECK (approved_by IS NULL OR approved_by <> prepared_by)
);
ALTER TABLE commerce.orders ADD COLUMN IF NOT EXISTS quote_id uuid REFERENCES commerce.quote;

-- G02: after a downgrade, units above the new limit stay readable and exportable but take no new entries.
ALTER TABLE commerce.unit ADD COLUMN IF NOT EXISTS read_only boolean NOT NULL DEFAULT false;

-- G12: manual handling of a receipt held for reconciliation. One operator proposes, a second one with can_approve applies it.
CREATE TABLE IF NOT EXISTS commerce.receipt_case (
  id uuid PRIMARY KEY, source text NOT NULL, reference text NOT NULL,
  action text NOT NULL CHECK (action IN ('allocate', 'refund')), order_id uuid REFERENCES commerce.orders,
  evidence text NOT NULL, proposed_by text NOT NULL, decided_by text,
  state text NOT NULL DEFAULT 'proposed' CHECK (state IN ('proposed', 'applied', 'rejected')),
  created_at timestamptz NOT NULL DEFAULT now(), decided_at timestamptz,
  FOREIGN KEY (source, reference) REFERENCES commerce.receipt,
  CHECK (decided_by IS NULL OR decided_by <> proposed_by),
  CHECK (action <> 'allocate' OR order_id IS NOT NULL)
);
CREATE UNIQUE INDEX IF NOT EXISTS receipt_case_open ON commerce.receipt_case (source, reference) WHERE state = 'proposed';
-- G12: when a book opening request arrived, for the review queue target.
ALTER TABLE commerce.unit_request ADD COLUMN IF NOT EXISTS created_at timestamptz NOT NULL DEFAULT now();

-- Plan descriptions and the comparison table on the public pricing pages, versioned in the database (PO 2026-12-07).
-- One operator proposes a version, a second operator with can_approve publishes it. Prices and limits stay in commerce.offer.
CREATE TABLE IF NOT EXISTS commerce.plan_copy (
  version integer PRIMARY KEY CHECK (version > 0), content jsonb NOT NULL, note text NOT NULL DEFAULT '',
  state text NOT NULL DEFAULT 'proposed' CHECK (state IN ('proposed', 'published', 'superseded', 'rejected')),
  proposed_by text NOT NULL, decided_by text, decided_at timestamptz, decision_note text NOT NULL DEFAULT '',
  created_at timestamptz NOT NULL DEFAULT now(),
  CHECK (decided_by IS NULL OR decided_by <> proposed_by)
);
ALTER TABLE commerce.plan_copy ADD COLUMN IF NOT EXISTS decision_note text NOT NULL DEFAULT '';
CREATE UNIQUE INDEX IF NOT EXISTS plan_copy_one_published ON commerce.plan_copy ((true)) WHERE state = 'published';
CREATE UNIQUE INDEX IF NOT EXISTS plan_copy_one_proposed ON commerce.plan_copy ((true)) WHERE state = 'proposed';
-- Version 1 is the copy approved with the pricing mockup on 2026-12-06.
INSERT INTO commerce.plan_copy (version, content, note, state, proposed_by, decided_at)
VALUES (1, $copy${"plans":[{"key":"Mini","audience":"Hộ kinh doanh","desc":"Ghi thu chi, mua bán hằng ngày và biết hộ còn bao nhiêu tiền.","features":["Sổ thu chi, mua bán viết theo cách chủ hộ dùng","Không cần nhập Nợ, Có","Tự làm hoặc mời kế toán, đại lý"]},{"key":"Basic","audience":"Doanh nghiệp nhỏ và vừa","desc":"Hóa đơn, chứng từ, sổ và báo cáo trong một quy trình có duyệt.","features":["Lập chứng từ từ hóa đơn, duyệt rồi mới ghi sổ","Công nợ, kho, tài sản và đối chiếu sổ","Từ báo cáo mở lại chứng từ gốc"]},{"key":"Pro","audience":"Doanh nghiệp lớn và tập đoàn","desc":"Nhiều pháp nhân, chi nhánh và phân quyền theo từng đơn vị.","features":["Công ty mẹ, công ty con và chi nhánh","Người lập, người duyệt riêng ở từng đơn vị","Xem tiến độ ghi sổ của từng đơn vị"]},{"key":"Partner","audience":"Đại lý kế toán và thuế","desc":"Làm sổ cho nhiều khách hàng trong phạm vi được ủy quyền.","features":["Danh sách khách và người phụ trách từng khách","Thiết lập riêng theo loại hình của khách","Gửi hồ sơ cho đúng đại diện khách"]}],"groups":[{"name":"Quy mô","rows":[{"label":"Đối tượng","cells":[{"t":"Hộ kinh doanh","kind":"text"},{"t":"Doanh nghiệp nhỏ và vừa","kind":"text"},{"t":"Doanh nghiệp lớn và tập đoàn","kind":"text"},{"t":"Đại lý kế toán và thuế","kind":"text"}]},{"label":"Đơn vị kế toán","limit":"units"},{"label":"Người dùng","limit":"seats"}]},{"name":"Nghiệp vụ và kiểm soát","rows":[{"label":"Nhập giao dịch","cells":[{"t":"Mẫu đơn giản","kind":"text"},{"t":"Theo nghiệp vụ kế toán","kind":"text"},{"t":"Theo nghiệp vụ kế toán","kind":"text"},{"t":"Theo loại hình khách hàng","kind":"text"}]},{"label":"Xử lý chứng từ","cells":[{"t":"Chủ hộ tự làm hoặc phối hợp kế toán","kind":"text"},{"t":"Người lập, người duyệt, người ghi sổ","kind":"text"},{"t":"Phân vai theo đơn vị","kind":"text"},{"t":"Phân công theo khách hàng","kind":"text"}]}]},{"name":"Báo cáo và dữ liệu","rows":[{"label":"Báo cáo và lịch báo cáo","cells":[{"t":"Mẫu cho hộ kinh doanh","kind":"text"},{"t":"Báo cáo tài chính, báo cáo thuế, lịch báo cáo","kind":"text"},{"t":"Theo từng đơn vị","kind":"text"},{"t":"Theo từng khách hàng","kind":"text"}]},{"label":"Báo cáo hợp nhất có loại trừ","cells":[{"t":"Chưa cung cấp","kind":"no"},{"t":"Chưa cung cấp","kind":"no"},{"t":"Cần triển khai thêm","kind":"quote"},{"t":"Theo phạm vi thỏa thuận","kind":"quote"}]},{"label":"Mở chứng từ gốc từ báo cáo","cells":[{"t":"Bao gồm","kind":"inc"},{"t":"Bao gồm","kind":"inc"},{"t":"Bao gồm","kind":"inc"},{"t":"Bao gồm","kind":"inc"}]},{"label":"Xuất dữ liệu của bạn","cells":[{"t":"Bao gồm","kind":"inc"},{"t":"Bao gồm","kind":"inc"},{"t":"Bao gồm","kind":"inc"},{"t":"Bao gồm","kind":"inc"}]}]},{"name":"Triển khai và hỗ trợ","rows":[{"label":"Dung lượng và thời gian lưu","cells":[{"t":"Chưa chốt","kind":"pending"},{"t":"Chưa chốt","kind":"pending"},{"t":"Chưa chốt","kind":"pending"},{"t":"Chưa chốt","kind":"pending"}]},{"label":"Hình thức hỗ trợ","cells":[{"t":"Chưa chốt","kind":"pending"},{"t":"Chưa chốt","kind":"pending"},{"t":"Chưa chốt","kind":"pending"},{"t":"Chưa chốt","kind":"pending"}]},{"label":"Triển khai","cells":[{"t":"Tự thiết lập","kind":"inc"},{"t":"Tự thiết lập","kind":"inc"},{"t":"Báo giá riêng phần đặc thù","kind":"quote"},{"t":"Báo giá riêng phần đặc thù","kind":"quote"}]},{"label":"Chuyển dữ liệu, tích hợp riêng","cells":[{"t":"Báo giá riêng","kind":"quote"},{"t":"Báo giá riêng","kind":"quote"},{"t":"Báo giá riêng","kind":"quote"},{"t":"Báo giá riêng","kind":"quote"}]}]},{"name":"Chi phí khác","rows":[{"label":"Thuế","cells":[{"t":"Chưa chốt, đang tính 0 ₫","kind":"pending"},{"t":"Chưa chốt, đang tính 0 ₫","kind":"pending"},{"t":"Chưa chốt, đang tính 0 ₫","kind":"pending"},{"t":"Chưa chốt, đang tính 0 ₫","kind":"pending"}]}]}]}$copy$::jsonb, 'Bản đã duyệt cùng mockup trang giá 06/12/2026', 'published', 'migration', now())
ON CONFLICT (version) DO NOTHING;

COMMIT;
