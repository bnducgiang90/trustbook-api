begin;

create or replace procedure commerce.book_manager_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select 1 as allowed from commerce.unit u
        join portal_v2.unit_access a on a.mst=u.mst and a.role='manager'
        where u.workspace=(p->>'wid')::uuid and u.mst=p->>'mst' and a.user_id=p->>'uid';
end $$;

create or replace procedure commerce.book_export_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    declare
        relation text := p->>'relation';
        batch_size constant integer := 500;
        after_row tid := coalesce((p->>'after')::tid,'(0,0)'::tid);
    begin
        if relation='purchase.payment' then
            open p_result for select pay.ctid::text as position,row_to_json(pay)::text as line from purchase.payment pay
                join purchase.receipt r on r.id=pay.receipt where r.mst=p->>'mst'
                and pay.ctid>after_row order by pay.ctid limit batch_size;
        elsif relation='portal_v2.work_item' then
            open p_result for select t.ctid::text as position,row_to_json(t)::text as line from portal_v2.work_item t
                where mst=p->>'mst' and category in ('reports','vouchers','reconciliations','schedules')
                and t.ctid>after_row order by t.ctid limit batch_size;
        elsif relation in ('commerce.unit',
                'commerce.cash_entry',
                'commerce.household_due',
                'public.tbldmtaikhoan',
                'public.tbldmtaikhoan_chitiet',
                'public.tbldmkhachhang',
                'public.tbldmvattu_hanghoa',
                'public.tblchungtu_hdr',
                'public.tblchungtu_dtl_hachtoan',
                'public.tblchungtu_dtl_nhapvattu',
                'public.tblchungtu_dtl_hoadon',
                'public.tblchungtu_dtl_hoadon_banra',
                'public.tblgiaodich_taikhoan',
                'public.tblgiaodich_vattu',
                'public.tblchungtu_dtl_xuatvattu',
                'public.tbldmtaisan',
                'public.tbldmchiphi_tratruoc',
                'public.tblchungtu_dtl_tangtaisan',
                'public.tblchungtu_dtl_giamtaisan',
                'public.tblchungtu_dtl_khaohao',
                'public.tbldmnhacungcap',
                'public.tblkhachhang_nhacungcap',
                'portal_v2.partner_alias',
                'portal_v2.partner_merge',
                'portal_v2.voucher_review',
                'portal_v2.invoice_inbox',
                'purchase.receipt',
                'public.tbldmcanbo_141',
                'portal_v2.partner_bank_account') then
            open p_result for execute format(
                'select t.ctid::text as position,row_to_json(t)::text as line from %I.%I t where mst=$1 and t.ctid>$3 order by t.ctid limit $2',
                split_part(relation,'.',1),split_part(relation,'.',2))
                using p->>'mst',batch_size,after_row;
        else raise sqlstate 'TB400';
        end if;
    end;
end $$;

create or replace procedure commerce.book_manage_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for
    select u.name,u.mode,u.opened from commerce.unit u join commerce.workspace w on w.id=u.workspace
        join portal_v2.unit_access a on a.mst=u.mst join public.tbldmnamtaichinh y on y.mst=u.mst
        where w.id=(p->>'wid')::uuid and u.mst=p->>'mst' and a.user_id=p->>'uid' and a.role='manager'
            and w.ends>now() and y.namtc=(p->>'year')::int and y.trang_thai=1 for share of w,u,a,y;
end $$;

create or replace procedure commerce.book_target_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select u.u_id from public.k_users u join portal_v2.unit_access a on a.user_id=u.u_id
        where lower(u.email)=p->>'email' and a.mst=p->>'mst' for share of a;
end $$;

create or replace procedure commerce.book_assign_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into purchase.unit(mst,name) values(p->>'mst',p->>'name') on conflict do nothing;
    insert into purchase.period(mst,month) values(p->>'mst',(p->>'month')::date) on conflict do nothing;
    insert into purchase.member(uid,mst,reviewer) values(p->>'target',p->>'mst',(p->>'reviewer')::boolean)
        on conflict(uid,mst) do update set reviewer=excluded.reviewer;
    open p_result for select true as assigned;
end $$;

create or replace procedure commerce.book_period_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    if p->>'mode'='household' then
        insert into commerce.cash_period(mst,month,locked) values(p->>'mst',(p->>'month')::date,(p->>'locked')::boolean)
            on conflict(mst,month) do update set locked=excluded.locked;
    else
        update purchase.period set is_open=not (p->>'locked')::boolean where mst=p->>'mst' and month=(p->>'month')::date;
    end if;
    open p_result for select found as changed;
