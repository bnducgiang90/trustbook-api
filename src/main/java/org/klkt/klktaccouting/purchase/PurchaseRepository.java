package org.klkt.klktaccouting.purchase;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.stereotype.Repository;

import java.sql.SQLException;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Repository
public class PurchaseRepository {
    private final IDatabaseExecutor database;

    public PurchaseRepository(IDatabaseExecutor database) {
        this.database = database;
    }

    public JsonNode assignments(String uid) throws SQLException {
        return query("""
                select u.mst, u.name, m.reviewer, p.month::text as month, p.is_open
                from purchase.member m join purchase.unit u using(mst) join purchase.period p using(mst)
                where m.uid=? and (not exists(select 1 from commerce.unit c where c.mst=u.mst)
                  or exists(select 1 from portal_v2.unit_access a where a.user_id=m.uid and a.mst=u.mst)
                  or exists(select 1 from public.k_users k join public.k_orgs g on g.u_id=k.org_u_id where k.u_id=m.uid and g.tax_code=u.mst))
                order by u.name,p.month desc
                """, uid);
    }

    public JsonNode workspace(String uid, String mst, YearMonth period) throws SQLException {
        JsonNode rows = query("select purchase.workspace(?, ?, ?::date)::text as data",
                uid, mst, period.atDay(1).toString());
        var data=(com.fasterxml.jackson.databind.node.ObjectNode) rows.get(0).get("data");
        data.set("payments",query("""
                select p.id,p.receipt,p.amount,p.day::text,p.header_id from purchase.payment p
                join purchase.receipt r on r.id=p.receipt join purchase.member m on m.mst=r.mst
                where m.uid=? and r.mst=? and r.month=?::date order by p.created_at
                """,uid,mst,period.atDay(1).toString()));
        return data;
    }

    public JsonNode pay(String uid,String mst,YearMonth period,UUID id,PurchaseController.Payment p) throws SQLException {
        return query("select purchase.pay(?,?,?::date,?::uuid,?::uuid,?::date,?::bigint,?) as header",
                uid,mst,period.atDay(1).toString(),id.toString(),p.id().toString(),p.date().toString(),p.amount(),p.bank());
    }

    public int change(String uid, String username, String mst, YearMonth period, UUID id,
                      PurchaseController.Command command, String payload) throws SQLException {
        JsonNode rows = query("select purchase.change_receipt(?,?,?,?::date,?::uuid,?,?,?::jsonb,?) as version",
                uid, username, mst, period.atDay(1).toString(), id.toString(), command.version(),
                command.action().name(), payload, command.reason());
        return rows.get(0).get("version").intValue();
    }

    private JsonNode query(String sql, Object... arguments) throws SQLException {
        Map<String, Object> parameters = new LinkedHashMap<>();
        for (int i = 0; i < arguments.length; i++) {
            parameters.put("p" + i, arguments[i]);
        }
        return database.executeQueryToJson(sql, parameters);
    }
}
