package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.*;

/** FEAT-BA-1712 / FIX-A: stock reports and exports never return a warehouse the user may not read (GV10). */
@ScratchDatabaseTest
class Ba1712FixAWarehouseDatabaseTests {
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
            insert into public.tbldmnamtaichinh(mst,namtc,trang_thai) values ('%1$s',2026,1);
            insert into purchase.member(mst,uid,reviewer) values ('%1$s','boss',true),('%1$s','limited',false);
            insert into purchase.period(mst,month,is_open) values ('%1$s','2026-01-01',true);
            insert into portal_v2.unit_access(mst,user_id,role) values ('%1$s','boss','manager'),('%1$s','limited','accountant');
            insert into portal_v2.warehouse_access(mst,user_id,warehouse,can_read,can_write)
                values ('%1$s','limited','K1',true,true),('%1$s','limited','K2',false,false);
            insert into public.tbldmtaikhoan(mst,sohieutk,ten_tk,co_chitiet,su_dung,trang_thai,chitiet_doituong,du_no_dau_ky,du_co_dau_ky)
                values ('%1$s','156','156',0,1,1,0,0,0);
            insert into public.tbldmkhohang(mst,sohieutk,ma_kho,ten_kho) values ('%1$s','156','K1','Kho 1'),('%1$s','156','K2','Kho 2');
            insert into public.tbldmvattu_hanghoa(mst,sohieutk,ma_kho,ma_nhom,ma_vattu,ten_vattu,dvt,luong_dau_ky,gia_tri_dau_ky,nam,trang_thai)
                values ('%1$s','156','K1','G1','OLD1','Old 1','kg',1,11,2026,1),('%1$s','156','K2','G1','OLD2','Old 2','kg',1,7000,2026,1);
            insert into portal_v2.item_group(mst,code,name,created_by) values ('%1$s','G1','Group 1','boss');
            insert into public.tblchungtu_dtl_nhapvattu(id,mst,hdr_id,ngay_ct,tk_no,tk_no_ma_kho,ma_vattu,soluong,don_gia,thanh_tien)
                values ('N1','%1$s','H1','2026-01-05','156','K1','VT1',2,100,200),('N2','%1$s','H2','2026-01-06','156','K2','VT1',5,9000,45000);
            insert into public.tblgiaodich_vattu(id,mst,hdr_id,ngay_ct,ma_vattu,tk_no_ma_kho,soluong,thanh_tien)
                values ('N1','%1$s','H1','2026-01-05','VT1','K1',2,200),('N2','%1$s','H2','2026-01-06','VT1','K2',5,45000);
            """.formatted(mst));
        var item = json.createObjectNode().put("mst", mst).put("uid", "boss").put("code", "VT1").put("name", "Item VT1")
                .put("groupId", "G1").put("uom", "cai").put("requestId", UUID.randomUUID().toString());
        item.putArray("accounts").add("156");
        String id = call("portal_v2.item_create_v1", item).get(0).get("id").asText();
        itemId = id;
        for (String warehouse : List.of("K1", "K2")) {
            var opening = json.createObjectNode().put("mst", mst).put("uid", "boss").put("warehouse", warehouse)
                    .put("itemId", id).put("year", 2026);
            opening.putArray("balances").addObject().put("account", "156").put("qty", warehouse.equals("K1") ? "1" : "3")
                    .put("amount", warehouse.equals("K1") ? "100" : "30000").put("confirmed", true);
            call("portal_v2.item_opening_save_v1", opening);
        }
    }

    @AfterEach void finish() throws Exception {
        if (db != null) try (Connection c = db) { c.rollback(); }
    }

    @Test void reportViewsOnlyReturnReadableWarehouses() throws Exception {
        for (String view : List.of("INVENTORY", "STOCK", "ITEMS", "WAREHOUSES")) {
            String all = view("boss", view).toString(), limited = view("limited", view).toString();
            assertTrue(all.contains("K2"), view + " " + all);
            assertFalse(limited.contains("K2"), view + " " + limited);
            assertTrue(limited.contains("K1"), view + " " + limited);
        }
        var inventory = view("limited", "INVENTORY");
        assertEquals(inventory.size(), inventory.get(0).get("total").asInt());
        for (JsonNode row : inventory) assertEquals("K1", row.get("warehouse").asText());
        assertEquals("37111", view("boss", "DASHBOARD").get(0).get("stock_opening").asText().replaceAll("\\..*", ""));
        assertEquals("111", view("limited", "DASHBOARD").get(0).get("stock_opening").asText().replaceAll("\\..*", ""));
    }

    @Test void exportsAndOpeningRowsOnlyReturnReadableWarehouses() throws Exception {
        for (String catalog : List.of("materials", "warehouses")) {
            var p = json.createObjectNode().put("mst", mst).put("catalog", catalog);
            assertEquals(2, call("portal_v2.catalog_export_v1", p.put("uid", "boss")).size(), catalog);
            var limited = call("portal_v2.catalog_export_v1", p.put("uid", "limited"));
            assertEquals(1, limited.size(), catalog);
            assertEquals("K1", limited.get(0).get("ma_kho").asText(), catalog);
        }
        var p = json.createObjectNode().put("mst", mst).put("year", 2026).put("tab", "stock");
        assertEquals(2, call("portal_v2.opening_rows_v1", p.put("uid", "boss")).size());
        var rows = call("portal_v2.opening_rows_v1", p.put("uid", "limited"));
        assertEquals(1, rows.size());
        assertEquals("K1", rows.get(0).get("warehouse").asText());
    }

    @Test void itemSearchAndPurchaseStockLeaveOutHiddenQuantities() throws Exception {
        assertEquals("11", available("boss", null));
        assertEquals("3", available("limited", null));
        assertEquals("0", available("limited", "K2"));

        execute("""
            insert into purchase.receipt(id,mst,month,status,owner_uid,body,header_id)
            select gen_random_uuid(),'%1$s','2026-01-01','POSTED','boss','{}'::jsonb,h from unnest(array['H1','H2']) h
            """.formatted(mst));
        var warehouses = new ArrayList<String>();
        for (JsonNode line : workspace("limited").get("stock")) warehouses.add(line.get("warehouse").asText());
        assertEquals(List.of("K1"), warehouses);
    }

    @Test void purchaseItemChoicesLeaveOutHiddenWarehouses() throws Exception {
        execute("""
            insert into public.tbldmvattu_hanghoa(mst,sohieutk,ma_kho,ma_nhom,ma_vattu,ten_vattu,dvt,luong_dau_ky,gia_tri_dau_ky,nam,trang_thai)
            values ('%1$s','156','','G1','NOWH','No warehouse','kg',0,0,2026,1)
            """.formatted(mst));
        assertEquals(Set.of("NOWH|", "OLD1|K1", "OLD2|K2", "VT1|K1", "VT1|K2"), itemChoices("boss"));
        assertEquals(Set.of("NOWH|", "OLD1|K1", "VT1|K1"), itemChoices("limited"));
    }

    @Test void openingBalancesNeedTheWriteRightOnTheWarehouse() throws Exception {
        execute("""
            insert into portal_v2.unit_permission(mst,user_id,permission,granted_by) values ('%1$s','limited','item.opening.write','boss');
            insert into public.tbldmkhohang(mst,sohieutk,ma_kho,ten_kho) values ('%1$s','156','K3','Kho 3');
            insert into portal_v2.warehouse_access(mst,user_id,warehouse,can_read,can_write) values ('%1$s','limited','K3',true,false);
            """.formatted(mst));
        String before = openings();
        for (String warehouse : List.of("K2", "K3")) {
            assertRefused("portal_v2.item_opening_save_v1", itemOpening("limited", warehouse));
            assertRefused("portal_v2.opening_save_v1", stockOpening("limited", "K1", warehouse));
        }
        assertEquals(before, openings());

        call("portal_v2.item_opening_save_v1", itemOpening("limited", "K1"));
        call("portal_v2.opening_save_v1", stockOpening("limited", "K1"));
        // No warehouse rule, no extra requirement: not even a unit_access row is asked for.
        call("portal_v2.opening_save_v1", stockOpening("unrestricted", "K1", "K2", "K3"));
    }

    /** GRANT and REVOKE must not depend on grants.sql having run right after the migration file. */
    @Test void theMigrationAloneLeavesNoPublicExecuteOnItsNewFunctions() throws Exception {
        List<String> added = List.of("cost_pending_before(text,integer,date,date,text[],text[],jsonb)",
                "settle_cost_dirty(text,integer,date,text[],text[],jsonb,jsonb,text,uuid)", "period_write_lock(text,date[])",
                "period_close_lock(text,date)", "warehouse_readable(text,text,text)", "opening_parent_totals(text)",
                "opening_parent_holders(text)", "assert_opening_parents(text,text[])");
        for (String function : added) execute("drop function portal_v2." + function);
        try (var in = getClass().getResourceAsStream("/db/portal-ba1712-fixa-v1.sql")) {
            execute(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        for (String function : added) {
            try (Statement s = db.createStatement(); ResultSet r = s.executeQuery(
                    "select has_function_privilege('public','portal_v2." + function + "','execute')")) {
                assertTrue(r.next());
                assertFalse(r.getBoolean(1), function);
            }
        }
    }

    private ObjectNode itemOpening(String uid, String warehouse) throws Exception {
        var p = json.createObjectNode().put("mst", mst).put("uid", uid).put("warehouse", warehouse)
                .put("itemId", itemId).put("year", 2026);
        p.putArray("balances").addObject().put("account", "156").put("qty", "9").put("amount", "900").put("confirmed", true);
        return p;
    }

    private ObjectNode stockOpening(String uid, String... warehouses) {
        var p = json.createObjectNode().put("mst", mst).put("uid", uid).put("year", 2026).put("tab", "stock");
        var rows = p.putArray("rows");
        for (String warehouse : warehouses)
            rows.addObject().put("warehouse", warehouse).put("code", "VT1").put("account", "156").put("x", "8").put("y", "800");
        return p;
    }

    private String openings() throws SQLException {
        try (Statement s = db.createStatement(); ResultSet r = s.executeQuery(
                "select string_agg(warehouse||':'||qty||':'||amount||':'||version, ',' order by warehouse) "
                        + "from portal_v2.item_opening where mst='" + mst + "'")) {
            assertTrue(r.next());
            return r.getString(1);
        }
    }

    private void assertRefused(String proc, ObjectNode params) throws SQLException {
        Savepoint sp = db.setSavepoint();
        var refused = assertThrows(SQLException.class, () -> call(proc, params), proc);
        db.rollback(sp);
        assertEquals("V0403", refused.getSQLState(), refused.getMessage());
    }

    private Set<String> itemChoices(String uid) throws Exception {
        var choices = new TreeSet<String>();
        for (JsonNode item : workspace(uid).get("items"))
            choices.add(item.get("sku").asText() + "|" + item.path("warehouse").asText(""));
        return choices;
    }

    private JsonNode workspace(String uid) throws Exception {
        try (Statement s = db.createStatement(); ResultSet r = s.executeQuery(
                "select purchase.workspace('" + uid + "','" + mst + "','2026-01-01')::text")) {
            assertTrue(r.next());
            return json.readTree(r.getString(1));
        }
    }

    private String available(String uid, String warehouse) throws Exception {
        var p = json.createObjectNode().put("mst", mst).put("uid", uid).put("date", "2026-01-31").put("q", "vt1");
        if (warehouse != null) p.put("warehouse", warehouse);
        return call("portal_v2.item_search_v1", p).get(0).get("available").asText();
    }

    private List<JsonNode> view(String uid, String view) throws Exception {
        var p = json.createObjectNode().put("mst", mst).put("view", view).put("from", "2026-01-01").put("to", "2026-01-31")
                .put("ref", "").put("search", "").put("size", 100).put("offset", 0);
        if (uid != null) p.put("uid", uid);
        var rows = new ArrayList<JsonNode>();
        call("portal_v2.read_view_v1", p).forEach(rows::add);
        return rows;
    }

    private void execute(String sql) throws SQLException {
        try (Statement s = db.createStatement()) { s.execute(sql); }
    }

    private com.fasterxml.jackson.databind.node.ArrayNode call(String proc, ObjectNode params) throws Exception {
        try (var st = db.prepareStatement("call " + proc + "(?::text,'fixa'::refcursor)")) {
            st.setString(1, params.toString());
            st.execute();
        }
        var rows = json.createArrayNode();
        try (Statement st = db.createStatement(); ResultSet rs = st.executeQuery("fetch all from fixa")) {
            var meta = rs.getMetaData();
            while (rs.next()) {
                var row = rows.addObject();
                for (int i = 1; i <= meta.getColumnCount(); i++) row.put(meta.getColumnLabel(i), rs.getString(i));
            }
        }
        execute("close fixa");
        return rows;
    }
}
