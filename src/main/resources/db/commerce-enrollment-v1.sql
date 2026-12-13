begin;

create or replace procedure commerce.enrollment_history_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.unit_request set history=history||jsonb_build_object('at',now(),'actor',(p->>'actor')::text,'state',(p->>'state')::text,'note',(p->>'note')::text)
            where id=(p->>'id')::uuid;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.enrollment_seed_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select public.sp_seed_unit_catalog((p->>'mst'),(p->>'template'),(p->>'actor')) as added
            where exists(select from public.dm_template where code=(p->>'template') and state='published');
end $$;

create or replace procedure commerce.enrollment_owner_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select w.plan from commerce.workspace w join commerce.membership m on w.id=m.workspace
            where w.id=(p->>'wid')::uuid and m.user_id=(p->>'uid') and m.role='owner' and w.ends>now() for update of w;
end $$;

create or replace procedure commerce.enrollment_draft_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select version,name,mst,email,opened,mode,address from commerce.setup_draft where workspace=(p->>'wid')::uuid and applicant=(p->>'uid');
end $$;

create or replace procedure commerce.enrollment_save_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.setup_draft(workspace,applicant,version,name,mst,email,opened,mode,address) values((p->>'wid')::uuid,(p->>'uid'),(p->>'version')::int,(p->>'name'),(p->>'mst'),(p->>'email'),(p->>'opened'),(p->>'mode'),(p->>'address'))
            on conflict(workspace,applicant) do update set version=excluded.version,name=excluded.name,mst=excluded.mst,
              email=excluded.email,opened=excluded.opened,mode=excluded.mode,address=excluded.address;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.enrollment_apply_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    declare saved commerce.unit_request%rowtype;
    begin
        insert into commerce.unit_request(id,workspace,applicant,mst,name,mode,opened,email,address) values((p->>'id')::uuid,(p->>'wid')::uuid,(p->>'uid'),(p->>'mst'),(p->>'name'),(p->>'mode'),(p->>'opened')::date,(p->>'email'),(p->>'address'))
            on conflict(workspace,mst) do update set name=excluded.name,mode=excluded.mode,opened=excluded.opened,email=excluded.email,address=excluded.address,
                status='pending',applicant=excluded.applicant,evidence=null,reviewed_at=null,assignee=null,info_request=null,info_reply=null,
                decline_code=null where commerce.unit_request.status not in ('approved','awaiting_payment')
             returning * into saved;
        open p_result for select saved.id, saved.status where saved.id is not null;
    end;
end $$;

create or replace procedure commerce.enrollment_notice_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.notice(workspace,event_key,title) values((p->>'wid')::uuid,(p->>'key'),(p->>'title')) on conflict do nothing;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.enrollment_clear_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    delete from commerce.setup_draft where workspace=(p->>'wid')::uuid and applicant=(p->>'uid');
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.enrollment_recover_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.service_request set state='resolved',handler=(p->>'actor'),history=history||jsonb_build_object(
            'at',now(),'actor',(p->>'actor')::text,'state','resolved','note',(p->>'evidence')::text) where id=(p->>'id')::uuid and kind='retention' and state<>'resolved';
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.enrollment_cases_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select r.id,r.workspace,r.state,r.description,r.applicant,w.plan,w.ends>now() active,w.unit_limit
            from commerce.service_request r join commerce.workspace w on w.id=r.workspace
            join commerce.membership m on m.workspace=r.workspace and m.user_id=r.applicant and m.role='owner'
            where r.id in ((p->>'id')::uuid,(p->>'receivingCase')::uuid) and r.kind='handover' order by w.id,r.id for update of w,r;
end $$;

create or replace procedure commerce.enrollment_prior_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select target_case,mst from commerce.handover where source_case=(p->>'id')::uuid;
end $$;

create or replace procedure commerce.enrollment_unit_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select mode from commerce.unit where workspace=(p->>'origin')::uuid and mst=(p->>'mst') for update;
end $$;

create or replace procedure commerce.enrollment_usage_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select count(*) from commerce.unit where workspace=(p->>'target')::uuid;
end $$;

create or replace procedure commerce.enrollment_linked_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select exists(select from public.k_orgs k join public.k_users u on u.org_u_id=k.u_id
              join commerce.membership m on m.user_id=u.u_id where k.tax_code=(p->>'mst') and m.workspace=(p->>'origin')::uuid and u.u_id<>(p->>'owner'));
end $$;

create or replace procedure commerce.enrollment_transfer_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.invitation set expires=now() where mst=(p->>'mst') and accepted_at is null;
    update portal_v2.invoice_connection set revoked=true where mst=(p->>'mst');
    update portal_v2.report_share set revoked=true where mst=(p->>'mst');
    delete from portal_v2.unit_access where mst=(p->>'mst') and user_id<>(p->>'owner');
    delete from purchase.member where mst=(p->>'mst') and uid<>(p->>'owner');
    insert into portal_v2.unit_access(mst,user_id,role) values((p->>'mst'),(p->>'owner'),'manager') on conflict(mst,user_id) do update set role='manager';
    insert into purchase.member(uid,mst) select (p->>'owner'),mst from purchase.unit where mst=(p->>'mst') on conflict do nothing;
    update commerce.unit set workspace=(p->>'target')::uuid,structure=null,parent_mst=null where mst=(p->>'mst');
    insert into commerce.handover(source_case,target_case,mst,operator,evidence) values((p->>'id')::uuid,(p->>'receivingCase')::uuid,(p->>'mst'),(p->>'operator'),(p->>'evidence'));
    update commerce.service_request set state='resolved',handler=(p->>'operator'),history=history||jsonb_build_object(
              'at',now(),'actor',(p->>'operator')::text,'state','resolved','note',(p->>'evidence')::text) where id in ((p->>'id')::uuid,(p->>'receivingCase')::uuid);
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.enrollment_lock_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select * from commerce.unit_request where id=(p->>'id')::uuid for update;
end $$;

