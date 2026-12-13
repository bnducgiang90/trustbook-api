begin;

create or replace procedure commerce.opsmail_email_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select email from public.k_users where u_id=(p->>'uid') and coalesce(email,'')<>'';
end $$;

create or replace procedure commerce.opsmail_status_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select count(*) filter (where state='sent' and sent_at>now()-interval '24 hours') as sent,
                   count(*) filter (where state='queued') as queued,
                   count(*) filter (where state='failed' and created_at>now()-interval '7 days') as failed
            from commerce.mail_outbox;
end $$;

create or replace procedure commerce.opsmail_last_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select last_error,coalesce(sent_at,next_attempt,created_at) as at,template from commerce.mail_outbox
            where last_error is not null order by id desc limit 1;
end $$;

create or replace procedure commerce.opsmail_history_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select id,template,recipient,state,attempts,created_at,sent_at,last_error,event_key like '%:resend:%' as resend
            from commerce.mail_outbox where order_id=(p->>'order')::uuid order by id;
end $$;

create or replace procedure commerce.opsmail_originals_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select distinct on (recipient) event_key,recipient,data,priority,workspace from commerce.mail_outbox
            where order_id=(p->>'order')::uuid and template=(p->>'template') and event_key not like '%:resend:%' order by recipient,id desc;
end $$;

create or replace procedure commerce.opsmail_count_v1(in p_params text, inout p_result refcursor)
language plpgsql as $$
declare p jsonb := p_params::jsonb;
begin
    open p_result for select count(*) from commerce.mail_outbox where event_key like (p->>'pattern');
end $$;

revoke execute on procedure commerce.opsmail_email_v1(text,refcursor),
    commerce.opsmail_status_v1(text,refcursor),
    commerce.opsmail_last_v1(text,refcursor),
    commerce.opsmail_history_v1(text,refcursor),
    commerce.opsmail_originals_v1(text,refcursor),
    commerce.opsmail_count_v1(text,refcursor) from public;
commit;
