-- BE-02c. Input and response contracts in docs/be-compatibility.md.
begin;
create or replace procedure portal_v2.units_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare
    p_input jsonb := p_params::jsonb;
    v_export_days integer := greatest(0, coalesce((p_input->>'exportDays')::integer, 30));
begin
    open p_result for
    select k.tax_code as mst,k.k_name as name,coalesce(a.role,'accountant') as role,coalesce(a.may_create_unit,false) as create_unit,
      (select string_agg(y.namtc::text,',' order by y.namtc desc) from public.tbldmnamtaichinh y where y.mst=k.tax_code) as years, coalesce(c.mode,p.mode) mode,
      exists(select from portal_v2.unit_access m where m.mst=k.tax_code and m.role='manager') as has_manager,
      -- Vouchers of the unit go through preparer and reviewer once the unit is in the workflow.
      exists(select from commerce.unit w where w.mst=k.tax_code) or exists(select from purchase.unit w where w.mst=k.tax_code) as uses_review,
      case when b.archived then 'archived' when b.expired then 'expired'
           when b.read_only then 'read_only' else 'active' end as book_status,
      not b.archived as can_enter, b.expired, b.archived, b.read_only,
      case when b.archived then 'Đã hết thời gian truy cập sổ.'
           when b.expired then 'Gói đã hết hạn. Chỉ xem và xuất dữ liệu trong thời hạn lưu sổ.'
           when b.read_only then 'Đơn vị đang ở chế độ chỉ đọc vì vượt hạn mức của gói hiện tại.' end as book_reason
    from public.k_orgs k left join portal_v2.unit_profile p on p.mst=k.tax_code left join commerce.unit c on c.mst=k.tax_code
    left join commerce.workspace w on w.id = c.workspace
    cross join lateral (
        select coalesce(w.ends <= now(), false) as expired,
               coalesce(w.ends + v_export_days * interval '1 day' <= now(), false) as archived,
               coalesce(c.read_only, false) as read_only
    ) b
    left join portal_v2.unit_access a on a.mst=k.tax_code and a.user_id=p_input->>'uid'
    where (k.tax_code=p_input->>'home' or a.user_id is not null) and k.tax_code not like 'TBUSR-%'
    order by k.k_name,k.tax_code;
end $$;

create or replace procedure portal_v2.people_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p_input jsonb := p_params::jsonb;
begin
    open p_result for
    with scope(mst,uid) as (values(p_input->>'mst',p_input->>'uid'))
    select u.username,u.fullname,u.email,coalesce(a.role,'accountant') as role,
      coalesce(k.tax_code=s.mst,false) as home,
      -- Spec P7: managers cannot change their own access or that of the subscription owner.
      u.u_id=s.uid as self,
      exists(select from commerce.unit c join commerce.membership o on o.workspace=c.workspace and o.role='owner'
        where c.mst=s.mst and o.user_id=u.u_id) as owner,
      -- Voucher workflow: null when not assigned, false for a preparer, true for a reviewer who posts.
      m.reviewer as reviewer,
      exists(select from portal_v2.voucher_signer g where g.mst=s.mst and g.uid=u.u_id) as signer
    from scope s cross join public.k_users u left join public.k_orgs k on k.u_id=u.org_u_id
    left join portal_v2.unit_access a on a.user_id=u.u_id and a.mst=s.mst
    left join purchase.member m on m.mst=s.mst and m.uid=u.u_id
    where (k.tax_code=s.mst or a.user_id is not null)
    and (u.u_id=s.uid or exists(select 1 from portal_v2.unit_access x where x.mst=s.mst and x.user_id=s.uid and x.role='manager'))
    order by u.username;
end $$;

create or replace procedure portal_v2.periods_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p_input jsonb := p_params::jsonb;
begin
    open p_result for
    with scope(mst,uid,year) as (values(p_input->>'mst',p_input->>'uid',(p_input->>'year')::int))
    select to_char(p.month,'YYYY-MM') as month,p.is_open from scope s join purchase.period p on p.mst=s.mst
    where extract(year from p.month)=s.year order by p.month;
end $$;

