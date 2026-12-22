package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.controller.voucher.VoucherErrors;

import java.sql.*;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.*;

/** FEAT-BA-1712 / FIX-A: a cost run only settles what it really computed (GV04, GV09). */
@ScratchDatabaseTest
class Ba1712FixACostDatabaseTests {
    private final ObjectMapper json = new ObjectMapper();
    private final String mst = "95" + ThreadLocalRandom.current().nextLong(10_000_000L, 99_999_999L);
    private Connection db;
    private String itemId;

    @BeforeEach void start() throws Exception {
        String url = System.getenv("TB_TEST_JDBC_URL");
        assertTrue(url.matches("jdbc:postgresql://localhost:5433/trustbook_agent_test"));
        assertEquals("trustbook_agent", System.getenv("TB_TEST_DB_USER"));
        db = DriverManager.getConnection(url, System.getenv("TB_TEST_DB_USER"), System.getenv("TB_TEST_DB_PASSWORD"));
        db.setAutoCommit(false);
        execute("""
            insert into purchase.unit(mst,name) values ('%1$s','FIXA');
            insert into purchase.member(mst,uid,reviewer) values ('%1$s','boss',true);
            insert into purchase.period(mst,month,is_open)
                select '%1$s',d::date,true from generate_series(date '2026-01-01',date '2026-04-01',interval '1 month') d;
            insert into portal_v2.unit_access(mst,user_id,role) values ('%1$s','boss','manager');
            insert into public.tbldmnamtaichinh(mst,namtc,trang_thai) values ('%1$s',2026,1);
            insert into public.tbldmtaikhoan(mst,sohieutk,ten_tk,co_chitiet,su_dung,trang_thai,chitiet_doituong,du_no_dau_ky,du_co_dau_ky)
                select '%1$s',code,code,0,1,1,0,0,0 from unnest(array['156','632']) code;
            insert into portal_v2.item_group(mst,code,name,created_by) values ('%1$s','G1','Group 1','boss');
            """.formatted(mst));
        var p = json.createObjectNode().put("mst", mst).put("uid", "boss").put("code", "VT1")
                .put("name", "Item VT1").put("groupId", "G1").put("uom", "cai").put("requestId", UUID.randomUUID().toString());
        p.putArray("accounts").add("156");
        itemId = one("portal_v2.item_create_v1", p).get("id").asText();
    }

    @AfterEach void finish() throws Exception {
        if (db != null) try (Connection c = db) { c.rollback(); }
    }

    @Test void laterDefaultRangeKeepsAnUncomputedEarlierIssue() throws Exception {
        opening("10", "1000");
        issue("X1", "2026-01-10", 3);
        dirty("2026-01-10");
        assertLaterRunIsBlockedAndKeepsTheMarker();
    }

    @Test void laterRangeKeepsAnEarlierProvisionalIssue() throws Exception {
        opening("2", "200");
        issue("X1", "2026-01-10", 3);
        dirty("2026-01-10");
        assertLaterRunIsBlockedAndKeepsTheMarker();
    }

    private void assertLaterRunIsBlockedAndKeepsTheMarker() throws Exception {
        var preview = preview("2026-02-01", "2026-02-28");
        assertTrue(preview.get("blockers").toString().contains("cost_recalc_required"), preview.get("blockers").toString());
        // The screen reads the date to propose the start of the range.
        assertEquals("2026-01-10", preview.get("blockers").get(0).path("date").asText(), preview.get("blockers").toString());
        assertEquals("cost_recalc_required", fails("portal_v2.cost_apply_v1", applyParams(preview)).get("code").asText());
        assertEquals("2026-01-10", dirtyFrom());
        assertEquals("cost_recalc_required", fails("commerce.book_period_v1", closeParams(1)).get("code").asText());
    }

    @Test void earlierRunMovesTheMarkerToTheNextUncomputedMovement() throws Exception {
        opening("100", "10000");
        issue("X1", "2026-01-10", 3);
        issue("X2", "2026-02-10", 2);
        dirty("2026-01-10");

        apply(preview("2026-01-01", "2026-01-31"));
        assertEquals("2026-02-10", dirtyFrom());
        assertFalse(closeOk(2));
        close(1);
        assertEquals("cost_recalc_required", fails("commerce.book_period_v1", closeParams(2)).get("code").asText());

        apply(preview("2026-02-01", "2026-02-28"));
        assertNull(dirtyFrom());
        close(2);
        assertEquals("200", scalar("select thanh_tien::bigint::text from public.tblchungtu_dtl_xuatvattu where mst='" + mst + "' and id='X2'"));
    }

