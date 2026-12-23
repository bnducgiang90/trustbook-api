package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.controller.voucher.VoucherErrors;

import java.sql.*;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.*;

/** FEAT-BA-1712 / FIX-A: saving opening balances never silently replaces a balance held by a parent account. */
@ScratchDatabaseTest
class Ba1712FixAOpeningDatabaseTests {
    private final ObjectMapper json = new ObjectMapper();
    private final String mst = "95" + ThreadLocalRandom.current().nextLong(10_000_000L, 99_999_999L);
    private Connection db;

    @BeforeEach void start() throws Exception {
        String url = System.getenv("TB_TEST_JDBC_URL");
        assertTrue(url.matches("jdbc:postgresql://localhost:5433/trustbook_agent_test"));
        assertEquals("trustbook_agent", System.getenv("TB_TEST_DB_USER"));
        db = DriverManager.getConnection(url, System.getenv("TB_TEST_DB_USER"), System.getenv("TB_TEST_DB_PASSWORD"));
        db.setAutoCommit(false);
        // 112 holds 1000 and 331 holds 700 on the credit side; their detail accounts are empty.
        execute("""
            insert into portal_v2.unit_access(mst,user_id,role) values ('%1$s','boss','manager');
            insert into public.tbldmnamtaichinh(mst,namtc,trang_thai) values ('%1$s',2026,1);
            insert into public.tbldmtaikhoan(mst,sohieutk,sohieutk_cha,ten_tk,co_chitiet,su_dung,trang_thai,chitiet_doituong,du_no_dau_ky,du_co_dau_ky)
                select '%1$s',code,parent,code,0,1,1,0,debit,credit from (values
                    ('111',null,0,0),('112',null,1000,0),('1121','112',0,0),('1122','112',0,0),
                    ('331',null,0,700),('3311','331',0,0),
                    ('22',null,500,0),('221','22',500,0),('2211','221',0,0)) v(code,parent,debit,credit);
            """.formatted(mst));
    }

    @AfterEach void finish() throws Exception {
        if (db != null) try (Connection c = db) { c.rollback(); }
    }

    @Test void aSaveThatWouldWipeAParentBalanceIsRefusedAsAWhole() throws Exception {
        var unrelated = fails(save("111", "5", "0"));
        assertEquals("opening_parent_balance", unrelated.get("code").asText());
        String message = unrelated.get("message").asText();
        for (String part : new String[]{"TK 112: Nợ 1.000", "TK 331: Có 700", "TK 221: Nợ 500", "TK 22: Nợ 500"}) {
            assertTrue(message.contains(part), message);
        }
        assertEquals("0", balance("111"));
        assertEquals("1000", balance("112"));
    }

    @Test void detailAccountsMustAddUpToTheParentThenRollUpAsBefore() throws Exception {
        var distributed = save("1121", "400", "0", "1122", "600", "0", "3311", "0", "700", "2211", "500", "0");
        assertEquals("opening_parent_balance",
                fails(save("1121", "400", "0", "3311", "0", "700", "2211", "500", "0")).get("code").asText());
        call("portal_v2.opening_save_v1", distributed);
        call("portal_v2.opening_rollup_v1", params().put("tab", "accounts"));
        assertEquals("1000", balance("112"));

        // The detail accounts now carry the figures, so later changes simply add up into the parent.
        call("portal_v2.opening_save_v1", save("1121", "100", "0"));
        call("portal_v2.opening_rollup_v1", params().put("tab", "accounts"));
        assertEquals("700", balance("112"));
        call("portal_v2.opening_rollup_v1", params());
        assertEquals("700", balance("112"));
        assertEquals("500", balance("22"));
    }

    @Test void closingTheOpeningBalancesDoesNotWipeAParentBalanceEither() throws Exception {
        var refused = fails("portal_v2.opening_rollup_v1", params());
        assertEquals("opening_parent_balance", refused.get("code").asText());
        assertEquals("1000", balance("112"));
    }

    @Test void theRefusalGroupsThousandsAndKeepsDecimals() throws Exception {
        execute("update public.tbldmtaikhoan set du_no_dau_ky=1000000 where mst='%1$s' and sohieutk='112'".formatted(mst));
        execute("update public.tbldmtaikhoan set du_co_dau_ky=1234567.5 where mst='%1$s' and sohieutk='331'".formatted(mst));
        String message = fails("portal_v2.opening_rollup_v1", params()).get("message").asText();
        assertTrue(message.contains("TK 112: Nợ 1.000.000;"), message);
        assertTrue(message.contains("TK 331: Có 1.234.567,5."), message);
    }

    private ObjectNode params() {
        return json.createObjectNode().put("mst", mst).put("uid", "boss").put("year", 2026);
    }

    /** Triples of account, debit, credit. */
    private ObjectNode save(String... cells) {
        var p = params().put("tab", "accounts");
        var rows = p.putArray("rows");
        for (int i = 0; i < cells.length; i += 3) rows.addObject().put("account", cells[i]).put("x", cells[i + 1]).put("y", cells[i + 2]);
        return p;
    }

    private String balance(String account) throws SQLException {
        try (Statement s = db.createStatement(); ResultSet r = s.executeQuery(
                "select trim_scale(du_no_dau_ky::numeric)::text from public.tbldmtaikhoan where mst='" + mst + "' and sohieutk='" + account + "'")) {
            assertTrue(r.next());
            return r.getString(1);
        }
    }

    private void execute(String sql) throws SQLException {
        try (Statement s = db.createStatement()) { s.execute(sql); }
    }

    private void call(String proc, ObjectNode params) throws SQLException {
        try (var st = db.prepareStatement("call " + proc + "(?::text,'fixa'::refcursor)")) {
            st.setString(1, params.toString());
            st.execute();
        }
        execute("close fixa");
    }

    private ObjectNode fails(ObjectNode save) throws SQLException {
        return fails("portal_v2.opening_save_v1", save);
    }

    private ObjectNode fails(String proc, ObjectNode params) throws SQLException {
        Savepoint sp = db.setSavepoint();
        SQLException ex = assertThrows(SQLException.class, () -> call(proc, params));
        db.rollback(sp);
        var response = new VoucherErrors().database(ex);
        assertEquals(409, response.getStatusCode().value());
        return (ObjectNode) response.getBody();
    }
}
