package org.klkt.klktaccouting.commerce;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import javax.sql.DataSource;
import java.util.UUID;

@Component
@EnableScheduling
public class Provisioning {
    private static final Logger LOG=LoggerFactory.getLogger(Provisioning.class);
    private final JdbcTemplate db;
    private final CommerceService commerce;
    private final BookEnrollment books;
    private final int exportDays;
    public Provisioning(DataSource source,CommerceService commerce,BookEnrollment books,@Value("${TRUSTBOOK_EXPORT_DAYS:30}") int exportDays){
        this.db=new JdbcTemplate(source);this.commerce=commerce;this.books=books;this.exportDays=exportDays;
    }
    @Scheduled(fixedDelayString="${trustbook.provisioning-delay-ms:30000}",initialDelayString="${trustbook.provisioning-initial-ms:30000}")
    public void retry(){
        db.update("""
            with due as (select w.*,ceil(extract(epoch from (ends-now()))/86400)::int as days from commerce.workspace w where ends is not null)
            insert into commerce.notice(workspace,event_key,title,expected_end,order_id)
            select id,'renew-'||extract(epoch from ends)||'-'||days,
                case when days>0 then 'Gói còn '||days||' ngày. Kiểm tra đơn gia hạn.'
                     when days=0 then 'Gói đã đến hạn. Kiểm tra quyền ghi sổ và gia hạn.'
                     else 'Gói đã hết hạn '||abs(days)||' ngày. Kiểm tra quyền xuất dữ liệu và gia hạn.' end, ends,
                (select o.id from commerce.orders o where o.workspace=due.id and o.state='pending' and o.expires>now() order by o.accepted_at desc limit 1)
            from due where days in (15,7,1,-7,?,?) or (days=0 and ends<=now())
            on conflict do nothing
            """,-Math.max(0,exportDays-7),-exportDays);
        // R2.3: orders past their deadline expire (E07); orders with a transfer report never do, and neither do
        // orders that already received part of the money: the buyer pays the rest or operations refunds it.
        db.update("""
            with gone as (update commerce.orders set state='expired' where state='pending' and allocated=0 and expires<=now() returning id,workspace)
            insert into commerce.notice(workspace,event_key,title,order_id) select workspace,'expired-'||id,'Đơn đã hết hạn thanh toán',id from gone
            on conflict do nothing
            """);
        // E06: one reminder when less than 12 hours are left, nothing was received and no transfer was reported.
        db.update("""
            insert into commerce.notice(workspace,event_key,title,order_id)
            select workspace,'reminder-'||id,'Đơn sắp hết hạn thanh toán',id from commerce.orders o
            where state='pending' and allocated=0 and expires>now() and expires<=now()+interval '12 hours'
              and not exists(select 1 from commerce.payment_claim c where c.order_id=o.id)
            on conflict do nothing
            """);
        // G10: tell the buyer once when activation takes longer than 15 minutes after full payment.
        db.update("""
            insert into commerce.notice(workspace,event_key,title,order_id)
            select workspace,'activation-delay-'||id,'Đã nhận tiền, dịch vụ đang khởi tạo lâu hơn dự kiến',id from commerce.orders
            where state='paid' and period_start is null and paid_at<now()-interval '15 minutes'
              and (effective_at is null or effective_at<now()-interval '15 minutes')
            on conflict do nothing
            """);
        for(UUID id:db.queryForList("select id from commerce.orders where state='paid' and period_start is null order by paid_at limit 100",UUID.class)){
            tryActivate(id);
        }
        // Spec P3: a paid and active order whose book request still waits, for example after a restart.
        for(UUID id:db.queryForList("""
            select r.order_id from commerce.unit_request r join commerce.orders o on o.id=r.order_id
            where r.status='awaiting_payment' and o.state='paid' and o.period_start is not null limit 50
            """,UUID.class)){
            try {books.afterPayment(id);}
            catch(RuntimeException error){LOG.warn("Book request after payment of order {} ({})",id,error.getClass().getSimpleName());}
        }
    }
    public void afterReceipt(String source,String ref){
        var ids=db.queryForList("select order_id from commerce.receipt where source=? and reference=? and state='allocated'",UUID.class,source.strip(),ref.strip());
        for(UUID id:ids)tryActivate(id);
    }
    private void tryActivate(UUID id){
        try {commerce.activate(id);}
        catch(RuntimeException error){LOG.warn("Pending activation for paid order {} ({})",id,error.getClass().getSimpleName());return;}
        // Spec P3: a book request placed with the order opens, or joins the legal queue, once the plan is active.
        try {books.afterPayment(id);}
        catch(RuntimeException error){LOG.warn("Book request after payment of order {} ({})",id,error.getClass().getSimpleName());}
    }
}
