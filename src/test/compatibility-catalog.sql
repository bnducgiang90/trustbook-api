-- Only the read path used by the existing account E2E. No write fallback.
create or replace procedure public.archived_cate_search(in p_params text,inout result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
 if p->>'table_code' = 'tbldmtaikhoan' then
   open result for select a.*,count(*) over() as total from public.tbldmtaikhoan a
   where mst=p#>>'{user,tax_code}' and (p->>'sohieutk' is null or sohieutk=p->>'sohieutk' or ten_tk=p->>'ten_tk')
   order by sohieutk;
 else raise exception 'No legacy catalog implementation in schema dump'; end if;
end $$;