    @Test void changedCostMarksLaterMovementsThatHadNoMarker() throws Exception {
        opening("10", "1000");
        issue("X1", "2026-01-10", 3);
        issue("X2", "2026-02-10", 2);
        apply(preview("2026-01-01", "2026-02-28"));
        execute("""
            insert into public.tblchungtu_dtl_nhapvattu(id,mst,hdr_id,ngay_ct,tk_no,tk_no_ma_kho,ma_vattu,soluong,don_gia,thanh_tien)
            values ('N1','%s','HN1','2026-01-05','156','K1','VT1',10,300,3000)
            """.formatted(mst));

        apply(preview("2026-01-01", "2026-01-31"));
        assertEquals("2026-02-10", dirtyFrom());
        assertFalse(closeOk(2));
    }

    @Test void runBeyondTheClosingMonthStillAllowsEveryMonthToClose() throws Exception {
        opening("100", "10000");
        issue("X1", "2026-01-10", 3);
        issue("X2", "2026-02-10", 2);
        issue("X3", "2026-03-10", 1);
        apply(preview("2026-01-01", "2026-03-31"));
        close(1);
        close(2);
        close(3);
    }

    @Test void realLedgerDifferenceStillBlocksTheClose() throws Exception {
        opening("100", "10000");
        issue("X1", "2026-01-10", 3);
        issue("X2", "2026-02-10", 2);
        apply(preview("2026-01-01", "2026-03-31"));
        execute("update public.tblgiaodich_taikhoan set so_tien_no = so_tien_no + 1 where mst='" + mst
                + "' and sohieutk='632' and htoan_id like 'COST-%' and ngay_ct::date='2026-01-10' and so_tien_no > 0");
        assertFalse(closeOk(1));
        assertEquals("cost_recalc_required", fails("commerce.book_period_v1", closeParams(1)).get("code").asText());
    }

    /** The item only moves in February: an opening edit marks 1 January, and January must still be closable. */
    @Test void openingEditBeforeTheFirstMovementDoesNotStrandTheMarker() throws Exception {
        issue("X2", "2026-02-10", 2);
        opening("100", "10000");
        assertEquals("2026-01-01", dirtyFrom());

        apply(preview("2026-01-01", "2026-01-31"));
        assertEquals("2026-02-10", dirtyFrom());
        close(1);
        assertEquals("cost_recalc_required", fails("commerce.book_period_v1", closeParams(2)).get("code").asText());
    }

    @Test void runFilteredToAnotherWarehouseOrItemKeepsTheMarker() throws Exception {
        issue("X2", "2026-02-10", 2);
        opening("100", "10000");
        for (String[] filter : new String[][]{{"warehouseIds", "K2"}, {"itemIds", "OTHER"}}) {
            var p = json.createObjectNode().put("mst", mst).put("uid", "boss").put("from", "2026-01-01").put("to", "2026-01-31");
            p.putArray(filter[0]).add(filter[1]);
            apply(one("portal_v2.cost_preview_v1", p));
            assertEquals("2026-01-01", dirtyFrom(), filter[0]);
        }
    }

    @Test void yearCarryBeforeTheFirstMovementDoesNotStrandTheMarker() throws Exception {
        execute("""
            insert into purchase.period(mst,month,is_open) values ('%1$s','2027-01-01',true),('%1$s','2027-02-01',true);
            insert into public.tbldmnamtaichinh(mst,namtc,trang_thai) values ('%1$s',2027,1);
            """.formatted(mst));
        opening("10", "1000");
        issue("X1", "2026-01-10", 3);
        var next = json.createObjectNode().put("mst", mst).put("uid", "boss").put("warehouse", "K1")
                .put("itemId", itemId).put("year", 2027);
        // The stored next-year opening equals what 2026 carries before this run: 7 left, issue not yet valued.
        next.putArray("balances").addObject().put("account", "156").put("qty", "7").put("amount", "1000").put("confirmed", true);
        one("portal_v2.item_opening_save_v1", next);
        issue("Y1", "2027-02-10", 2);
        execute("delete from portal_v2.cost_dirty where mst='" + mst + "'");

        apply(preview("2026-01-01", "2026-12-31"));
        assertEquals("2027-01-01", dirtyFrom());
        apply(preview("2027-01-01", "2027-01-31"));
        assertEquals("2027-02-10", dirtyFrom());
        assertTrue(one("commerce.book_period_v1", closeParams(1).put("month", "2027-01-01")).get("changed").asBoolean());
    }

    /** An uncomputed (provisional) movement is still a movement; only a scope with none at all is moved on. */
    @Test void onlyAScopeWithoutAnyMovementIsMovedOn() throws Exception {
        opening("2", "200");
        issue("X1", "2026-01-10", 3);
        dirty("2026-01-01");
        execute("select portal_v2.mark_cost_dirty('" + mst + "','2026-01-01','K1','GONE','156','voucher_post','H','boss')");

        execute("select portal_v2.settle_cost_dirty('" + mst + "',2026,date '2026-01-31',null,null,'[]','[]','boss','"
                + UUID.randomUUID() + "')");
        assertEquals("VT1|2026-01-01", scalar("select string_agg(item_code||'|'||dirty_from, ',') from portal_v2.cost_dirty where mst='" + mst + "'"));
    }

