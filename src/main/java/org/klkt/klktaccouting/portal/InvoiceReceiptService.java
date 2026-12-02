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

    public InvoiceReceiptService(IDatabaseExecutor database) {
        this.database = database;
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
        int count = database.executeNonQuery("""
                insert into portal_v2.invoice_inbox(mst,imported_by,seller,buyer,form,series,number,invoice_date,partner,net,tax,gross,currency)
                values(?,?,?,?,?,?,?,?,?,?,?,?,?) on conflict do nothing
                """, params);
        return count == 1;
    }

    private static boolean invalid(String value, int max) {
        return value == null || value.isBlank() || value.length() > max;
    }
}