end $$;

create or replace procedure commerce.book_access_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    if (p->>'write')::boolean then
        open p_result for select u.opened,w.ends,a.role from commerce.unit u join commerce.workspace w on w.id=u.workspace
        join portal_v2.unit_access a on a.mst=u.mst and a.user_id=p->>'uid'
        where u.mst=p->>'mst' and u.mode='household' for share of w,u,a;
    else
        open p_result for select u.opened,w.ends,a.role from commerce.unit u join commerce.workspace w on w.id=u.workspace
        join portal_v2.unit_access a on a.mst=u.mst and a.user_id=p->>'uid'
        where u.mst=p->>'mst' and u.mode='household';
    end if;
end $$;

create or replace procedure commerce.book_list_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select id,day,direction,amount,memo,created_at,actor from commerce.cash_entry
        where mst=p->>'mst' and day>=(p->>'start')::date and day<(p->>'end')::date order by day desc,created_at desc;
end $$;

create or replace procedure commerce.book_dues_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select d.id,d.day,d.direction,d.partner,d.amount,d.amount-coalesce(sum(c.amount),0) remaining
        from commerce.household_due d left join commerce.cash_entry c on c.mst=d.mst and c.due_id=d.id and c.day<(p->>'end')::date
        where d.mst=p->>'mst' and d.day<(p->>'end')::date group by d.mst,d.id order by d.day,d.partner;
end $$;

create or replace procedure commerce.book_lock_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    perform 1 from public.tbldmnamtaichinh where mst=p->>'mst' and namtc=(p->>'year')::int and trang_thai=1 for share;
    if not found then
        open p_result for select false as locked where false;
        return;
    end if;
    insert into commerce.cash_period(mst,month) values(p->>'mst',(p->>'month')::date) on conflict do nothing;
    open p_result for select locked from commerce.cash_period where mst=p->>'mst' and month=(p->>'month')::date for share;
end $$;

create or replace procedure commerce.book_remaining_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    perform 1 from commerce.household_due where mst=p->>'mst' and id=(p->>'dueId')::uuid for update;
    open p_result for select day,direction,amount-(select coalesce(sum(amount),0) from commerce.cash_entry
            where mst=p->>'mst' and due_id=(p->>'dueId')::uuid and id<>(p->>'id')::uuid) as remaining
        from commerce.household_due where mst=p->>'mst' and id=(p->>'dueId')::uuid;
end $$;

create or replace procedure commerce.book_entry_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.cash_entry(mst,id,day,direction,amount,memo,actor,due_id)
        values(p->>'mst',(p->>'id')::uuid,(p->>'day')::date,p->>'direction',(p->>'amount')::bigint,p->>'memo',p->>'uid',(p->>'dueId')::uuid)
        on conflict do nothing;
    open p_result for select exists(select from commerce.cash_entry
        where mst=p->>'mst' and id=(p->>'id')::uuid and day=(p->>'day')::date and direction=p->>'direction'
        and amount=(p->>'amount')::bigint and memo=p->>'memo' and actor=p->>'uid' and due_id is not distinct from (p->>'dueId')::uuid) as accepted;
end $$;

create or replace procedure commerce.book_due_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    insert into commerce.household_due(mst,id,day,direction,amount,partner,actor)
        values(p->>'mst',(p->>'id')::uuid,(p->>'day')::date,p->>'direction',(p->>'amount')::bigint,p->>'partner',p->>'uid')
        on conflict do nothing;
    open p_result for select exists(select from commerce.household_due
        where mst=p->>'mst' and id=(p->>'id')::uuid and day=(p->>'day')::date and direction=p->>'direction'
        and amount=(p->>'amount')::bigint and partner=p->>'partner' and actor=p->>'uid') as accepted;
end $$;

revoke execute on procedure commerce.book_manager_v1(text,refcursor),
    commerce.book_export_v1(text,refcursor),
    commerce.book_manage_v1(text,refcursor),
    commerce.book_target_v1(text,refcursor),
    commerce.book_assign_v1(text,refcursor),
    commerce.book_period_v1(text,refcursor),
    commerce.book_access_v1(text,refcursor),
    commerce.book_list_v1(text,refcursor),
    commerce.book_dues_v1(text,refcursor),
    commerce.book_lock_v1(text,refcursor),
    commerce.book_remaining_v1(text,refcursor),
    commerce.book_entry_v1(text,refcursor),
    commerce.book_due_v1(text,refcursor) from public;
commit;
