-- Access checks shared by the HTTP interceptors and invoice intake.
begin;
create or replace procedure portal_v2.access_unit_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select role from portal_v2.unit_access
        where mst=p->>'mst' and user_id=p->>'uid';
end $$;

create or replace procedure portal_v2.access_year_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select namtc from public.tbldmnamtaichinh
        where mst=p->>'mst' and namtc=(p->>'year')::int;
end $$;

create or replace procedure portal_v2.access_purchase_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select exists(select from commerce.unit where mst=p->>'mst')
        and not exists(select from portal_v2.unit_access where mst=p->>'mst' and user_id=p->>'uid') as denied;
end $$;

create or replace procedure portal_v2.access_book_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select w.ends<=now() as expired,
        w.ends+((p->>'exportDays')::integer * interval '1 day')<=now() as archived,u.read_only
        from commerce.unit u join commerce.workspace w on w.id=u.workspace where u.mst=p->>'mst';
end $$;

revoke execute on procedure portal_v2.access_unit_v1(text,refcursor), portal_v2.access_year_v1(text,refcursor),
    portal_v2.access_purchase_v1(text,refcursor), portal_v2.access_book_v1(text,refcursor) from public;
commit;
