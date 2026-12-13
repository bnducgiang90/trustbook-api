begin;

create or replace procedure commerce.queue_cleanup_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    delete from commerce.rate_event where at<now()-interval '2 days';
    delete from portal_v2.login_failure where at<now()-interval '2 days';
    delete from portal_v2.action_code where expires<now()-interval '1 day';
    open p_result for select true as cleaned;
end $$;

create or replace procedure commerce.queue_quota_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    declare
        sent bigint;
        maximum integer := (p->>'limit')::integer;
        today text := to_char(now() at time zone 'Asia/Ho_Chi_Minh','YYYY-MM-DD');
    begin
        select count(*) into sent from commerce.mail_outbox where state='sent' and sent_at>now()-interval '24 hours';
        if sent*100 >= maximum::bigint*80 then
            perform pg_advisory_xact_lock(hashtext('mail.quota:'||today));
            insert into commerce.ops_log(actor,action,ref,detail)
            select 'system','mail.quota',today,jsonb_build_object('sent',sent,'limit',maximum)
            where not exists(select from commerce.ops_log where action='mail.quota' and ref=today);
        end if;
        open p_result for select case when sent*100 >= maximum::bigint*95 then 3 else 32767 end as cap;
    end;
end $$;

create or replace procedure commerce.queue_next_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for
    select q.id,q.event_key,q.template,q.recipient,q.data,q.attempts,q.created_at,
           exists(select from commerce.mail_bounce where email=q.recipient) as bounced
    from commerce.mail_outbox q
    where q.state='queued' and q.next_attempt<=now() and q.priority between (p->>'min')::int and (p->>'max')::int
    order by q.priority,q.next_attempt,q.id limit 1 for update of q skip locked;
end $$;

create or replace procedure commerce.queue_finish_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    declare
        item bigint := (p->>'id')::bigint;
        reason text := p->>'reason';
        outcome text := p->>'outcome';
    begin
        case outcome
        when 'blocked' then
            update commerce.mail_outbox set state='skipped',last_error='not in trustbook.mail.allow',data=data-'code' where id=item;
        when 'bounced' then
            update commerce.mail_outbox set state='skipped',last_error='bounced earlier' where id=item;
        when 'obsolete' then
            update commerce.mail_outbox set state='skipped',data=data-'code' where id=item;
        when 'render' then
            update commerce.mail_outbox set state='failed',last_error=reason where id=item;
        when 'sent' then
            update commerce.mail_outbox set state='sent',sent_at=now(),attempts=attempts+1,
                message_id=p->>'messageId',last_error=null,data=data-'code' where id=item;
        when 'reject','permanent' then
            if outcome='reject' then
                insert into commerce.mail_bounce(email,reason)
                select recipient,reason from commerce.mail_outbox where id=item
                on conflict(email) do update set reason=excluded.reason,at=now();
            end if;
            update commerce.mail_outbox set state='failed',attempts=attempts+1,last_error=reason,data=data-'code' where id=item;
        when 'retry' then
            update commerce.mail_outbox set attempts=attempts+1,last_error=reason,
                next_attempt=now()+((case attempts when 0 then 1 when 1 then 5 when 2 then 15 else 60 end)*interval '1 minute'),
                state=case when created_at<now()-interval '24 hours' then 'failed' else 'queued' end,
                data=case when created_at<now()-interval '24 hours' then data-'code' else data end
            where id=item;
        else raise exception 'Invalid mail outcome';
        end case;
        open p_result for select found as changed;
    end;
end $$;

revoke execute on procedure commerce.queue_cleanup_v1(text,refcursor),
    commerce.queue_quota_v1(text,refcursor),
    commerce.queue_next_v1(text,refcursor),
    commerce.queue_finish_v1(text,refcursor) from public;
commit;
