package org.klkt.klktaccouting.portal;

import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

@Service
public class InvoiceReceiptService {
    private final IDatabaseExecutor database;

    private final org.klkt.klktaccouting.commerce.SubscriptionAccess subscriptions;
    public InvoiceReceiptService(IDatabaseExecutor database,org.klkt.klktaccouting.commerce.SubscriptionAccess subscriptions) {
        this.database = database;
        this.subscriptions=subscriptions;
    }

    @Transactional(rollbackFor = SQLException.class)
    public boolean receiveFromConnection(String digest, IncomingInvoice invoice) throws SQLException {
        var sources = database.executeQuery("""
                select id::text, mst from portal_v2.invoice_connection
                where digest=? and not revoked and expires_at>now() for update
                """, Map.of("digest", digest));
        if (sources.isEmpty()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);

        var source = sources.get(0);
        String id = source.get("id").toString();
        subscriptions.check(source.get("mst").toString(),true);
        boolean created = receive(new PortalActor(source.get("mst").toString(), "api:" + id), invoice);
        var counters = new LinkedHashMap<String, Object>();
        counters.put("increment", created ? 1 : 0);
        counters.put("id", id);
        int updated = database.executeNonQuery("""
                update portal_v2.invoice_connection set received=received+?, last_received=clock_timestamp()
                where id=?::uuid
                """, counters);
        if (updated != 1) throw new SQLException("Invoice connection update failed");
        return created;
    }

    public boolean receive(PortalActor actor, IncomingInvoice invoice) throws SQLException {
        String mst = actor.mst();
        var params = actor.parameters();
        if (invalid(invoice.seller(), 20) || (!mst.equals(invoice.seller()) && !mst.equals(invoice.buyer()))
                || invalid(invoice.form(), 20) || invalid(invoice.series(), 30) || invalid(invoice.number(), 30)
                || invoice.date() == null || invoice.gross() == null || invalid(invoice.currency(), 8)
                || (invoice.buyer() != null && invoice.buyer().length() > 20)
                || (invoice.partner() != null && invoice.partner().length() > 300)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Kiểm tra MST, số, ký hiệu, ngày và tổng tiền trên hóa đơn.");
        }
        params.put("seller", invoice.seller());
        params.put("buyer", Objects.toString(invoice.buyer(), ""));
        params.put("form", invoice.form());
        params.put("series", invoice.series());
        params.put("number", invoice.number());
        params.put("date", invoice.date());
        params.put("partner", invoice.partner());
        params.put("net", invoice.net());
        params.put("tax", invoice.tax());
        params.put("gross", invoice.gross());
        params.put("currency", invoice.currency());
        String lines=invoice.lines()==null ? "[]" : invoice.lines().toString();
        if (lines.length()>500000 || invoice.lines()!=null && invoice.lines().size()>2000)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Hóa đơn vượt giới hạn dòng chi tiết.");
        params.put("lines",lines);
        int count = database.executeNonQuery("""
                insert into portal_v2.invoice_inbox(mst,imported_by,seller,buyer,form,series,number,invoice_date,partner,net,tax,gross,currency,lines)
                values(?,?,?,?,?,?,?,?,?,?,?,?,?,?::jsonb) on conflict do nothing
                """, params);
        if (count == 0) {
            params.remove("uid");
            params.remove("owner");
            var existing=new LinkedHashMap<String,Object>();
            for(String field:new String[]{"mst","seller","buyer","form","series","number","date","partner","net","tax","gross","currency","lines"})
                existing.put(field,params.get(field));
            if(database.executeQuery("""
                select 1 from portal_v2.invoice_inbox where (mst,seller,buyer,form,series,number,invoice_date,partner,net,tax,gross,currency,lines)
                is not distinct from (?::text,?::text,?::text,?::text,?::text,?::text,?::date,?::text,?::numeric,?::numeric,?::numeric,?::text,?::jsonb)
                """,existing).isEmpty())
                throw new ResponseStatusException(HttpStatus.CONFLICT,"Trùng mã hóa đơn nhưng khác nội dung. Đối chiếu với bản đã nhận.");
        }
        return count == 1;
    }

    private static boolean invalid(String value, int max) {
        return value == null || value.isBlank() || value.length() > max;
    }
}
