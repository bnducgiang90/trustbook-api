package org.klkt.klktaccouting.commerce;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import javax.sql.DataSource;

@Component
@ConditionalOnProperty(name="trustbook.service-mail",havingValue="true")
public class ServiceMail {
    private final JdbcTemplate db;
    private final JavaMailSender mail;
    private final String from,origin;
    public ServiceMail(DataSource source,JavaMailSender mail,@Value("${TRUSTBOOK_MAIL_FROM}") String from,
                       @Value("${KLKT_V2_WEB_ORIGIN}") String origin){
        this.db=new JdbcTemplate(source);this.mail=mail;this.from=from;this.origin=origin;
    }
    @Transactional
    @Scheduled(fixedDelayString="${trustbook.mail-poll-ms:5000}")
    public void deliver(){
        // G10: when the service became ready, the held "paid" mail is folded into the "ready" mail instead of sent twice.
        db.update("""
            update commerce.notice_mail q set sent_at=now() where q.sent_at is null and q.event_key like 'paid-%'
              and exists(select from commerce.notice r where r.workspace=q.workspace and r.event_key='ready-'||substr(q.event_key,6))
            """);
        var rows=db.queryForList("""
            select q.workspace,q.event_key,q.uid,n.title,n.order_id,u.email,o.transfer_code,
              exists(select from commerce.orders p where p.workspace=q.workspace and p.state='pending') as has_pending
            from commerce.notice_mail q join commerce.notice n using(workspace,event_key)
            join commerce.workspace w on w.id=q.workspace
            join commerce.membership m on m.workspace=q.workspace and m.user_id=q.uid and m.role in ('owner','billing')
            join public.k_users u on u.u_id=q.uid left join commerce.orders o on o.id=n.order_id
            where q.sent_at is null and q.next_attempt<=now() and (n.expected_end is null or w.ends=n.expected_end)
            order by q.next_attempt limit 10 for update of q skip locked
            """);
        for(var row:rows){
            var message=new SimpleMailMessage();
            message.setTo((String)row.get("email"));message.setFrom(from);message.setSubject("TrustBook · "+row.get("title"));
            String link=origin+"/#/portal/service?workspace="+row.get("workspace");
            if(row.get("order_id")!=null)link+="&order="+row.get("order_id");
            String merged=String.valueOf(row.get("event_key")).startsWith("ready-")?"Đã xác nhận đủ tiền cho đơn này.\n":"";
            message.setText(row.get("title")+"\n"+merged+(row.get("transfer_code")==null?"":row.get("transfer_code")+"\n")
                +(Boolean.TRUE.equals(row.get("has_pending"))?"Đang có đơn chờ. Kiểm tra đối soát trước khi chuyển thêm tiền.\n":"")+link);
            boolean sent;
            try {mail.send(message);sent=true;}catch(MailException error){sent=false;}
            db.update("""
                update commerce.notice_mail set attempts=attempts+1,sent_at=case when ? then now() end,
                next_attempt=now()+least(attempts+1,60)*interval '1 minute' where workspace=? and event_key=? and uid=?
                """,sent,row.get("workspace"),row.get("event_key"),row.get("uid"));
        }
    }
}
