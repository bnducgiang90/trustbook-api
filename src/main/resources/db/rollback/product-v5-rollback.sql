-- Rollback of product-v5.sql. Puts the four unused procedures back as they were.
-- Plain text passwords that were cleared are not restored, on purpose.
BEGIN;

CREATE OR REPLACE PROCEDURE public.get_categories_by_id(IN p_id integer, INOUT result_cursor refcursor)
 LANGUAGE plpgsql
AS $procedure$
BEGIN
    OPEN result_cursor FOR
    SELECT id, name
    FROM categories
    WHERE id = p_id;
END;
$procedure$;

CREATE OR REPLACE PROCEDURE public.update_item(IN p_id integer, IN p_name text)
 LANGUAGE plpgsql
AS $procedure$
BEGIN
    update categories
    set name = p_name
    WHERE id = p_id;
END;
$procedure$;

CREATE OR REPLACE PROCEDURE public.sp_user_create_item(IN p_email text, IN p_hash_password text, IN p_pass_word text, IN p_full_name text)
 LANGUAGE plpgsql
AS $procedure$
BEGIN
    insert into public.k_users
        (id, email, hash_password, pass_word, full_name, created_date, created_by, updated_date, updated_by)
    values (nextval('k_users_id_seq'::regclass), p_email, p_hash_password, p_pass_word, p_full_name, now(), 'admin', null, null);
END;
$procedure$;

CREATE OR REPLACE PROCEDURE public.sp_users_insert(IN p_params text)
 LANGUAGE plpgsql
AS $procedure$
DECLARE
    v_id INTEGER;
    v_json_params json;
BEGIN
    v_json_params := p_params::json;
    INSERT INTO k_users (username, email, hash_password, password, fullname, phone, address, Citizen_ID,
                         org_id, org_u_id, created_at, created_by)
    VALUES ((v_json_params->>'username')::varchar(100), (v_json_params->>'email')::varchar(100),
            (v_json_params->>'hash_password')::TEXT, (v_json_params->>'password')::TEXT,
            (v_json_params->>'fullname')::TEXT, (v_json_params->>'phone')::varchar(100),
            (v_json_params->>'address')::varchar(500), (v_json_params->>'citizen_id')::varchar(100),
            (v_json_params->>'org_id')::BIGINT, (v_json_params->>'org_u_id')::varchar(36),
            now(), (v_json_params->>'created_by')::TEXT)
    RETURNING id INTO v_id;
    RAISE NOTICE 'Inserted user with ID: %', v_id;
END;
$procedure$;

COMMIT;
