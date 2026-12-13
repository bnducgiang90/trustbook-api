-- Disposable local schema-only restore. Supply a new test password with psql -v pw=... .
BEGIN;
DO $$ BEGIN
    IF EXISTS (SELECT FROM k_users) OR EXISTS (SELECT FROM purchase.unit) THEN
        RAISE EXCEPTION 'Fixture requires an empty local schema-only restore.';
    END IF;
END $$;
INSERT INTO k_orgs(id,tax_code,k_name,email) VALUES(1,'9900000001','An Phú · Dữ liệu thử','demo@example.invalid');
INSERT INTO k_users(id,u_id,username,email,hash_password,password,fullname,org_id,org_u_id)
SELECT n, 'pilot-'||n, account, account||'@example.invalid',crypt(:'pw',gen_salt('bf')), '',account,1,u_id FROM k_orgs
CROSS JOIN (VALUES (1,'nguoilap'),(2,'nguoiduyet')) a(n,account);
INSERT INTO purchase.unit VALUES ('9900000001','Thương mại An Phú'),('9900000002','Vật tư Minh An');
INSERT INTO purchase.period SELECT mst,date '2026-11-01',true FROM purchase.unit;
INSERT INTO purchase.member SELECT u.u_id,t.mst,u.username='nguoiduyet' FROM k_users u CROSS JOIN purchase.unit t;
INSERT INTO tbldmkhachhang(id,mst,mst_kh_ncc,ten_congty,nha_cungcap)
SELECT 'NCC01',mst,'9900000003','Công ty Vật liệu Đông Bắc',true FROM purchase.unit;
INSERT INTO tbldmvattu_hanghoa(mst,sohieutk,ma_kho,ma_nhom,ma_vattu,ten_vattu,dvt,nam)
SELECT mst,'152','K01','VL',sku,title,unit,2026 FROM purchase.unit CROSS JOIN
(VALUES('VT01','Thép hộp 40 × 40','Cây'),('VT02','Tấm nhôm 2 mm','Tấm')) v(sku,title,unit);
-- Only the archived fixture needs a fiscal-year shim. Keep the current procedure intact.
\if :{?use_stub}
\else
\set use_stub true
\endif
\if :use_stub
-- The archived schema predates the fiscal-year lookup used by the current login page.
ALTER PROCEDURE sp_cate_search(text,refcursor) RENAME TO archived_cate_search;
CREATE PROCEDURE sp_cate_search(IN p_params text, INOUT result_cursor refcursor) LANGUAGE plpgsql AS $$
BEGIN
 IF p_params::json->>'table_code'='tbldmnamtaichinh' THEN
 OPEN result_cursor FOR SELECT DISTINCT extract(year FROM month)::int AS namtc,1 AS total
 FROM purchase.period WHERE mst=p_params::json->>'tax_code';
 ELSE CALL archived_cate_search(p_params,result_cursor); END IF;
END $$;
\endif
COMMIT;
