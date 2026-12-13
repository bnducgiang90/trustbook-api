begin;

create or replace procedure commerce.approval_active_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select b.id,b.bin,b.bank_name,b.account_no,b.holder,b.state,b.note,b.proposed_by,b.decided_by,b.decided_at,b.decision_note,b.created_at,
               coalesce(p.name,b.proposed_by) as proposed_name,coalesce(d.name,b.decided_by) as decided_name
        from commerce.bank_account b left join commerce.staff p on p.user_id=b.proposed_by left join commerce.staff d on d.user_id=b.decided_by where b.state='active';
end $$;

create or replace procedure commerce.approval_pending_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select b.id,b.bin,b.bank_name,b.account_no,b.holder,b.state,b.note,b.proposed_by,b.decided_by,b.decided_at,b.decision_note,b.created_at,
               coalesce(p.name,b.proposed_by) as proposed_name,coalesce(d.name,b.decided_by) as decided_name
        from commerce.bank_account b left join commerce.staff p on p.user_id=b.proposed_by left join commerce.staff d on d.user_id=b.decided_by where b.state='proposed';
end $$;

create or replace procedure commerce.approval_banks_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select b.id,b.bin,b.bank_name,b.account_no,b.holder,b.state,b.note,b.proposed_by,b.decided_by,b.decided_at,b.decision_note,b.created_at,
               coalesce(p.name,b.proposed_by) as proposed_name,coalesce(d.name,b.decided_by) as decided_name
        from commerce.bank_account b left join commerce.staff p on p.user_id=b.proposed_by left join commerce.staff d on d.user_id=b.decided_by order by b.created_at desc limit 30;
end $$;

create or replace procedure commerce.approval_published_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select version,content,decided_at from commerce.plan_copy where state='published';
end $$;

create or replace procedure commerce.approval_current_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select p.version,p.content,p.note,p.proposed_by,p.decided_by,p.decided_at,d.name as decided_name
            from commerce.plan_copy p left join commerce.staff d on d.user_id=p.decided_by where p.state='published';
end $$;

create or replace procedure commerce.approval_proposed_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select p.version,p.content,p.note,p.proposed_by,p.created_at,o.name as proposed_name
            from commerce.plan_copy p left join commerce.staff o on o.user_id=p.proposed_by where p.state='proposed';
end $$;

create or replace procedure commerce.approval_versions_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select p.version,p.state,p.note,p.decision_note,p.proposed_by,p.decided_by,p.created_at,p.decided_at,o.name as proposed_name,d.name as decided_name
            from commerce.plan_copy p left join commerce.staff o on o.user_id=p.proposed_by left join commerce.staff d on d.user_id=p.decided_by
            order by p.version desc limit 20;
end $$;

create or replace procedure commerce.approval_lockbank_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    perform pg_advisory_xact_lock(hashtext('commerce.bank_account'));
    perform id from commerce.bank_account where state in ('active','proposed') for update;
    open p_result for select proposed_by,state from commerce.bank_account
        where case when p ? 'id' then id=(p->>'id')::uuid else state='proposed' end;
end $$;

create or replace procedure commerce.approval_lockplan_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    perform pg_advisory_xact_lock(hashtext('commerce.plan_copy'));
    perform version from commerce.plan_copy where state in ('published','proposed') for update;
    open p_result for select proposed_by,state from commerce.plan_copy
        where case when p ? 'version' then version=(p->>'version')::int else state='proposed' end;
end $$;

create or replace procedure commerce.approval_newbank_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.bank_account(id,bin,bank_name,account_no,holder,note,proposed_by)
        values((p->>'id')::uuid,p->>'bin',p->>'bank',p->>'account',p->>'holder',p->>'note',p->>'uid');
    open p_result for select p->>'id' as id,'proposed'::text as state;
end $$;

create or replace procedure commerce.approval_newplan_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    declare next_version int;
    begin
        select coalesce(max(version),0)+1 into next_version from commerce.plan_copy;
        insert into commerce.plan_copy(version,content,note,proposed_by)
            values(next_version,p->'content',p->>'note',p->>'uid');
        open p_result for select next_version as version,'proposed'::text as state;
    end;
end $$;

create or replace procedure commerce.approval_decidebank_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    if (p->>'approve')::boolean then
        update commerce.bank_account set state='retired' where state='active';
    end if;
    update commerce.bank_account set state=case when (p->>'approve')::boolean then 'active' else 'rejected' end,
        decided_by=p->>'uid',decided_at=now(),decision_note=p->>'note' where id=(p->>'id')::uuid;
    open p_result for select id,state from commerce.bank_account where id=(p->>'id')::uuid;
end $$;

create or replace procedure commerce.approval_decideplan_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    if (p->>'approve')::boolean then
        update commerce.plan_copy set state='superseded' where state='published';
    end if;
    update commerce.plan_copy set state=case when (p->>'approve')::boolean then 'published' else 'rejected' end,
        decided_by=case when (p->>'own')::boolean then null else p->>'uid' end,decided_at=now(),
        decision_note=case when (p->>'own')::boolean then 'Người đề xuất đã rút.' else p->>'note' end
        where version=(p->>'version')::int;
    open p_result for select version,state from commerce.plan_copy where version=(p->>'version')::int;
end $$;

revoke execute on procedure commerce.approval_active_v1(text,refcursor),
    commerce.approval_pending_v1(text,refcursor),
    commerce.approval_banks_v1(text,refcursor),
    commerce.approval_published_v1(text,refcursor),
    commerce.approval_current_v1(text,refcursor),
    commerce.approval_proposed_v1(text,refcursor),
    commerce.approval_versions_v1(text,refcursor),
    commerce.approval_lockbank_v1(text,refcursor),
    commerce.approval_lockplan_v1(text,refcursor),
    commerce.approval_newbank_v1(text,refcursor),
    commerce.approval_newplan_v1(text,refcursor),
    commerce.approval_decidebank_v1(text,refcursor),
    commerce.approval_decideplan_v1(text,refcursor) from public;
commit;