create or replace procedure portal_v2.invoice_draft_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p_input jsonb := p_params::jsonb;
begin
    open p_result for
    with s(mst,uid,seller,series,form,number,id) as (values(p_input->>'mst',p_input->>'uid',p_input->>'seller',p_input->>'series',p_input->>'form',p_input->>'number',(p_input->>'id')::uuid)),
    invoice as (select i.*,s.uid,s.id from s join portal_v2.invoice_inbox i using(mst,seller,series,form,number)),
    created as (insert into portal_v2.work_item(mst,owner_id,category,item_id,title,work_date,details)
      select mst,uid,'vouchers',id,'Hóa đơn '||series||' · '||number,invoice_date,
        jsonb_build_object('kind',case when seller=mst then 'Bán hàng thu tiền sau' else 'Chứng từ ghi sổ' end,
          'partner',partner,'invoice',jsonb_build_object('series',series,'number',number,'seller',seller,'buyer',buyer,'currency',currency,'gross',gross::text,'form',form,'lines',lines),
          case when seller=mst then 'invoiceOut' else 'invoiceIn' end,jsonb_build_array(jsonb_build_object(
            'kyHieu',series,'mauHoaDon',form,'soHoaDon',number,'ngayHoaDon',to_char(invoice_date,'DD/MM/YYYY'),
            'maSoThue',case when seller=mst then buyer else seller end,'nguoiMuaBan',partner,
            'tienHang',replace(trim_scale(net)::text,'.',','),'tienThue',replace(trim_scale(tax)::text,'.',','),'tongTien',replace(trim_scale(gross)::text,'.',','))),
          'entries',jsonb_build_array(jsonb_build_object('debit','','credit','','amount',case when currency='VND' then gross::text else '' end,'memo','')))
      from invoice on conflict do nothing)
    select id::text from invoice;
end $$;

create or replace procedure portal_v2.share_create_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p_input jsonb := p_params::jsonb;
begin
    open p_result for
    with created as (
    with input(mst,owner,id,report,expiry,email) as (values(p_input->>'mst',p_input->>'uid',(p_input->>'id')::uuid,(p_input->>'reportId')::uuid,(p_input->>'validUntil')::date,p_input->>'email')),
    recipient as (select u.u_id from input i join public.k_users u on lower(u.email)=i.email
       where exists(select 1 from portal_v2.unit_access a where a.user_id=u.u_id and a.mst=i.mst)
       or exists(select 1 from public.k_orgs k where k.u_id=u.org_u_id and k.tax_code=i.mst))
    insert into portal_v2.report_share(id,mst,owner_id,report_id,title,details,valid_until,recipient_id)
    select i.id,w.mst,w.owner_id,w.item_id,w.title,w.details,i.expiry,(select u_id from recipient)
    from portal_v2.work_item w join input i on w.mst=i.mst and w.owner_id=i.owner and w.item_id=i.report
    where w.category='reports' and ((i.email<>'' and (select count(*) from recipient)=1) or
      (i.email='' and not exists(select 1 from commerce.unit u join commerce.workspace ws on ws.id=u.workspace
         where u.mst=i.mst and ws.plan='Partner')))
    returning id::text,title,valid_until::text
    ) select * from created;
end $$;

create or replace procedure portal_v2.share_list_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p_input jsonb := p_params::jsonb;
begin
    open p_result for
    select id::text,title,valid_until::text from portal_v2.report_share
    where mst=p_input->>'mst' and owner_id=p_input->>'uid' and not revoked order by created_at desc;
end $$;

create or replace procedure portal_v2.share_read_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p_input jsonb := p_params::jsonb;
begin
    open p_result for
    select title,details::text as payload,valid_until::text from portal_v2.report_share
    where mst=p_input->>'mst' and id=(p_input->>'id')::uuid and not revoked and valid_until>=current_date
      and (recipient_id is null or (p_input->>'uid') in (recipient_id,owner_id));
end $$;

create or replace procedure portal_v2.share_revoke_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p_input jsonb := p_params::jsonb;
begin
    open p_result for
    with removed as (
        delete from portal_v2.report_share where mst=p_input->>'mst' and owner_id=p_input->>'uid'
          and id=(p_input->>'id')::uuid returning id
    ) select id from removed;
end $$;

revoke execute on procedure portal_v2.units_v1(text,refcursor),
    portal_v2.people_v1(text,refcursor),
    portal_v2.periods_v1(text,refcursor),
    portal_v2.invoice_draft_v1(text,refcursor),
    portal_v2.share_create_v1(text,refcursor),
    portal_v2.share_list_v1(text,refcursor),
    portal_v2.share_read_v1(text,refcursor),
    portal_v2.share_revoke_v1(text,refcursor) from public;
commit;