create or replace procedure commerce.enrollment_existing_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select 1 from public.k_orgs where replace(tax_code,'-','')=replace((p->>'mst'),'-','');
end $$;

create or replace procedure commerce.enrollment_register_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into public.k_orgs(tax_code,k_name,email,address) values((p->>'mst'),(p->>'name'),(p->>'email'),(p->>'address')) on conflict do nothing;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.enrollment_year_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into public.tbldmnamtaichinh(mst,namtc,ten_namtc,trang_thai) values((p->>'mst'),(p->>'year')::int,(p->>'label'),1);
    insert into portal_v2.unit_access(mst,user_id,role) values((p->>'mst'),(p->>'applicant'),'manager');
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.enrollment_profile_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into portal_v2.unit_profile(mst,mode) values((p->>'mst'),(p->>'mode'));
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.enrollment_decision_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.unit_request set status=(p->>'state'),reviewed_at=now(),evidence=(p->>'evidence'),decline_code=(p->>'declineCode') where id=(p->>'id')::uuid;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.enrollment_take_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.unit_request set status='in_review',assignee=(p->>'actor') where id=(p->>'id')::uuid and status='pending';
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.enrollment_info_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    declare saved commerce.unit_request%rowtype;
    begin
        update commerce.unit_request set status='need_info',info_request=(p->>'message'),info_reply=null,assignee=coalesce(assignee,(p->>'actor'))
            where id=(p->>'id')::uuid and status in ('pending','in_review') returning * into saved;
        open p_result for select saved.workspace, saved.name where saved.id is not null;
    end;
end $$;

create or replace procedure commerce.enrollment_access_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select 1 from commerce.unit_request r join commerce.membership m on m.workspace=r.workspace and m.user_id=(p->>'uid') and m.role='owner'
            where r.id=(p->>'id')::uuid and r.workspace=(p->>'wid')::uuid;
end $$;

create or replace procedure commerce.enrollment_reply_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    declare saved commerce.unit_request%rowtype;
    begin
        update commerce.unit_request set status='in_review',info_reply=(p->>'message') where id=(p->>'id')::uuid and status='need_info' returning * into saved;
        open p_result for select saved.assignee, saved.name, saved.mst where saved.id is not null;
    end;
end $$;

create or replace procedure commerce.enrollment_alert_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.staff_notice(role,kind,ref,title,link,user_id) values('legal','book-reply',(p->>'ref'),(p->>'title'),'/noi-bo?tab=books',(p->>'assignee'))
            on conflict(kind,ref) do update set title=excluded.title,user_id=excluded.user_id,created_at=now();
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.enrollment_files_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select count(*) from commerce.unit_request_file where request_id=(p->>'id')::uuid;
end $$;

create or replace procedure commerce.enrollment_attach_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.unit_request_file(request_id,file_id) values((p->>'id')::uuid,(p->>'file')::uuid);
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.enrollment_paid_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select r.id,r.open_now,r.workspace,o.transfer_code from commerce.unit_request r join commerce.orders o on o.id=r.order_id
            where r.order_id=(p->>'id')::uuid and r.status='awaiting_payment' and o.state='paid' and o.period_start is not null;
end $$;

create or replace procedure commerce.enrollment_trial_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select id,open_now,workspace,mst from commerce.unit_request where id=(p->>'id')::uuid and status='awaiting_payment';
end $$;

create or replace procedure commerce.enrollment_pending_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.unit_request set status='pending' where id=(p->>'id')::uuid and status='awaiting_payment';
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.enrollment_failure_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    update commerce.unit_request set open_note=(p->>'error') where id=(p->>'id')::uuid;
    open p_result for select found as changed;
end $$;

revoke execute on procedure commerce.enrollment_history_v1(text,refcursor),
    commerce.enrollment_seed_v1(text,refcursor),
    commerce.enrollment_owner_v1(text,refcursor),
    commerce.enrollment_draft_v1(text,refcursor),
    commerce.enrollment_save_v1(text,refcursor),
    commerce.enrollment_apply_v1(text,refcursor),
    commerce.enrollment_notice_v1(text,refcursor),
    commerce.enrollment_clear_v1(text,refcursor),
    commerce.enrollment_recover_v1(text,refcursor),
    commerce.enrollment_cases_v1(text,refcursor),
    commerce.enrollment_prior_v1(text,refcursor),
    commerce.enrollment_unit_v1(text,refcursor),
    commerce.enrollment_usage_v1(text,refcursor),
    commerce.enrollment_linked_v1(text,refcursor),
    commerce.enrollment_transfer_v1(text,refcursor),
    commerce.enrollment_lock_v1(text,refcursor),
    commerce.enrollment_existing_v1(text,refcursor),
    commerce.enrollment_register_v1(text,refcursor),
    commerce.enrollment_year_v1(text,refcursor),
    commerce.enrollment_profile_v1(text,refcursor),
    commerce.enrollment_decision_v1(text,refcursor),
    commerce.enrollment_take_v1(text,refcursor),
    commerce.enrollment_info_v1(text,refcursor),
    commerce.enrollment_access_v1(text,refcursor),
    commerce.enrollment_reply_v1(text,refcursor),
    commerce.enrollment_alert_v1(text,refcursor),
    commerce.enrollment_files_v1(text,refcursor),
    commerce.enrollment_attach_v1(text,refcursor),
    commerce.enrollment_paid_v1(text,refcursor),
    commerce.enrollment_trial_v1(text,refcursor),
    commerce.enrollment_pending_v1(text,refcursor),
    commerce.enrollment_failure_v1(text,refcursor) from public;
commit;
