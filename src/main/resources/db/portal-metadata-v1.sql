-- Only enabled catalog definitions can supply identifiers. Always bind record values.
begin;

create or replace procedure portal_v2.metadata_tables_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
begin
    open p_result for select * from public.k_metadata
      where status=1 and (p_params::jsonb->>'table' is null or table_name=p_params::jsonb->>'table')
      order by table_name;
end $$;

create or replace procedure portal_v2.metadata_read_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    meta public.k_metadata%rowtype;
    target text := p->>'table';
    projection text := '*';
    predicate text := 'true';
    field text;
    conditions text[] := '{}';
    dropdown jsonb;
begin
    select * into strict meta from public.k_metadata where table_name=target and status=1 limit 1;
    if p ? 'dropdown' then
        dropdown := meta.column_dropdown_sources::jsonb -> (p->>'dropdown')::int;
        if (dropdown->>'type') is distinct from 'dropdown'
          or coalesce(dropdown->>'value_column','') !~ '^[a-z][a-z0-9_]*$'
          or coalesce(dropdown->>'label_column','') !~ '^[a-z][a-z0-9_]*$' then
            raise sqlstate 'TB400';
        end if;
        target := dropdown->>'source_table';
        projection := format('%I as id, %I as name',dropdown->>'value_column',dropdown->>'label_column');
    elsif coalesce(p->>'query','') !~ '^[[:space:]]*$' then
        for field in select jsonb_array_elements_text(meta.column_searchs::jsonb) loop
            if field !~ '^[a-z][a-z0-9_]*$' or not (meta.columns::jsonb ? field) then
                raise sqlstate 'TB400';
            end if;
            conditions := array_append(conditions,format('%I::text ilike $2',field));
        end loop;
        if cardinality(conditions)>0 then predicate := '('||array_to_string(conditions,' or ')||')'; end if;
    end if;
    if coalesce(target,'') !~ '^[a-z][a-z0-9_]*$' then raise sqlstate 'TB400'; end if;
    if exists(select from information_schema.columns where table_schema='public'
              and table_name=target and column_name='mst') then
        if nullif(btrim(p->>'mst'),'') is null then raise sqlstate 'TB403'; end if;
        predicate := predicate||' and mst=$1';
    end if;
    open p_result for execute format('select %s from public.%I where %s',projection,target,predicate)
        using p->>'mst','%'||(p->>'query')||'%';
end $$;

create or replace procedure portal_v2.metadata_write_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    target text := p->>'table';
    meta public.k_metadata%rowtype;
    vals jsonb := (p->'data')-'primaryKeys';
    field text;
    keys text[];
    cols text[] := '{}';
    assignments text[] := '{}';
    predicates text[] := '{}';
    source text;
    affected bigint;
    scoped boolean;
begin
    select * into strict meta from public.k_metadata where table_name=target and status=1 limit 1;
    -- Partners are written only by the partner procedures, which lock the unit, check rights and keep history.
    if target in ('tblkhachhang_nhacungcap','tbldmkhachhang','tbldmnhacungcap') then raise sqlstate 'TB403'; end if;
    if target !~ '^[a-z][a-z0-9_]*$' or jsonb_typeof(vals) is distinct from 'object' then
        raise sqlstate 'TB400';
    end if;
    scoped := exists(select from information_schema.columns where table_schema='public'
                     and table_name=target and column_name='mst');
    if scoped then
        if nullif(btrim(p->>'mst'),'') is null then raise sqlstate 'TB403'; end if;
        vals := vals||jsonb_build_object('mst',p->>'mst');
    end if;
    if p ? 'id' then
        keys := array['id'];
        vals := vals||jsonb_build_object('id',p->'id');
    else
        keys := array(select jsonb_array_elements_text(meta.column_primarys::jsonb));
    end if;
    if scoped and not ('mst'=any(keys)) then keys := array_append(keys,'mst'); end if;
    for field in select jsonb_object_keys(vals) loop
        if field !~ '^[a-z][a-z0-9_]*$' or not (meta.columns::jsonb ? field
              or (field='id' and p ? 'id') or (field='mst' and scoped)) then raise sqlstate 'TB400'; end if;
        cols := array_append(cols,format('%I',field));
        if not (field=any(keys)) then assignments := array_append(assignments,format('%I=v.%I',field,field)); end if;
    end loop;
    if cardinality(cols)=0 then raise sqlstate 'TB400'; end if;
    source := format('jsonb_populate_record(null::public.%I,$1) v',target);
    if p->>'op'='insert' then
        execute format('insert into public.%I (%s) select %s from %s',target,
                array_to_string(cols,','),array_to_string(cols,','),source) using vals;
    else
        if cardinality(keys)=0 or (scoped and keys=array['mst']) then raise sqlstate 'TB400'; end if;
        foreach field in array keys loop
            if vals->>field is null or field !~ '^[a-z][a-z0-9_]*$' then raise sqlstate 'TB400'; end if;
            predicates := array_append(predicates,format('t.%I=v.%I',field,field));
        end loop;
        if p->>'op'='delete' then
            execute format('delete from public.%I t using %s where %s',target,source,
                           array_to_string(predicates,' and ')) using vals;
        elsif p->>'op'='update' and cardinality(assignments)>0 then
            execute format('update public.%I t set %s from %s where %s',target,
                           array_to_string(assignments,','),source,array_to_string(predicates,' and ')) using vals;
        else raise sqlstate 'TB400';
        end if;
    end if;
    get diagnostics affected = row_count;
    open p_result for select affected;
end $$;

revoke execute on procedure portal_v2.metadata_tables_v1(text,refcursor),
    portal_v2.metadata_read_v1(text,refcursor),
    portal_v2.metadata_write_v1(text,refcursor) from public;
commit;