    private void opening(String qty, String amount) throws Exception {
        var p = json.createObjectNode().put("mst", mst).put("uid", "boss").put("warehouse", "K1")
                .put("itemId", itemId).put("year", 2026);
        p.putArray("balances").addObject().put("account", "156").put("qty", qty).put("amount", amount).put("confirmed", true);
        one("portal_v2.item_opening_save_v1", p);
    }

    private void issue(String id, String day, int qty) throws SQLException {
        execute("""
            insert into public.tblchungtu_dtl_xuatvattu(id,mst,hdr_id,ngay_ct,tk_co,tk_co_ma_kho,ma_vattu,soluong,don_gia,thanh_tien)
            values ('%s','%s','H%1$s','%s','156','K1','VT1',%d,0,0)
            """.formatted(id, mst, day, qty));
    }

    private void dirty(String day) throws SQLException {
        execute("select portal_v2.mark_cost_dirty('" + mst + "','" + day + "','K1','VT1','156','voucher_post','H','boss')");
    }

    private String dirtyFrom() throws SQLException {
        return scalar("select min(dirty_from)::text from portal_v2.cost_dirty where mst='" + mst + "'");
    }

    private JsonNode preview(String from, String to) throws Exception {
        return one("portal_v2.cost_preview_v1", json.createObjectNode().put("mst", mst).put("uid", "boss")
                .put("from", from).put("to", to));
    }

    private ObjectNode applyParams(JsonNode preview) {
        return json.createObjectNode().put("mst", mst).put("uid", "boss").put("id", preview.get("id").asText())
                .put("requestId", UUID.randomUUID().toString()).put("version", 1)
                .put("sourceVersion", preview.get("sourceVersion").asText());
    }

    private void apply(JsonNode preview) throws Exception {
        assertEquals("applied", one("portal_v2.cost_apply_v1", applyParams(preview)).get("state").asText());
    }

    private ObjectNode closeParams(int month) {
        return json.createObjectNode().put("mst", mst).put("month", "2026-0" + month + "-01")
                .put("locked", true).put("mode", "enterprise");
    }

    private void close(int month) throws Exception {
        assertTrue(one("commerce.book_period_v1", closeParams(month)).get("changed").asBoolean());
    }

    private boolean closeOk(int month) throws Exception {
        return one("portal_v2.cost_close_check_v1", json.createObjectNode().put("mst", mst).put("month", "2026-0" + month + "-01"))
                .get("ok").asBoolean();
    }

    private void execute(String sql) throws SQLException {
        try (Statement s = db.createStatement()) { s.execute(sql); }
    }

    private String scalar(String sql) throws SQLException {
        try (Statement s = db.createStatement(); ResultSet r = s.executeQuery(sql)) {
            assertTrue(r.next());
            return r.getString(1);
        }
    }

    private ArrayNode call(String proc, ObjectNode params) throws Exception {
        try (var st = db.prepareStatement("call " + proc + "(?::text,'fixa'::refcursor)")) {
            st.setString(1, params.toString());
            st.execute();
        }
        var rows = json.createArrayNode();
        try (Statement st = db.createStatement(); ResultSet rs = st.executeQuery("fetch all from fixa")) {
            var meta = rs.getMetaData();
            while (rs.next()) {
                var row = rows.addObject();
                for (int i = 1; i <= meta.getColumnCount(); i++) {
                    String name = meta.getColumnLabel(i), type = meta.getColumnTypeName(i), text = rs.getString(i);
                    if (text == null) row.putNull(name);
                    else if (type.startsWith("json")) row.set(name, json.readTree(text));
                    else if (type.equals("bool")) row.put(name, rs.getBoolean(i));
                    else if (type.equals("int4") || type.equals("int8")) row.put(name, rs.getLong(i));
                    else row.put(name, text);
                }
            }
        }
        execute("close fixa");
        return rows;
    }

    private JsonNode one(String proc, ObjectNode params) throws Exception {
        var rows = call(proc, params);
        assertEquals(1, rows.size(), proc);
        return rows.get(0);
    }

    private ObjectNode fails(String proc, ObjectNode params) throws Exception {
        Savepoint sp = db.setSavepoint();
        SQLException ex = assertThrows(SQLException.class, () -> call(proc, params));
        db.rollback(sp);
        return (ObjectNode) new VoucherErrors().database(ex).getBody();
    }
}
