-- FEAT-BA-1712 / TASK-C2-BE: Multi-warehouse item catalog (#19), quick-add, unified OpeningBalances
-- stock source & year-scoped opening_lock/opening_guard (F-07, R3-13/R3-14), and Purchase non-deductible VAT (WH06).
-- Idempotent migration; apply after portal-ba1712-b4r3-v1, then grants.sql.
BEGIN;

CREATE TABLE IF NOT EXISTS portal_v2.item_group (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    mst text NOT NULL,
    code text NOT NULL CHECK (btrim(code) <> '' AND length(code) <= 50),
    name text NOT NULL CHECK (btrim(name) <> '' AND length(name) <= 200),
    active boolean NOT NULL DEFAULT true,
    created_by text,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (mst, code),
    UNIQUE (mst, id)
);

CREATE TABLE IF NOT EXISTS portal_v2.item (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    mst text NOT NULL,
    code text NOT NULL CHECK (btrim(code) <> '' AND length(code) <= 50),
    name text NOT NULL CHECK (btrim(name) <> '' AND length(name) <= 200),
    group_id uuid NOT NULL,
    uom text NOT NULL CHECK (btrim(uom) <> '' AND length(uom) <= 50),
    active boolean NOT NULL DEFAULT true,
    version integer NOT NULL DEFAULT 1 CHECK (version >= 1),
    request_id uuid,
    created_by text,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (mst, code),
    UNIQUE (mst, id),
    FOREIGN KEY (mst, group_id) REFERENCES portal_v2.item_group (mst, id)
);
CREATE UNIQUE INDEX IF NOT EXISTS item_request_uq ON portal_v2.item (mst, request_id) WHERE request_id IS NOT NULL;

CREATE TABLE IF NOT EXISTS portal_v2.item_account (
    mst text NOT NULL,
    item_id uuid NOT NULL,
    account text NOT NULL CHECK (btrim(account) <> '' AND length(account) <= 20),
    PRIMARY KEY (mst, item_id, account),
    FOREIGN KEY (mst, item_id) REFERENCES portal_v2.item (mst, id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS portal_v2.item_opening (
    mst text NOT NULL,
    year integer NOT NULL CHECK (year BETWEEN 1900 AND 2200),
    warehouse text NOT NULL CHECK (btrim(warehouse) <> '' AND length(warehouse) <= 50),
    item_id uuid NOT NULL,
    account text NOT NULL CHECK (btrim(account) <> '' AND length(account) <= 20),
    qty numeric(20,6) NOT NULL DEFAULT 0 CHECK (qty >= 0),
    amount numeric(20,2) NOT NULL DEFAULT 0 CHECK (amount >= 0),
    confirmed boolean NOT NULL DEFAULT false,
    version integer NOT NULL DEFAULT 1 CHECK (version >= 1),
    updated_by text,
    updated_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (mst, year, warehouse, item_id, account),
    FOREIGN KEY (mst, item_id) REFERENCES portal_v2.item (mst, id)
);
CREATE INDEX IF NOT EXISTS item_opening_lookup ON portal_v2.item_opening (mst, year, warehouse, item_id);

CREATE TABLE IF NOT EXISTS portal_v2.item_legacy_map (
    mst text NOT NULL,
    legacy_warehouse text NOT NULL,
    legacy_group text NOT NULL,
    legacy_account text NOT NULL,
    legacy_code text NOT NULL,
    legacy_year integer NOT NULL DEFAULT 0,
    item_id uuid NOT NULL,
    snapshot_name text,
    snapshot_group text,
    snapshot_uom text,
    mapped_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (mst, legacy_warehouse, legacy_group, legacy_account, legacy_code, legacy_year),
    FOREIGN KEY (mst, item_id) REFERENCES portal_v2.item (mst, id)
);

-- UAT-9 BUG-03: what a stock line may name. An active item card (F-07) with that account and group, in a warehouse of the
-- unit, or an old catalogue row that was never converted. A deactivated card also blocks the old rows of its code.
-- Submit, post and purchase read this rule. Nothing is written back to the old catalogue.
CREATE OR REPLACE FUNCTION portal_v2.stock_item_match(
    p_mst text, p_year integer, p_warehouse text, p_code text, p_account text, p_group text,
    p_strict_year boolean DEFAULT false
) RETURNS TABLE(group_code text, account text, name text, uom text, locked boolean)
LANGUAGE sql STABLE AS $$
    SELECT g.code::text, a.account::text, i.name::text, i.uom::text,
        EXISTS (SELECT FROM public.tbldmkhohang w WHERE w.mst = p_mst AND w.sohieutk = a.account
                AND w.ma_kho = p_warehouse AND coalesce(w.trang_thai, 1) = 0)
    FROM portal_v2.item i
    JOIN portal_v2.item_group g ON g.mst = i.mst AND g.id = i.group_id
    JOIN portal_v2.item_account a ON a.mst = i.mst AND a.item_id = i.id
    WHERE i.mst = p_mst AND i.code = p_code AND i.active
      AND (p_account IS NULL OR a.account = p_account)
      AND (p_group IS NULL OR g.code = p_group)
      AND (EXISTS (SELECT FROM public.tbldmkhohang w WHERE w.mst = p_mst AND w.ma_kho = p_warehouse)
           OR EXISTS (SELECT FROM portal_v2.item_opening o
                      WHERE o.mst = p_mst AND o.item_id = i.id AND o.warehouse = p_warehouse))
    UNION ALL
    SELECT x.ma_nhom::text, x.sohieutk::text, x.ten_vattu::text, x.dvt::text,
        EXISTS (SELECT FROM public.tbldmkhohang w WHERE w.mst = p_mst AND w.sohieutk = x.sohieutk
                AND w.ma_kho = p_warehouse AND coalesce(w.trang_thai, 1) = 0)
    FROM public.tbldmvattu_hanghoa x
    WHERE x.mst = p_mst AND x.ma_kho = p_warehouse AND x.ma_vattu = p_code AND x.trang_thai = 1
      AND (p_account IS NULL OR x.sohieutk = p_account)
      AND (p_group IS NULL OR x.ma_nhom = p_group)
      AND (x.nam IS NULL OR x.nam = p_year OR (NOT p_strict_year AND NOT EXISTS (
            SELECT FROM public.tbldmvattu_hanghoa y
            WHERE y.mst = p_mst AND y.trang_thai = 1 AND (y.nam IS NULL OR y.nam = p_year))))
      AND NOT EXISTS (SELECT FROM portal_v2.item c WHERE c.mst = p_mst AND c.code = x.ma_vattu AND NOT c.active)
      AND NOT EXISTS (SELECT FROM portal_v2.item_legacy_map m
            WHERE m.mst = x.mst AND m.legacy_warehouse = x.ma_kho AND m.legacy_code = x.ma_vattu
              AND m.legacy_group = coalesce(x.ma_nhom, '') AND m.legacy_account = btrim(x.sohieutk)
              AND m.legacy_year = coalesce(x.nam, 0))
$$;

-- Purchase screen list: the same items the submit and posting rules accept (UAT-9 BUG-03).
CREATE OR REPLACE FUNCTION portal_v2.stock_item_list(p_mst text, p_year integer)
RETURNS TABLE(sku text, name text, warehouse text, item_group text, account text, unit text)
LANGUAGE sql STABLE AS $$
    WITH warehouses AS (
        SELECT DISTINCT w.ma_kho::text AS code FROM public.tbldmkhohang w WHERE w.mst = p_mst
    )
    SELECT i.code::text, i.name::text, w.code, g.code::text, a.account::text, i.uom::text
    FROM portal_v2.item i
    JOIN portal_v2.item_group g ON g.mst = i.mst AND g.id = i.group_id
    JOIN portal_v2.item_account a ON a.mst = i.mst AND a.item_id = i.id
    CROSS JOIN warehouses w
    WHERE i.mst = p_mst AND i.active
      AND NOT EXISTS (SELECT FROM public.tbldmkhohang d WHERE d.mst = p_mst AND d.sohieutk = a.account
                      AND d.ma_kho = w.code AND coalesce(d.trang_thai, 1) = 0)
    UNION
    SELECT x.ma_vattu::text, x.ten_vattu::text, x.ma_kho::text, x.ma_nhom::text, x.sohieutk::text, x.dvt::text
    FROM public.tbldmvattu_hanghoa x
    WHERE x.mst = p_mst AND x.trang_thai = 1 AND (x.nam IS NULL OR x.nam = p_year)
      AND NOT EXISTS (SELECT FROM portal_v2.item c WHERE c.mst = p_mst AND c.code = x.ma_vattu AND NOT c.active)
      AND NOT EXISTS (SELECT FROM portal_v2.item_legacy_map m
            WHERE m.mst = x.mst AND m.legacy_warehouse = x.ma_kho AND m.legacy_code = x.ma_vattu
              AND m.legacy_group = coalesce(x.ma_nhom, '') AND m.legacy_account = btrim(x.sohieutk)
              AND m.legacy_year = coalesce(x.nam, 0))
$$;

-- Guard: forbid changing code, group_id, or uom after any stock movement exists (SPEC §4).
CREATE OR REPLACE FUNCTION portal_v2.item_immutable_after_movement() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.code IS DISTINCT FROM OLD.code
       OR NEW.group_id IS DISTINCT FROM OLD.group_id
       OR NEW.uom IS DISTINCT FROM OLD.uom THEN
        IF EXISTS (SELECT 1 FROM public.tblchungtu_dtl_nhapvattu WHERE mst = OLD.mst AND ma_vattu = OLD.code)
           OR EXISTS (SELECT 1 FROM public.tblchungtu_dtl_xuatvattu WHERE mst = OLD.mst AND ma_vattu = OLD.code)
           OR EXISTS (SELECT 1 FROM public.tblgiaodich_vattu WHERE mst = OLD.mst AND ma_vattu = OLD.code) THEN
            PERFORM portal_v2.fail('V0409', 'item_in_use',
                'Vật tư đã phát sinh chứng từ nên không được đổi mã, nhóm hoặc đơn vị tính.');
        END IF;
    END IF;
    RETURN NEW;
END $$;

DROP TRIGGER IF EXISTS item_immutable_guard ON portal_v2.item;
CREATE TRIGGER item_immutable_guard BEFORE UPDATE ON portal_v2.item
    FOR EACH ROW EXECUTE FUNCTION portal_v2.item_immutable_after_movement();

-- F-07 (R3-14): Upgrade portal_v2.opening_lock from PK (mst) to PK (mst, year).
ALTER TABLE portal_v2.opening_lock ADD COLUMN IF NOT EXISTS year integer NOT NULL DEFAULT 0;
ALTER TABLE portal_v2.opening_log ADD COLUMN IF NOT EXISTS year integer;

DO $$
DECLARE
    v_pk_name text;
    v_pk_cols integer;
BEGIN
    SELECT c.conname, array_length(c.conkey, 1)
    INTO v_pk_name, v_pk_cols
    FROM pg_constraint c
    WHERE c.conrelid = 'portal_v2.opening_lock'::regclass AND c.contype = 'p';

    IF v_pk_name IS NOT NULL AND v_pk_cols = 1 THEN
        EXECUTE format('ALTER TABLE portal_v2.opening_lock DROP CONSTRAINT %I', v_pk_name);
        ALTER TABLE portal_v2.opening_lock ADD PRIMARY KEY (mst, year);
    END IF;
END $$;

-- Upgrade opening_guard() to enforce year-scoped lock on item_opening and tbldmvattu_hanghoa,
-- while keeping legacy year=0 lock fallback for yearless tables.
CREATE OR REPLACE FUNCTION portal_v2.opening_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    unit text := coalesce(NEW.mst, OLD.mst);
    old_row jsonb := CASE WHEN TG_OP = 'INSERT' THEN '{}'::jsonb ELSE to_jsonb(OLD) END;
    new_row jsonb := CASE WHEN TG_OP = 'DELETE' THEN '{}'::jsonb ELSE to_jsonb(NEW) END;
    v_year integer;
    f text;
    moved boolean := false;
BEGIN
    IF new_row ? 'year' OR old_row ? 'year' THEN
        v_year := coalesce((new_row->>'year')::integer, (old_row->>'year')::integer);
    ELSIF new_row ? 'nam' OR old_row ? 'nam' THEN
        v_year := coalesce((new_row->>'nam')::integer, (old_row->>'nam')::integer);
    ELSE
        v_year := NULL;
    END IF;

    IF v_year IS NOT NULL THEN
        IF NOT EXISTS (SELECT 1 FROM portal_v2.opening_lock WHERE mst = unit AND year IN (v_year, 0)) THEN
            RETURN coalesce(NEW, OLD);
        END IF;
    ELSE
        IF NOT EXISTS (SELECT 1 FROM portal_v2.opening_lock WHERE mst = unit) THEN
            RETURN coalesce(NEW, OLD);
        END IF;
    END IF;

    FOREACH f IN ARRAY TG_ARGV LOOP
        IF coalesce(old_row->>f, '') IS DISTINCT FROM coalesce(new_row->>f, '') THEN
            IF (old_row->>f) ~ '^-?\d+(\.\d+)?$' OR (new_row->>f) ~ '^-?\d+(\.\d+)?$' THEN
                IF coalesce((old_row->>f)::numeric, 0) <> coalesce((new_row->>f)::numeric, 0) THEN
                    moved := true;
                END IF;
            ELSE
                moved := true;
            END IF;
        END IF;
    END LOOP;

    IF moved THEN
        RAISE EXCEPTION 'Số dư đầu kỳ đã chốt. Quản trị đơn vị cần mở lại số dư đầu kỳ trước khi sửa.' USING ERRCODE = 'TBLCK';
    END IF;
    RETURN coalesce(NEW, OLD);
END $$;

DROP TRIGGER IF EXISTS opening_guard ON portal_v2.item_opening;
CREATE TRIGGER opening_guard BEFORE INSERT OR UPDATE OR DELETE ON portal_v2.item_opening
    FOR EACH ROW EXECUTE FUNCTION portal_v2.opening_guard('qty', 'amount', 'confirmed');

-- Helper: invalidate any open C3 cost_run previews when opening balances change after movement.
CREATE OR REPLACE FUNCTION portal_v2.invalidate_cost_previews(p_mst text, p_year integer) RETURNS void
LANGUAGE plpgsql AS $$
BEGIN
    IF to_regclass('portal_v2.cost_run') IS NOT NULL THEN
        EXECUTE 'UPDATE portal_v2.cost_run SET state = ''stale'', updated_at = now()
                 WHERE mst = $1 AND year = $2 AND state = ''preview'''
        USING p_mst, p_year;
    END IF;
END $$;

-- Helper: check if any stock movement exists for an item in a year, and whether any closed period is affected.
CREATE OR REPLACE FUNCTION portal_v2.item_has_movements_in_year(
    p_mst text, p_year integer, p_warehouse text, p_code text
) RETURNS boolean LANGUAGE sql STABLE AS $$
    SELECT EXISTS (
        SELECT 1 FROM public.tblchungtu_dtl_nhapvattu
        WHERE mst = p_mst AND ma_vattu = p_code AND tk_no_ma_kho = p_warehouse
          AND extract(year FROM ngay_ct)::integer = p_year
    ) OR EXISTS (
        SELECT 1 FROM public.tblchungtu_dtl_xuatvattu
        WHERE mst = p_mst AND ma_vattu = p_code AND tk_co_ma_kho = p_warehouse
          AND extract(year FROM ngay_ct)::integer = p_year
    );
$$;

CREATE OR REPLACE FUNCTION portal_v2.year_has_closed_period(p_mst text, p_year integer) RETURNS boolean
LANGUAGE sql STABLE AS $$
    SELECT EXISTS (
        SELECT 1 FROM portal_v2.period_lock
        WHERE mst = p_mst AND extract(year FROM month)::integer = p_year
    ) OR EXISTS (
        SELECT 1 FROM purchase.period
        WHERE mst = p_mst AND extract(year FROM month)::integer = p_year AND NOT is_open
    );
$$;

-- Idempotent migration helper: migrate clean rows from public.tbldmvattu_hanghoa -> item_group, item, item_account, item_opening, item_legacy_map.
-- Preserves exact string codes and warehouses ('1' != '01'); reports conflicts without guessing year/account.
CREATE OR REPLACE PROCEDURE portal_v2.item_migrate_legacy_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := nullif(btrim(p->>'mst'), '');
    v_actor text := coalesce(nullif(btrim(p->>'uid'), ''), 'migration');
    v_conflicts jsonb := '[]'::jsonb;
    v_migrated integer := 0;
    v_skipped integer := 0;
    r record;
    v_group_id uuid;
    v_item_id uuid;
BEGIN
    IF v_mst IS NULL THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Thiếu MST để chuyển dữ liệu vật tư.');
    END IF;

    -- Detect name/group/uom conflicts for the same (mst, ma_vattu) across warehouses
    FOR r IN
        SELECT ma_vattu AS code,
               count(DISTINCT btrim(coalesce(ten_vattu, ''))) AS names,
               count(DISTINCT btrim(coalesce(ma_nhom, ''))) AS groups,
               count(DISTINCT btrim(coalesce(dvt, ''))) AS uoms
        FROM public.tbldmvattu_hanghoa
        WHERE mst = v_mst AND nullif(btrim(ma_vattu), '') IS NOT NULL
        GROUP BY ma_vattu
        HAVING count(DISTINCT btrim(coalesce(ten_vattu, ''))) > 1
            OR count(DISTINCT btrim(coalesce(ma_nhom, ''))) > 1
            OR count(DISTINCT btrim(coalesce(dvt, ''))) > 1
    LOOP
        v_conflicts := v_conflicts || jsonb_build_object(
            'code', r.code, 'reason', 'attribute_conflict',
            'names', r.names, 'groups', r.groups, 'uoms', r.uoms
        );
    END LOOP;

    -- Migrate clean rows (exact code, exact warehouse, known year & account)
    FOR r IN
        SELECT v.ma_vattu, v.ten_vattu, v.ma_nhom, v.dvt, v.ma_kho, v.sohieutk, v.nam,
               coalesce(v.luong_dau_ky, 0) AS qty, coalesce(v.gia_tri_dau_ky, 0) AS amt,
               coalesce(v.trang_thai, 1) = 1 AS active
        FROM public.tbldmvattu_hanghoa v
        WHERE v.mst = v_mst
          AND nullif(btrim(v.ma_vattu), '') IS NOT NULL
          AND NOT EXISTS (
              SELECT 1 FROM jsonb_array_elements(v_conflicts) c WHERE c->>'code' = v.ma_vattu
          )
        ORDER BY v.ma_vattu, v.ma_kho, v.nam NULLS LAST, v.sohieutk
    LOOP
        IF r.nam IS NULL OR nullif(btrim(coalesce(r.sohieutk, '')), '') IS NULL OR nullif(btrim(coalesce(r.ma_kho, '')), '') IS NULL THEN
            v_conflicts := v_conflicts || jsonb_build_object(
                'code', r.ma_vattu, 'warehouse', r.ma_kho, 'year', r.nam, 'account', r.sohieutk,
                'reason', 'missing_year_or_account'
            );
            v_skipped := v_skipped + 1;
            CONTINUE;
        END IF;

        INSERT INTO portal_v2.item_group(mst, code, name, created_by)
        VALUES (v_mst, coalesce(nullif(btrim(r.ma_nhom), ''), 'DEFAULT'),
                coalesce(nullif(btrim(r.ma_nhom), ''), 'Mặc định'), v_actor)
        ON CONFLICT (mst, code) DO NOTHING;

        SELECT id INTO STRICT v_group_id FROM portal_v2.item_group
        WHERE mst = v_mst AND code = coalesce(nullif(btrim(r.ma_nhom), ''), 'DEFAULT');

        INSERT INTO portal_v2.item(mst, code, name, group_id, uom, active, created_by)
        VALUES (v_mst, r.ma_vattu, coalesce(nullif(btrim(r.ten_vattu), ''), r.ma_vattu),
                v_group_id, coalesce(nullif(btrim(r.dvt), ''), 'cái'), r.active, v_actor)
        ON CONFLICT (mst, code) DO NOTHING;

        SELECT id INTO STRICT v_item_id FROM portal_v2.item WHERE mst = v_mst AND code = r.ma_vattu;

        INSERT INTO portal_v2.item_account(mst, item_id, account)
        VALUES (v_mst, v_item_id, btrim(r.sohieutk))
        ON CONFLICT DO NOTHING;

        INSERT INTO portal_v2.item_legacy_map(
            mst, legacy_warehouse, legacy_group, legacy_account, legacy_code, legacy_year,
            item_id, snapshot_name, snapshot_group, snapshot_uom
        ) VALUES (
            v_mst, r.ma_kho, coalesce(r.ma_nhom, ''), btrim(r.sohieutk), r.ma_vattu, r.nam,
            v_item_id, r.ten_vattu, r.ma_nhom, r.dvt
        ) ON CONFLICT DO NOTHING;

        INSERT INTO portal_v2.item_opening(mst, year, warehouse, item_id, account, qty, amount, confirmed, updated_by)
        VALUES (v_mst, r.nam, r.ma_kho, v_item_id, btrim(r.sohieutk), r.qty, r.amt, true, v_actor)
        ON CONFLICT (mst, year, warehouse, item_id, account) DO NOTHING;

        v_migrated := v_migrated + 1;
    END LOOP;

    OPEN p_result FOR SELECT v_migrated AS migrated, v_skipped AS skipped, v_conflicts AS conflicts;
END $$;

-- GET /api/portal/items?warehouse=...&date=...&q=...
CREATE OR REPLACE PROCEDURE portal_v2.item_search_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := nullif(btrim(p->>'mst'), '');
    v_uid text := nullif(btrim(p->>'uid'), '');
    v_wh text := nullif(btrim(p->>'warehouse'), '');
    v_date date := coalesce(portal_v2.voucher_day(p->>'date'), current_date);
    v_year integer := coalesce(nullif(p->>'year', '')::integer, extract(year FROM v_date)::integer);
    v_q text := lower(btrim(coalesce(p->>'q', '')));
    v_page integer := greatest(1, coalesce((p->>'page')::integer, 1));
    v_size integer := greatest(1, least(100, coalesce((p->>'size')::integer, 30)));
    v_offset integer := (v_page - 1) * v_size;
BEGIN
    IF v_mst IS NULL OR v_uid IS NULL THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Thiếu ngữ cảnh đơn vị hoặc người dùng.');
    END IF;

    OPEN p_result FOR
    WITH filtered AS (
        SELECT i.id, i.code, i.name, i.group_id, i.uom, i.version, i.active,
               (SELECT g.code FROM portal_v2.item_group g WHERE g.id = i.group_id) AS group_code,
               coalesce((SELECT jsonb_agg(a.account ORDER BY a.account)
                         FROM portal_v2.item_account a WHERE a.mst = i.mst AND a.item_id = i.id), '[]'::jsonb) AS accounts,
               CASE WHEN v_wh IS NULL THEN
                   coalesce((SELECT sum(o.qty) FROM portal_v2.item_opening o
                             WHERE o.mst = i.mst AND o.year = v_year AND o.item_id = i.id), 0)
               ELSE
                   coalesce((SELECT sum(o.qty) FROM portal_v2.item_opening o
                             WHERE o.mst = i.mst AND o.year = v_year AND o.warehouse = v_wh AND o.item_id = i.id), 0)
               END AS opening_qty,
               CASE WHEN v_wh IS NULL THEN
                   EXISTS (SELECT 1 FROM portal_v2.item_opening o
                           WHERE o.mst = i.mst AND o.year = v_year AND o.item_id = i.id AND o.confirmed)
               ELSE
                   EXISTS (SELECT 1 FROM portal_v2.item_opening o
                           WHERE o.mst = i.mst AND o.year = v_year AND o.warehouse = v_wh AND o.item_id = i.id AND o.confirmed)
               END AS opening_known,
               coalesce((SELECT sum(n.soluong) FROM public.tblchungtu_dtl_nhapvattu n
                         WHERE n.mst = i.mst AND n.ma_vattu = i.code
                           AND (v_wh IS NULL OR n.tk_no_ma_kho = v_wh)
                           AND n.ngay_ct >= make_date(v_year, 1, 1) AND n.ngay_ct <= v_date), 0)
               - coalesce((SELECT sum(x.soluong) FROM public.tblchungtu_dtl_xuatvattu x
                           WHERE x.mst = i.mst AND x.ma_vattu = i.code
                             AND (v_wh IS NULL OR x.tk_co_ma_kho = v_wh)
                             AND x.ngay_ct >= make_date(v_year, 1, 1) AND x.ngay_ct <= v_date), 0) AS net_move
        FROM portal_v2.item i
        WHERE i.mst = v_mst AND i.active
          AND (v_q = '' OR strpos(lower(i.code), v_q) > 0 OR strpos(lower(i.name), v_q) > 0)
    ), paged AS (
        SELECT f.*, count(*) OVER() AS total_count
        FROM filtered f
        ORDER BY f.code COLLATE "C", f.id
        LIMIT v_size OFFSET v_offset
    )
    SELECT id::text AS id, code, name, group_id::text AS "groupId", group_code AS "groupCode",
           group_code AS category, uom, accounts,
           trim_scale(opening_qty + net_move)::text AS available,
           opening_known AS "openingKnown", version, total_count AS total
    FROM paged;
END $$;

-- QA-16: List active item groups for Quick-Create dropdown
CREATE OR REPLACE PROCEDURE portal_v2.item_groups_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := nullif(btrim(p->>'mst'), '');
    v_uid text := nullif(btrim(p->>'uid'), '');
BEGIN
    IF v_mst IS NULL OR v_uid IS NULL THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Thiếu ngữ cảnh đơn vị hoặc người dùng.');
    END IF;
    OPEN p_result FOR
    SELECT g.id::text AS id, g.code, g.name
    FROM portal_v2.item_group g
    WHERE g.mst = v_mst AND g.active
    ORDER BY g.code COLLATE "C", g.name;
END $$;

-- POST /api/portal/items: quick-add item with concurrency protection & requestId idempotency (WH01–WH04).
CREATE OR REPLACE PROCEDURE portal_v2.item_create_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := nullif(btrim(p->>'mst'), '');
    v_uid text := nullif(btrim(p->>'uid'), '');
    v_code text := btrim(coalesce(p->>'code', ''));
    v_name text := btrim(coalesce(p->>'name', ''));
    v_group_text text := nullif(btrim(coalesce(p->>'groupId', '')), '');
    v_uom text := btrim(coalesce(p->>'uom', ''));
    v_req_id uuid := nullif(btrim(coalesce(p->>'requestId', '')), '')::uuid;
    v_accounts jsonb := coalesce(p->'accounts', '[]'::jsonb);
    v_group_id uuid;
    v_item portal_v2.item%rowtype;
    v_acc text;
    v_existing_id uuid;
BEGIN
    IF v_mst IS NULL OR v_uid IS NULL THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Thiếu ngữ cảnh đơn vị.');
    END IF;
    IF NOT EXISTS (SELECT 1 FROM portal_v2.unit_access WHERE mst = v_mst AND user_id = v_uid AND role = 'manager')
       AND NOT EXISTS (SELECT 1 FROM portal_v2.unit_permission WHERE mst = v_mst AND user_id = v_uid AND permission = 'item.write') THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Không có quyền thêm mới danh mục vật tư.');
    END IF;
    IF v_code = '' OR length(v_code) > 50 OR v_name = '' OR length(v_name) > 200
       OR v_uom = '' OR length(v_uom) > 50 OR v_group_text IS NULL OR v_req_id IS NULL THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Nhập đủ mã, tên, nhóm, đơn vị tính và mã yêu cầu hợp lệ.');
    END IF;
    IF jsonb_typeof(v_accounts) <> 'array' OR jsonb_array_length(v_accounts) = 0 THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Chọn ít nhất một tài khoản kho hợp lệ cho vật tư.');
    END IF;

    -- Resolve groupId either as UUID or as group code within the same MST
    IF v_group_text ~ '^[0-9a-fA-F-]{36}$' THEN
        SELECT id INTO v_group_id FROM portal_v2.item_group WHERE mst = v_mst AND id = v_group_text::uuid AND active;
    ELSE
        SELECT id INTO v_group_id FROM portal_v2.item_group WHERE mst = v_mst AND code = v_group_text AND active;
    END IF;
    IF v_group_id IS NULL THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Nhóm vật tư không tồn tại trong đơn vị.');
    END IF;

    -- Validate all accounts exist in unit chart of accounts
    FOR v_acc IN SELECT btrim(value) FROM jsonb_array_elements_text(v_accounts) LOOP
        IF v_acc = '' OR NOT EXISTS (SELECT 1 FROM public.tbldmtaikhoan WHERE mst = v_mst AND sohieutk = v_acc AND trang_thai = 1) THEN
            PERFORM portal_v2.fail('V0400', 'validation_failed', format('Tài khoản %s chưa mở trong sổ đơn vị.', v_acc));
        END IF;
    END LOOP;

    -- Lock on (mst, code) so concurrent requests serialize cleanly (WH03)
    PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|', 'item_create', v_mst, v_code), 0));

    -- Idempotency check by (mst, request_id)
    SELECT * INTO v_item FROM portal_v2.item WHERE mst = v_mst AND request_id = v_req_id;
    IF FOUND THEN
        IF v_item.created_by = v_uid AND v_item.code = v_code AND v_item.name = v_name
           AND v_item.group_id = v_group_id AND v_item.uom = v_uom THEN
            OPEN p_result FOR SELECT v_item.id::text AS id, v_item.code, v_item.name, v_item.group_id::text AS "groupId",
                (SELECT g.code FROM portal_v2.item_group g WHERE g.id = v_item.group_id) AS "groupCode",
                (SELECT g.code FROM portal_v2.item_group g WHERE g.id = v_item.group_id) AS category,
                v_item.uom,
                (SELECT jsonb_agg(a.account ORDER BY a.account) FROM portal_v2.item_account a
                 WHERE a.mst = v_mst AND a.item_id = v_item.id) AS accounts,
                '0'::text AS available, false AS "openingKnown", v_item.version;
            RETURN;
        END IF;
        PERFORM portal_v2.fail('V0409', 'request_conflict', 'Mã yêu cầu đã dùng cho vật tư khác.');
    END IF;

    -- Check duplicate code within MST (exact string, leading zeros preserved: '1' != '01')
    SELECT * INTO v_item FROM portal_v2.item WHERE mst = v_mst AND code = v_code;
    IF FOUND THEN
        RAISE EXCEPTION USING ERRCODE = 'V0409',
            MESSAGE = format('Mã vật tư %s đã tồn tại trong đơn vị.', v_code),
            DETAIL = jsonb_build_object(
                'code', 'item_exists',
                'existingId', v_item.id::text,
                'existing', jsonb_build_object(
                    'id', v_item.id::text,
                    'code', v_item.code,
                    'name', v_item.name,
                    'groupId', v_item.group_id::text,
                    'groupCode', (SELECT g.code FROM portal_v2.item_group g WHERE g.id = v_item.group_id),
                    'category', (SELECT g.code FROM portal_v2.item_group g WHERE g.id = v_item.group_id),
                    'uom', v_item.uom,
                    'accounts', coalesce((SELECT jsonb_agg(a.account ORDER BY a.account)
                                          FROM portal_v2.item_account a
                                          WHERE a.mst = v_mst AND a.item_id = v_item.id), '[]'::jsonb)
                )
            )::text;
    END IF;

    INSERT INTO portal_v2.item(mst, code, name, group_id, uom, active, version, request_id, created_by)
    VALUES (v_mst, v_code, v_name, v_group_id, v_uom, true, 1, v_req_id, v_uid)
    RETURNING * INTO v_item;

    FOR v_acc IN SELECT DISTINCT btrim(value) FROM jsonb_array_elements_text(v_accounts) LOOP
        INSERT INTO portal_v2.item_account(mst, item_id, account) VALUES (v_mst, v_item.id, v_acc) ON CONFLICT DO NOTHING;
    END LOOP;

    -- Note: Quick-add NEVER creates or overwrites item_opening (SPEC §4).
    OPEN p_result FOR SELECT v_item.id::text AS id, v_item.code, v_item.name, v_item.group_id::text AS "groupId",
        (SELECT g.code FROM portal_v2.item_group g WHERE g.id = v_item.group_id) AS "groupCode",
        (SELECT g.code FROM portal_v2.item_group g WHERE g.id = v_item.group_id) AS category,
        v_item.uom,
        (SELECT jsonb_agg(a.account ORDER BY a.account) FROM portal_v2.item_account a
         WHERE a.mst = v_mst AND a.item_id = v_item.id) AS accounts,
        '0'::text AS available, false AS "openingKnown", v_item.version;
END $$;

-- PUT /api/portal/item-openings/{warehouse}/{itemId}: save opening balances per (mst, year, warehouse, itemId, account).
-- Separate opening permission, year-scoped opening_lock, marks cost_dirty & invalidates previews on post-movement edit (F-07, R3-13/R3-14).
CREATE OR REPLACE PROCEDURE portal_v2.item_opening_save_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    v_mst text := nullif(btrim(p->>'mst'), '');
    v_uid text := nullif(btrim(p->>'uid'), '');
    v_wh text := nullif(btrim(p->>'warehouse'), '');
    v_item_id uuid := (p->>'itemId')::uuid;
    v_year integer := (p->>'year')::integer;
    v_expected_ver integer := CASE WHEN p ? 'version' AND p->>'version' IS NOT NULL THEN (p->>'version')::integer ELSE NULL END;
    v_balances jsonb := coalesce(p->'balances', '[]'::jsonb);
    v_item portal_v2.item%rowtype;
    v_row jsonb;
    v_acc text;
    v_qty numeric;
    v_amt numeric;
    v_confirmed boolean;
    v_existing portal_v2.item_opening%rowtype;
    v_new_ver integer := 1;
    v_has_move boolean;
BEGIN
    IF v_mst IS NULL OR v_uid IS NULL OR v_wh IS NULL OR v_year IS NULL THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Thiếu thông tin đơn vị, năm hoặc kho.');
    END IF;
    -- Opening balance permission is independent of item creation permission (SPEC §4)
    IF NOT EXISTS (SELECT 1 FROM portal_v2.unit_access WHERE mst = v_mst AND user_id = v_uid AND role = 'manager')
       AND NOT EXISTS (SELECT 1 FROM portal_v2.unit_permission WHERE mst = v_mst AND user_id = v_uid AND permission = 'item.opening.write') THEN
        PERFORM portal_v2.fail('V0403', 'not_allowed', 'Không có quyền cập nhật tồn đầu kỳ vật tư.');
    END IF;

    PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|', 'opening', v_mst, v_year::text), 0));

    -- Check year-scoped opening_lock (F-07, R3-14)
    IF EXISTS (SELECT 1 FROM portal_v2.opening_lock WHERE mst = v_mst AND year IN (v_year, 0)) THEN
        PERFORM portal_v2.fail('V0409', 'opening_locked', format('Số dư đầu kỳ năm %s đã chốt.', v_year));
    END IF;

    SELECT * INTO v_item FROM portal_v2.item WHERE mst = v_mst AND id = v_item_id FOR SHARE;
    IF NOT FOUND THEN
        PERFORM portal_v2.fail('V0404', 'not_found', 'Không tìm thấy thẻ vật tư.');
    END IF;

    IF jsonb_typeof(v_balances) <> 'array' OR jsonb_array_length(v_balances) = 0 THEN
        PERFORM portal_v2.fail('V0400', 'validation_failed', 'Danh sách số dư tồn đầu không được rỗng.');
    END IF;

    -- Check if movements already exist for this item/warehouse in this year; if so, block if any period in year is closed
    v_has_move := portal_v2.item_has_movements_in_year(v_mst, v_year, v_wh, v_item.code);
    IF v_has_move AND portal_v2.year_has_closed_period(v_mst, v_year) THEN
        PERFORM portal_v2.fail('V0409', 'period_locked',
            format('Không được sửa tồn đầu kỳ năm %s khi đã có kỳ khóa sổ và phát sinh vật tư.', v_year));
    END IF;

    FOR v_row IN SELECT value FROM jsonb_array_elements(v_balances) LOOP
        v_acc := btrim(coalesce(v_row->>'account', ''));
        IF v_acc = '' OR NOT EXISTS (
            SELECT 1 FROM portal_v2.item_account WHERE mst = v_mst AND item_id = v_item_id AND account = v_acc
        ) THEN
            PERFORM portal_v2.fail('V0400', 'validation_failed',
                format('Tài khoản %s chưa được khai báo trên thẻ vật tư %s.', v_acc, v_item.code));
        END IF;
        BEGIN
            v_qty := (v_row->>'qty')::numeric;
            v_amt := (v_row->>'amount')::numeric;
            v_confirmed := coalesce((v_row->>'confirmed')::boolean, true);
        EXCEPTION WHEN data_exception THEN
            PERFORM portal_v2.fail('V0400', 'validation_failed', 'Số lượng hoặc giá trị tồn đầu không hợp lệ.');
        END;
        IF v_qty IS NULL OR v_qty < 0 OR v_amt IS NULL OR v_amt < 0 THEN
            PERFORM portal_v2.fail('V0400', 'validation_failed', 'Số lượng và giá trị tồn đầu không được âm.');
        END IF;

        SELECT * INTO v_existing FROM portal_v2.item_opening
        WHERE mst = v_mst AND year = v_year AND warehouse = v_wh AND item_id = v_item_id AND account = v_acc
        FOR UPDATE;

        IF FOUND THEN
            IF v_expected_ver IS NOT NULL AND v_existing.version IS DISTINCT FROM v_expected_ver THEN
                PERFORM portal_v2.fail('V0409', 'version_conflict', 'Số dư tồn đầu đã được sửa bởi phiên khác.');
            END IF;
            UPDATE portal_v2.item_opening
            SET qty = v_qty, amount = v_amt, confirmed = v_confirmed, version = version + 1,
                updated_by = v_uid, updated_at = now()
            WHERE mst = v_mst AND year = v_year AND warehouse = v_wh AND item_id = v_item_id AND account = v_acc
            RETURNING version INTO v_new_ver;
        ELSE
            IF v_expected_ver IS NOT NULL AND v_expected_ver <> 0 THEN
                PERFORM portal_v2.fail('V0409', 'version_conflict', 'Phiên bản tồn đầu không khớp.');
            END IF;
            INSERT INTO portal_v2.item_opening(mst, year, warehouse, item_id, account, qty, amount, confirmed, version, updated_by)
            VALUES (v_mst, v_year, v_wh, v_item_id, v_acc, v_qty, v_amt, v_confirmed, 1, v_uid)
            RETURNING version INTO v_new_ver;
        END IF;

        -- R3-14: Valid opening edit after movements marks cost_dirty from Jan 1 & invalidates open cost previews
        IF v_has_move THEN
            PERFORM portal_v2.mark_cost_dirty(v_mst, make_date(v_year, 1, 1), v_wh, v_item.code, v_acc,
                'opening_balance_changed', v_item_id::text, v_uid);
        END IF;
    END LOOP;

    IF v_has_move THEN
        PERFORM portal_v2.invalidate_cost_previews(v_mst, v_year);
    END IF;

    OPEN p_result FOR
    SELECT v_wh AS warehouse, v_item_id::text AS "itemId", v_year AS year, v_new_ver AS version,
           v_has_move AS "costDirty",
           (SELECT jsonb_agg(jsonb_build_object(
                'account', o.account, 'qty', trim_scale(o.qty)::text, 'amount', trim_scale(o.amount)::text,
                'confirmed', o.confirmed, 'version', o.version) ORDER BY o.account)
            FROM portal_v2.item_opening o
            WHERE o.mst = v_mst AND o.year = v_year AND o.warehouse = v_wh AND o.item_id = v_item_id) AS balances;
END $$;

-- F-07 (R3-13/R3-14): Unify OpeningBalances C175–C180 stock branch onto portal_v2.item_opening and year-scoped opening_lock.
CREATE OR REPLACE PROCEDURE portal_v2.opening_state_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    fy integer := coalesce(nullif(p->>'year','')::integer,
                           (SELECT min(namtc) FROM public.tbldmnamtaichinh WHERE mst = book),
                           extract(year FROM current_date)::integer);
BEGIN
    OPEN p_result FOR SELECT
        EXISTS(SELECT FROM portal_v2.unit_access WHERE mst = book AND user_id = who AND role = 'manager') AS manager,
        fy AS year,
        (SELECT min(ngay_nhap_so_du)::date::text FROM public.tblthongtindoanhnghiep WHERE mst = book) AS "openingDate",
        l.mst IS NOT NULL AS locked, l.locked_at AS "lockedAt",
        coalesce(nullif(u.fullname,''), u.email, u.username, l.locked_by) AS "lockedBy"
    FROM (VALUES(book)) b(mst)
    LEFT JOIN LATERAL (
        SELECT * FROM portal_v2.opening_lock ol
        WHERE ol.mst = b.mst AND ol.year IN (fy, 0)
        ORDER BY ol.year DESC LIMIT 1
    ) l ON true
    LEFT JOIN public.k_users u ON u.u_id = l.locked_by;
END $$;

CREATE OR REPLACE PROCEDURE portal_v2.opening_rows_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    fy integer := (p->>'year')::integer;
BEGIN
    CASE p->>'tab'
    WHEN 'chart' THEN OPEN p_result FOR
        SELECT a.sohieutk AS account, a.ten_tk AS name, nullif(btrim(a.sohieutk_cha),'') AS parent,
               coalesce(a.du_no_dau_ky,0) AS debit, coalesce(a.du_co_dau_ky,0) AS credit,
               NOT EXISTS(SELECT FROM public.tbldmtaikhoan c WHERE c.mst=a.mst AND nullif(btrim(c.sohieutk_cha),'')=a.sohieutk) AS leaf,
               coalesce(a.chitiet_doituong,0)=1 OR coalesce(a.co_chitiet,0)=1 AS detail, coalesce(a.tk_vattu_hanghoa,0)=1 AS stock
        FROM public.tbldmtaikhoan a WHERE a.mst = book ORDER BY a.sohieutk;
    WHEN 'accounts' THEN OPEN p_result FOR
        SELECT a.sohieutk AS account, a.ten_tk AS name, coalesce(a.du_no_dau_ky,0) AS debit, coalesce(a.du_co_dau_ky,0) AS credit
        FROM public.tbldmtaikhoan a WHERE a.mst = book
          AND NOT EXISTS(SELECT FROM public.tbldmtaikhoan c WHERE c.mst=a.mst AND nullif(btrim(c.sohieutk_cha),'')=a.sohieutk)
        ORDER BY a.sohieutk;
    WHEN 'details' THEN OPEN p_result FOR
        SELECT sohieutk AS account, ma_chitiet AS code, ten_chitiet AS name,
               coalesce(du_no_dau_ky,0) AS debit, coalesce(du_co_dau_ky,0) AS credit
        FROM public.tbldmtaikhoan_chitiet WHERE mst = book ORDER BY sohieutk, ma_chitiet LIMIT 5000;
    WHEN 'stock' THEN OPEN p_result FOR
        -- F-07 / QA-08: Unified stock opening source from portal_v2.item_opening + portal_v2.item (with itemId!)
        SELECT i.id::text AS "itemId", i.code AS code, i.name AS name, o.warehouse AS warehouse, o.account AS account,
               i.uom AS unit, o.qty AS quantity, o.amount AS amount, o.confirmed AS confirmed, o.version AS version
        FROM portal_v2.item_opening o
        JOIN portal_v2.item i ON i.mst = o.mst AND i.id = o.item_id
        WHERE o.mst = book AND o.year = fy
        ORDER BY o.warehouse COLLATE "C", i.code COLLATE "C", o.account
        LIMIT 5000;
    WHEN 'assets' THEN OPEN p_result FOR
        SELECT ma_taisan AS code, ten_taisan AS name, sohieutk AS account,
               coalesce(nguyengia,0) AS cost, coalesce(haomon_luyke,0) AS depreciation
        FROM public.tbldmtaisan WHERE mst = book ORDER BY ma_taisan LIMIT 5000;
    WHEN 'totals' THEN OPEN p_result FOR
        SELECT coalesce(sum(coalesce(du_no_dau_ky,0)),0) AS d, coalesce(sum(coalesce(du_co_dau_ky,0)),0) AS c
        FROM public.tbldmtaikhoan a WHERE a.mst = book
          AND NOT EXISTS(SELECT FROM public.tbldmtaikhoan x WHERE x.mst=a.mst AND nullif(btrim(x.sohieutk_cha),'')=a.sohieutk);
    WHEN 'partners' THEN OPEN p_result FOR
        SELECT d.sohieutk AS account, sum(coalesce(d.du_no_dau_ky,0)) AS dd, sum(coalesce(d.du_co_dau_ky,0)) AS dc,
               coalesce(max(a.du_no_dau_ky),0) AS ad, coalesce(max(a.du_co_dau_ky),0) AS ac
        FROM public.tbldmtaikhoan_chitiet d LEFT JOIN public.tbldmtaikhoan a ON a.mst=d.mst AND a.sohieutk=d.sohieutk
        WHERE d.mst = book GROUP BY d.sohieutk
        HAVING sum(coalesce(d.du_no_dau_ky,0)) <> coalesce(max(a.du_no_dau_ky),0)
            OR sum(coalesce(d.du_co_dau_ky,0)) <> coalesce(max(a.du_co_dau_ky),0)
        ORDER BY 1;
    WHEN 'inventory' THEN OPEN p_result FOR
        -- F-07: Reconcile opening inventory totals per account directly from portal_v2.item_opening
        SELECT o.account AS account, sum(coalesce(o.amount, 0)) AS stock,
               coalesce(max(a.du_no_dau_ky),0) - coalesce(max(a.du_co_dau_ky),0) AS book
        FROM portal_v2.item_opening o
        LEFT JOIN public.tbldmtaikhoan a ON a.mst = o.mst AND a.sohieutk = o.account
        WHERE o.mst = book AND o.year = fy AND o.confirmed
        GROUP BY o.account
        HAVING sum(coalesce(o.amount, 0)) <> coalesce(max(a.du_no_dau_ky),0) - coalesce(max(a.du_co_dau_ky),0)
        ORDER BY 1;
    WHEN 'equipment' THEN OPEN p_result FOR
        SELECT t.sohieutk AS account, sum(coalesce(t.nguyengia,0)) AS cost, coalesce(max(a.du_no_dau_ky),0) AS book
        FROM public.tbldmtaisan t LEFT JOIN public.tbldmtaikhoan a ON a.mst=t.mst AND a.sohieutk=t.sohieutk
        WHERE t.mst = book GROUP BY t.sohieutk HAVING sum(coalesce(t.nguyengia,0)) <> coalesce(max(a.du_no_dau_ky),0) ORDER BY 1;
    WHEN 'wear' THEN OPEN p_result FOR
        SELECT (SELECT coalesce(sum(coalesce(haomon_luyke,0)),0) FROM public.tbldmtaisan WHERE mst = book) AS assets,
               (SELECT coalesce(sum(coalesce(du_co_dau_ky,0)-coalesce(du_no_dau_ky,0)),0) FROM public.tbldmtaikhoan a
                WHERE a.mst = book AND a.sohieutk LIKE '214%'
                  AND NOT EXISTS(SELECT FROM public.tbldmtaikhoan x WHERE x.mst=a.mst AND nullif(btrim(x.sohieutk_cha),'')=a.sohieutk)) AS book;
    WHEN 'log' THEN OPEN p_result FOR
        SELECT g.action, g.reason, g.at, g.year, coalesce(nullif(u.fullname,''), u.email, u.username, g.actor) AS actor
        FROM portal_v2.opening_log g LEFT JOIN public.k_users u ON u.u_id = g.actor
        WHERE g.mst = book AND (g.year IS NULL OR g.year = fy)
        ORDER BY g.at DESC LIMIT 20;
    ELSE RAISE EXCEPTION 'Unsupported opening tab';
    END CASE;
END $$;

CREATE OR REPLACE PROCEDURE portal_v2.opening_counts_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    fy integer := (p->>'year')::integer;
BEGIN
    IF p->>'tab' = 'stock' THEN
        -- F-07: Return item + account availability from portal_v2.item and portal_v2.item_account
        OPEN p_result FOR
        SELECT i.code AS code, ia.account AS account, count(*) AS n
        FROM portal_v2.item i
        JOIN portal_v2.item_account ia ON ia.mst = i.mst AND ia.item_id = i.id
        WHERE i.mst = book AND i.active
        GROUP BY i.code, ia.account;
    ELSE
        OPEN p_result FOR SELECT ma_taisan AS code, count(*) AS n FROM public.tbldmtaisan WHERE mst = book GROUP BY ma_taisan;
    END IF;
END $$;

CREATE OR REPLACE PROCEDURE portal_v2.opening_save_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    fy integer := (p->>'year')::integer;
    r jsonb; x numeric; y numeric;
    v_item_id uuid;
    v_acc text;
    v_wh text;
    v_code text;
    v_confirmed boolean;
    v_any_move boolean := false;
BEGIN
    PERFORM pg_advisory_xact_lock(hashtextextended(concat_ws('|', 'opening', book, fy::text), 0));
    IF EXISTS(SELECT FROM portal_v2.opening_lock WHERE mst = book AND year IN (fy, 0)) THEN
        OPEN p_result FOR SELECT 'locked' AS error; RETURN;
    END IF;
    FOR r IN SELECT value FROM jsonb_array_elements(p->'rows') LOOP
        x := (r->>'x')::numeric;
        y := (r->>'y')::numeric;
        CASE p->>'tab'
        WHEN 'accounts' THEN
            UPDATE public.tbldmtaikhoan SET du_no_dau_ky = x, du_co_dau_ky = y WHERE mst = book AND sohieutk = r->>'account';
        WHEN 'details' THEN
            INSERT INTO public.tbldmtaikhoan_chitiet(mst,sohieutk,ma_chitiet,ten_chitiet,du_no_dau_ky,du_co_dau_ky,su_dung,trang_thai)
            VALUES(book,r->>'account',r->>'code',nullif(r->>'name',''),x,y,true,1)
            ON CONFLICT(mst,sohieutk,ma_chitiet) DO UPDATE SET du_no_dau_ky=excluded.du_no_dau_ky,du_co_dau_ky=excluded.du_co_dau_ky,
                ten_chitiet=coalesce(excluded.ten_chitiet,public.tbldmtaikhoan_chitiet.ten_chitiet);
        WHEN 'stock' THEN
            -- F-07: Write ONLY to portal_v2.item_opening (never legacy tbldmvattu_hanghoa)
            v_code := btrim(coalesce(r->>'code', ''));
            v_wh := btrim(coalesce(r->>'warehouse', ''));
            v_acc := nullif(btrim(coalesce(r->>'account', '')), '');
            v_confirmed := coalesce((r->>'confirmed')::boolean, true);

            SELECT i.id INTO v_item_id FROM portal_v2.item i WHERE i.mst = book AND i.code = v_code AND i.active;
            IF v_item_id IS NULL THEN
                PERFORM portal_v2.fail('V0400', 'validation_failed', format('Chưa có thẻ vật tư %s trong danh mục.', v_code));
            END IF;
            IF v_acc IS NULL THEN
                SELECT ia.account INTO v_acc FROM portal_v2.item_account ia
                WHERE ia.mst = book AND ia.item_id = v_item_id
                ORDER BY ia.account LIMIT 1;
            END IF;
            IF v_acc IS NULL OR NOT EXISTS (
                SELECT 1 FROM portal_v2.item_account WHERE mst = book AND item_id = v_item_id AND account = v_acc
            ) THEN
                PERFORM portal_v2.fail('V0400', 'validation_failed', format('Tài khoản tồn kho không hợp lệ cho vật tư %s.', v_code));
            END IF;

            IF portal_v2.item_has_movements_in_year(book, fy, v_wh, v_code) THEN
                IF portal_v2.year_has_closed_period(book, fy) THEN
                    PERFORM portal_v2.fail('V0409', 'period_locked',
                        format('Không được sửa tồn đầu năm %s vì đã có kỳ chốt và phát sinh vật tư.', fy));
                END IF;
                v_any_move := true;
                PERFORM portal_v2.mark_cost_dirty(book, make_date(fy, 1, 1), v_wh, v_code, v_acc,
                    'opening_balance_changed', v_item_id::text, who);
            END IF;

            INSERT INTO portal_v2.item_opening(mst, year, warehouse, item_id, account, qty, amount, confirmed, version, updated_by)
            VALUES (book, fy, v_wh, v_item_id, v_acc, x, y, v_confirmed, 1, who)
            ON CONFLICT (mst, year, warehouse, item_id, account) DO UPDATE
            SET qty = EXCLUDED.qty, amount = EXCLUDED.amount, confirmed = EXCLUDED.confirmed,
                version = portal_v2.item_opening.version + 1, updated_by = EXCLUDED.updated_by, updated_at = now();
        WHEN 'assets' THEN
            UPDATE public.tbldmtaisan SET nguyengia = x, haomon_luyke = y, giatri_conlai = x - y WHERE mst = book AND ma_taisan = r->>'code';
        ELSE RAISE EXCEPTION 'Unsupported opening tab';
        END CASE;
    END LOOP;
    IF v_any_move THEN
        PERFORM portal_v2.invalidate_cost_previews(book, fy);
    END IF;
    OPEN p_result FOR SELECT true AS ok, v_any_move AS "costDirty";
END $$;

CREATE OR REPLACE PROCEDURE portal_v2.opening_change_v1(IN p_params text, INOUT p_result refcursor)
LANGUAGE plpgsql AS $$
DECLARE
    p jsonb := p_params::jsonb;
    book text := p->>'mst';
    who text := p->>'uid';
    fy integer := coalesce(nullif(p->>'year','')::integer,
                           (SELECT min(namtc) FROM public.tbldmnamtaichinh WHERE mst = book),
                           extract(year FROM current_date)::integer);
BEGIN
    IF NOT EXISTS(SELECT FROM portal_v2.unit_access WHERE mst = book AND user_id = who AND role = 'manager' FOR SHARE) THEN
        RAISE SQLSTATE 'V0403' USING MESSAGE = 'Chỉ quản trị đơn vị thực hiện được thao tác này.';
    END IF;
    IF (p->>'locked')::boolean THEN
        INSERT INTO portal_v2.opening_lock(mst, year, locked_by) VALUES(book, fy, who) ON CONFLICT DO NOTHING;
        IF FOUND THEN INSERT INTO portal_v2.opening_log(mst, year, action, actor) VALUES(book, fy, 'lock', who); END IF;
    ELSE
        DELETE FROM portal_v2.opening_lock WHERE mst = book AND year IN (fy, 0);
        IF NOT FOUND THEN OPEN p_result FOR SELECT 'open' AS error; RETURN; END IF;
        INSERT INTO portal_v2.opening_log(mst, year, action, reason, actor) VALUES(book, fy, 'unlock', p->>'reason', who);
    END IF;
    OPEN p_result FOR SELECT (p->>'locked')::boolean AS locked, fy AS year;
END $$;

-- Update inventory_rows to read unified item_opening (and unmigrated legacy items without double counting).
CREATE OR REPLACE FUNCTION portal_v2.inventory_rows(p_mst text, p_from date, p_to date)
RETURNS TABLE(code text, name text, warehouse text, opening_qty numeric, incoming numeric, outgoing numeric,
              closing_qty numeric, on_hand numeric)
LANGUAGE sql STABLE AS $$
    WITH movement AS (
        SELECT t.ma_vattu code, t.tk_no_ma_kho warehouse, t.ten_vattu name, t.soluong qty, t.ngay_ct dt, 1 dir
        FROM public.tblchungtu_dtl_nhapvattu t
        WHERE t.mst = p_mst AND t.ngay_ct >= date_trunc('year', p_from) AND t.ngay_ct < p_to + 1
        UNION ALL
        SELECT t.ma_vattu, t.tk_co_ma_kho, t.ten_vattu, t.soluong, t.ngay_ct, -1
        FROM public.tblchungtu_dtl_xuatvattu t
        WHERE t.mst = p_mst AND t.ngay_ct >= date_trunc('year', p_from) AND t.ngay_ct < p_to + 1
    ), flows AS (
        SELECT m.code, m.warehouse, max(m.name) name,
            sum(m.dir * m.qty) FILTER (WHERE m.dt < p_from) prior,
            sum(m.qty) FILTER (WHERE m.dt >= p_from AND m.dir = 1) incoming,
            sum(m.qty) FILTER (WHERE m.dt >= p_from AND m.dir = -1) outgoing
        FROM movement m GROUP BY m.code, m.warehouse
    ), new_opening AS (
        SELECT i.code, o.warehouse, max(i.name) name, sum(o.qty) qty
        FROM portal_v2.item_opening o
        JOIN portal_v2.item i ON i.mst = o.mst AND i.id = o.item_id
        WHERE o.mst = p_mst AND o.year = extract(year FROM p_from)::integer AND o.confirmed
        GROUP BY i.code, o.warehouse
    ), legacy_opening AS (
        SELECT t.ma_vattu code, t.ma_kho warehouse, max(t.ten_vattu) name, sum(t.luong_dau_ky) qty
        FROM public.tbldmvattu_hanghoa t
        WHERE t.mst = p_mst AND t.nam::text = extract(year FROM p_from)::int::text
          AND NOT EXISTS (SELECT 1 FROM new_opening n WHERE n.code = t.ma_vattu AND n.warehouse = t.ma_kho)
        GROUP BY t.ma_vattu, t.ma_kho
    ), opening AS (
        SELECT * FROM new_opening UNION ALL SELECT * FROM legacy_opening
    )
    SELECT coalesce(o.code, f.code)::text, coalesce(o.name, f.name)::text, coalesce(o.warehouse, f.warehouse)::text,
        o.qty + coalesce(f.prior, 0), coalesce(f.incoming, 0), coalesce(f.outgoing, 0),
        o.qty + coalesce(f.prior, 0) + coalesce(f.incoming, 0) - coalesce(f.outgoing, 0),
        coalesce(o.qty, 0) + coalesce(f.prior, 0) + coalesce(f.incoming, 0) - coalesce(f.outgoing, 0)
    FROM opening o FULL JOIN flows f ON o.code = f.code AND o.warehouse = f.warehouse;
$$;

-- WH06 / QA-03 (G3–G7): Support non-deductible VAT (line or draft fallback), HALF_UP VAT per tax rate group,
-- and F-06 Largest Remainder allocation of tax across lines in purchase.post_receipt.
CREATE OR REPLACE FUNCTION purchase.post_receipt(doc purchase.receipt, actor text) RETURNS text
LANGUAGE plpgsql AS $$
DECLARE
    h text := 'PN' || nextval('purchase.header_seq');
    partner public.tblkhachhang_nhacungcap;
    item record;
    line jsonb;
    d date := (doc.body->>'date')::date;
    v_year integer := extract(year FROM d);
    v_num text;
    v_stt integer;
    amount numeric;
    tax numeric;
    stock_amt numeric;
    stock_price numeric;
    non_deductible boolean;
    draft_nd boolean := coalesce((doc.body->>'nonDeductible')::boolean, (doc.body->>'khongKhauTru')::boolean, false);
    v_tax_map jsonb := '{}'::jsonb;
    v_grp record;
    v_grp_tax numeric;
    v_alloc jsonb;
    v_a jsonb;
    v_lid text;
    n integer := 0;
    row_id text;
BEGIN
    PERFORM portal_v2.partner_lock_shared(doc.mst);
    SELECT * INTO STRICT partner FROM public.tblkhachhang_nhacungcap
      WHERE mst=doc.mst AND id=portal_v2.partner_resolve(doc.mst,'customer',doc.body->>'supplier') AND trang_thai=1;
    PERFORM portal_v2.partner_add_role(doc.mst,partner.id,'supplier',actor,h);
    IF EXISTS (SELECT FROM public.tblchungtu_dtl_hoadon i WHERE i.mst=doc.mst
        AND i.mst_nguoi_muaban=partner.mst_kh_ncc AND upper(btrim(i.kyhieu_hoadon))=upper(btrim(doc.body->>'series'))
        AND upper(btrim(i.so_hoadon))=upper(btrim(doc.body->>'invoice'))
        AND extract(year FROM i.ngay_hoadon)=extract(year FROM (doc.body->>'invoiceDate')::date)) THEN
        RAISE EXCEPTION 'Hóa đơn của nhà cung cấp đã có trong sổ mua vào.';
    END IF;
    v_num := coalesce(nullif(btrim(doc.voucher_number),''),portal_v2.next_voucher_number(doc.mst,v_year,'PN','purchase_receipt',doc.id::text));
    v_stt := portal_v2.next_book_stt(doc.mst,v_year);
    INSERT INTO public.tblchungtu_hdr(id,mst,kyhieu_ct,stt_gs,loai_chungtu,ngay_ct,noi_dung,ma_dv,
        mst_donvi,ten_donvi,hinhthuctt,nsd,ngay_thaydoi)
      VALUES(h,doc.mst,v_num,v_stt,'PN',d,doc.body->>'note',partner.id,
        partner.mst_kh_ncc,partner.ten_congty,'Công nợ',actor,now());

    -- Compute HALF_UP VAT per tax rate group (G3-G7) and allocate across lines via F-06 Largest Remainder
    -- QA-R2-01: use stable key (lineId or zero-padded 6-digit ordinal) and compute tax strictly server-side
    FOR v_grp IN
        WITH numbered AS (
            SELECT coalesce(nullif(btrim(l->>'lineId'), ''), lpad(ord::text, 6, '0')) AS lid,
                   coalesce((l->>'vat')::numeric, 0) AS vat_rate,
                   round((l->>'qty')::numeric * (l->>'price')::numeric) AS net_amt
            FROM jsonb_array_elements(doc.body->'lines') WITH ORDINALITY AS t(l, ord)
        )
        SELECT vat_rate,
               sum(net_amt) AS total_net,
               jsonb_agg(jsonb_build_object('id', lid, 'base', net_amt) ORDER BY lid COLLATE "C") AS targets
        FROM numbered
        GROUP BY vat_rate
    LOOP
        v_grp_tax := round(v_grp.total_net * v_grp.vat_rate / 100, 0);
        IF v_grp_tax > 0 THEN
            v_alloc := portal_v2.allocate_largest_remainder(v_grp_tax, 0, v_grp.targets);
            FOR v_a IN SELECT value FROM jsonb_array_elements(v_alloc) LOOP
                v_tax_map := v_tax_map || jsonb_build_object(v_a->>'id', (v_a->>'amount')::numeric);
            END LOOP;
        END IF;
    END LOOP;

    FOR line IN SELECT value FROM jsonb_array_elements(doc.body->'lines') LOOP
        n := n+1;
        v_lid := coalesce(nullif(btrim(line->>'lineId'), ''), lpad(n::text, 6, '0'));
        SELECT m.account, m.group_code, m.name, m.uom INTO item
        FROM portal_v2.stock_item_match(doc.mst, extract(year FROM d)::int, line->>'warehouse', line->>'sku',
            line->>'account', line->>'group', true) m
        WHERE m.account = line->>'account' AND m.group_code = line->>'group' LIMIT 1;
        IF NOT FOUND THEN RAISE EXCEPTION 'Có vật tư không còn hiệu lực trong kỳ.'; END IF;
        amount := round((line->>'qty')::numeric * (line->>'price')::numeric);
        non_deductible := coalesce((line->>'nonDeductible')::boolean, (line->>'khongKhauTru')::boolean, draft_nd, false);
        tax := coalesce((v_tax_map->>v_lid)::numeric, 0);
        stock_amt := CASE WHEN non_deductible THEN amount + tax ELSE amount END;
        stock_price := CASE WHEN non_deductible AND (line->>'qty')::numeric > 0
                            THEN round(stock_amt / (line->>'qty')::numeric, 8)
                            ELSE (line->>'price')::numeric END;
        row_id := h || '-' || n;
        INSERT INTO public.tblchungtu_dtl_nhapvattu
          (id,mst,hdr_id,ngay_ct,tk_no,tk_no_ma_kho,tk_no_ma_nhom,tk_co,ma_vattu,ten_vattu,
           dvt,soluong,soluong_theochungtu,don_gia,thanh_tien,dong_hachtoan)
          VALUES(row_id,doc.mst,h,d,item.account,line->>'warehouse',item.group_code,'331',line->>'sku',
           item.name,item.uom,(line->>'qty')::numeric,(line->>'qty')::numeric,
           stock_price,stock_amt,2*n-1);
        INSERT INTO public.tblchungtu_dtl_hachtoan
          (id,mst,hdr_id,ngay_ct,dong_ct,tk_no,tk_co,doituong_co,so_tien,kyhieu_so_hoadon)
          VALUES(row_id,doc.mst,h,d,2*n-1,item.account,'331',partner.id,stock_amt,doc.body->>'invoice');
        IF tax > 0 AND NOT non_deductible THEN
          INSERT INTO public.tblchungtu_dtl_hachtoan
            (id,mst,hdr_id,ngay_ct,dong_ct,tk_no,tk_co,doituong_co,so_tien,kyhieu_so_hoadon)
            VALUES(row_id||'T',doc.mst,h,d,2*n,'1331','331',partner.id,tax,doc.body->>'invoice');
        END IF;
        INSERT INTO public.tblchungtu_dtl_hoadon
          (id,mst,hdr_id,ngay_ct,tk_no,tk_co,kyhieu_hoadon,so_hoadon,ngay_hoadon,nguoi_muaban,
           mst_nguoi_muaban,tien_hang,thuesuat,thue,tongtien,khong_khau_tru)
          VALUES(row_id,doc.mst,h,d,CASE WHEN non_deductible THEN NULL ELSE '1331' END,'331',
           doc.body->>'series',doc.body->>'invoice',(doc.body->>'invoiceDate')::date,
           left(partner.ten_congty,100),partner.mst_kh_ncc,amount,(line->>'vat')::numeric,tax,amount+tax,non_deductible);
    END LOOP;
    RETURN h;
END $$;

REVOKE EXECUTE ON FUNCTION portal_v2.item_immutable_after_movement(),
    portal_v2.invalidate_cost_previews(text,integer),
    portal_v2.item_has_movements_in_year(text,integer,text,text),
    portal_v2.year_has_closed_period(text,integer) FROM PUBLIC;
REVOKE EXECUTE ON PROCEDURE portal_v2.item_migrate_legacy_v1(text,refcursor),
    portal_v2.item_search_v1(text,refcursor),
    portal_v2.item_groups_v1(text,refcursor),
    portal_v2.item_create_v1(text,refcursor),
    portal_v2.item_opening_save_v1(text,refcursor) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION portal_v2.stock_item_match(text,integer,text,text,text,text,boolean),
    portal_v2.stock_item_list(text,integer) FROM PUBLIC;
COMMIT;
