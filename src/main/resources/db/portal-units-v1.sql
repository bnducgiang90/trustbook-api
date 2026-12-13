-- C153/C155/C157/C161. Unit creation and role changes run in the service transaction.
begin;
create or replace procedure portal_v2.unit_create_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    new_mst text := p->>'newMst';
    fiscal_year int := (p->>'year')::integer;
begin
    perform 1 from portal_v2.unit_access a where a.mst=p->>'mst' and a.user_id=p->>'uid'
        and a.role='manager' and a.may_create_unit for share;
    if not found then
        open p_result for select false as created;
        return;
    end if;
    -- Serialize concurrent creation attempts even on legacy schemas without a unique tax_code index.
    perform pg_advisory_xact_lock(hashtextextended(new_mst,0));
    insert into public.k_orgs(tax_code,k_name,email)
        select new_mst,p->>'name',p->>'email' where not exists(select from public.k_orgs where tax_code=new_mst)
        on conflict do nothing;
    if not found then
        open p_result for select false as created;
        return;
    end if;
    insert into portal_v2.unit_access(mst,user_id,role) values(new_mst,p->>'uid','manager');
    insert into public.tbldmnamtaichinh(mst,namtc,ten_namtc,trang_thai)
        values(new_mst,fiscal_year,'Năm '||fiscal_year,1);
    insert into portal_v2.unit_profile(mst,mode) values(new_mst,'sme') on conflict(mst) do nothing;
    if exists(select from public.dm_template where code='TT99-2026' and state='published') then
        perform public.sp_seed_unit_catalog(new_mst,'TT99-2026','portal-create');
    end if;
    open p_result for select true as created;
end $$;

create or replace procedure portal_v2.unit_profile_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into portal_v2.unit_profile(mst,mode)
    select a.mst,p->>'mode' from portal_v2.unit_access a
    where a.mst=p->>'mst' and a.user_id=p->>'uid' and a.role='manager'
      and not exists(select from commerce.unit c where c.mst=a.mst and c.mode<>p->>'mode')
    on conflict(mst) do update set mode=excluded.mode;
    if found then open p_result for select true as updated;
    else open p_result for select false as updated;
    end if;
end $$;

create or replace procedure portal_v2.unit_role_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p jsonb := p_params::jsonb;
    v_mst text := p->>'mst';
    v_uid text := p->>'uid';
    v_target text;
    v_email text;
    v_actor text;
    v_home boolean;
    v_old text;
    v_new text := p->>'role';
    v_event text;
    v_template text;
    v_data jsonb;
    v_from text;
begin
    select u.u_id,lower(btrim(u.email)),exists(select from public.k_orgs k where k.u_id=u.org_u_id and k.tax_code=v_mst)
        into v_target,v_email,v_home from public.k_users u where u.username=p->>'username';
    if not found then open p_result for select 'unknown' as error; return; end if;
    if v_target=v_uid then open p_result for select 'self' as error; return; end if;
    perform pg_advisory_xact_lock(hashtextextended(v_mst,1));
    perform 1 from portal_v2.unit_access where mst=v_mst and user_id=v_uid and role='manager' for share;
    if not found then open p_result for select 'manager' as error; return; end if;
    if v_new is distinct from 'manager' and exists(
        select from commerce.unit c join commerce.membership m on m.workspace=c.workspace and m.role='owner'
        where c.mst=v_mst and m.user_id=v_target
    ) then open p_result for select 'owner' as error; return; end if;

    select role into v_old from portal_v2.unit_access where mst=v_mst and user_id=v_target for update;
    if v_old is null and v_home then v_old := 'accountant'; end if;
    if v_new is null then
        if p->>'rawUsername' <> p->>'username' then open p_result for select 'forbidden' as error; return; end if;
        delete from portal_v2.unit_access where mst=v_mst and user_id=v_target;
        if not found then open p_result for select 'forbidden' as error; return; end if;
        if not v_home then
            delete from purchase.member where mst=v_mst and uid=v_target;
            delete from portal_v2.voucher_signer where mst=v_mst and uid=v_target;
        end if;
        v_event := 'revoke';
    else
        insert into portal_v2.unit_access(mst,user_id,role) values(v_mst,v_target,v_new)
            on conflict(mst,user_id) do update set role=excluded.role;
        if v_new is distinct from v_old then
            v_event := case when v_old is null then 'grant' else 'change' end;
        end if;
    end if;
    if v_event is not null then
        insert into portal_v2.access_log(mst,actor,target,action,old_role,new_role)
            values(v_mst,v_uid,v_target,v_event,v_old,v_new);
        if nullif(v_email,'') is not null then
            select coalesce(nullif(fullname,''),email,username) into v_actor from public.k_users where u_id=v_uid;
            v_data := jsonb_build_object('mst',v_mst,'actor',coalesce(v_actor,'Quản trị đơn vị'),
                'at',to_char(clock_timestamp() at time zone 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"'));
            if v_event='grant' then
                v_template := 'E20';
                v_data := v_data || jsonb_build_object('role',v_new);
            else
                v_template := 'E21';
                v_from := case v_old when 'manager' then 'quản trị đơn vị' when 'accountant' then 'kế toán' else 'chưa có quyền' end;
                v_data := v_data || jsonb_build_object('hasAccess',v_new is not null or v_home,
                    'change',case when v_new is null then 'Thu hồi quyền '||v_from
                        else 'Đổi từ '||v_from||' sang '||case v_new when 'manager' then 'quản trị đơn vị' else 'kế toán' end end);
            end if;
            insert into commerce.mail_outbox(event_key,template,recipient,data,priority)
            select v_template||':'||v_mst||':'||v_target||':'||gen_random_uuid(),v_template,v_email,v_data,3
            where not exists(select from commerce.mail_bounce where email=v_email)
            on conflict(event_key) do nothing;
        end if;
    end if;
    open p_result for select true as applied;
end $$;
revoke execute on procedure portal_v2.unit_create_v1(text,refcursor), portal_v2.unit_profile_v1(text,refcursor),
    portal_v2.unit_role_v1(text,refcursor) from public;
commit;
