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
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.*;

/**
 * FEAT-FISCAL-YEAR-01: the year procedures, on fixed dates. Every test runs in one transaction that is rolled back.
 * The "today" parameter exists for these tests; the server never sends it.
 */
@ScratchDatabaseTest
class FiscalYearDatabaseTests {
    private static final String TODAY = "2026-12-22";
    private final ObjectMapper json = new ObjectMapper();
    private final String mst = "94" + ThreadLocalRandom.current().nextLong(10_000_000L, 99_999_999L);
    private Connection db;
    private String itemId;

    @BeforeEach void start() throws Exception {
        String url = System.getenv("TB_TEST_JDBC_URL");
        assertTrue(url.matches("jdbc:postgresql://localhost:5433/trustbook_agent_test"));
        assertEquals("trustbook_agent", System.getenv("TB_TEST_DB_USER"));
        db = DriverManager.getConnection(url, System.getenv("TB_TEST_DB_USER"), System.getenv("TB_TEST_DB_PASSWORD"));
        db.setAutoCommit(false);
        execute("insert into portal_v2.unit_access(mst,user_id,role) values ('" + mst + "','boss','manager')");
    }

    @AfterEach void finish() throws Exception {
        if (db != null) try (Connection c = db) { c.rollback(); }
    }

    // FY01, FY05, FY06
    @Test void addsTheNextYearOnceAndOpensItsMonths() throws Exception {
        years(2023, 2024, 2025);
        workflow();

        var added = add(2026, TODAY);
        assertTrue(added.get("created").asBoolean());
        assertEquals("[2026,2025,2024,2023]", added.get("years").toString());
        assertEquals(12, added.get("openedMonths").size());
        assertEquals("2026-01-01", added.get("openedMonths").get(0).asText());
        assertEquals("2026-12-01", added.get("openedMonths").get(11).asText());
        assertEquals("Năm 2026|1", scalar("select string_agg(ten_namtc||'|'||trang_thai, ',') from public.tbldmnamtaichinh where mst='" + mst + "' and namtc=2026"));
        assertEquals("12", scalar("select count(*) from purchase.period where mst='" + mst + "' and is_open"));

        var again = add(2026, TODAY);
        assertFalse(again.get("created").asBoolean());
        assertEquals(0, again.get("openedMonths").size());
        assertEquals("1", scalar("select count(*) from portal_v2.year_log where mst='" + mst + "'"));

        assertEquals("2027", scalar(next(TODAY)));
        var future = add(2027, TODAY);
        assertEquals("[\"2027-01-01\"]", future.get("openedMonths").toString());
        assertNull(scalar(next(TODAY)));
        assertEquals("year_not_next", refused(2028, TODAY).get("code").asText());
    }

    // FY06, second date
    @Test void theCurrentYearOpensUpToThisMonthAndNotBeforeTheBooksStarted() throws Exception {
        years(2025);
        workflow();
        assertEquals("[\"2026-01-01\",\"2026-02-01\",\"2026-03-01\"]",
                add(2026, "2026-03-10").get("openedMonths").toString());
    }

    @Test void monthsBeforeTheOpeningDayStayOut() throws Exception {
        years(2025);
        workflow();
        commerceUnit("sme", "2026-04-15", "2099-12-31", false);
        var months = add(2026, "2026-06-30").get("openedMonths");
        assertEquals("[\"2026-04-01\",\"2026-05-01\",\"2026-06-01\"]", months.toString());
    }

    // FY07
    @Test void lockedAndExistingMonthsKeepTheirState() throws Exception {
        years(2025);
        workflow();
        execute("insert into portal_v2.period_lock(mst,month,locked_by) values ('" + mst + "','2026-02-01','boss');"
                + "insert into purchase.period(mst,month,is_open) values ('" + mst + "','2026-05-01',false)");
        assertEquals(10, add(2026, TODAY).get("openedMonths").size());
        assertEquals("0", scalar("select count(*) from purchase.period where mst='" + mst + "' and month='2026-02-01'"));
        assertEquals("f", scalar("select is_open from purchase.period where mst='" + mst + "' and month='2026-05-01'"));
        assertEquals("1", scalar("select count(*) from portal_v2.period_lock where mst='" + mst + "'"));
    }

    // FY08
    @Test void aUnitOutsideTheReviewWorkflowStaysOutside() throws Exception {
        years(2026);
        var added = add(2027, TODAY);
        assertTrue(added.get("created").asBoolean());
        assertEquals(0, added.get("openedMonths").size());
        assertEquals("0", scalar("select count(*) from purchase.unit where mst='" + mst + "'"));
        assertEquals("0", scalar("select count(*) from purchase.period where mst='" + mst + "'"));
    }

    @Test void aHouseholdGetsNoBookkeepingMonths() throws Exception {
        years(2026);
        workflow();
        commerceUnit("household", "2026-01-01", "2099-12-31", false);
        assertEquals(0, add(2027, TODAY).get("openedMonths").size());
        assertEquals("0", scalar("select count(*) from purchase.period where mst='" + mst + "'"));
    }

    // FY09, FY10
    @Test void aGapIsFilledFirstAndOnlyTheNextYearIsAccepted() throws Exception {
        years(2023, 2025);
        assertEquals("2024", scalar(next(TODAY)));
        for (int year : new int[]{2026, 2028, 2022}) {
            assertEquals("year_not_next", refused(year, TODAY).get("code").asText());
        }
        assertEquals("Chưa thêm được năm trước 2023. Liên hệ TrustBook để được hỗ trợ.",
                refused(2022, TODAY).get("message").asText());
        assertEquals("2025,2023", list());
        assertEquals("0", scalar("select count(*) from portal_v2.year_log where mst='" + mst + "'"));
    }

    // FY09, the inactive variant
    @Test void anInactiveYearStillCounts() throws Exception {
        years(2023, 2024, 2025);
        execute("update public.tbldmnamtaichinh set trang_thai=0 where mst='" + mst + "' and namtc=2024");
        assertEquals("year_inactive", refused(2024, TODAY).get("code").asText());
        assertTrue(add(2026, TODAY).get("created").asBoolean());
        assertEquals("2026,2025,2024,2023", list());
    }

    @Test void onlyAManagerOfTheUnitAddsAYear() throws Exception {
        years(2025);
        var params = addParams(2026, TODAY).put("uid", "stranger");
        assertEquals("not_manager", fails("portal_v2.unit_year_add_v1", params).get("code").asText());
        assertEquals("2025", list());
    }

    // FY14
    @Test void theDefaultYearFollowsTheVietnamDate() throws Exception {
        assertNull(scalar("select portal_v2.unit_default_year('" + mst + "','2026-12-31')"));
        years(2023, 2024, 2025, 2026, 2027);
        assertEquals("2026", scalar("select portal_v2.unit_default_year('" + mst + "','2026-12-31')"));
        assertEquals("2027", scalar("select portal_v2.unit_default_year('" + mst + "','2027-01-01')"));
        assertEquals("2023", scalar("select portal_v2.unit_default_year('" + mst + "','2021-05-05')"));
        for (String zone : new String[]{"Pacific/Kiritimati", "Pacific/Pago_Pago", "UTC"}) {
            execute("set local timezone = '" + zone + "'");
            assertEquals(LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).toString(), scalar("select portal_v2.vn_today()::text"), zone);
        }
    }

    // FY26
    @Test void aFailureWhileOpeningMonthsLeavesNothing() throws Exception {
        years(2025);
        workflow();
        execute("""
            create function pg_temp.fy_fail() returns trigger language plpgsql as $$
            begin raise exception 'injected failure'; end $$;
            create trigger fy_fail before insert on purchase.period for each row
                when (new.mst = '%s' and new.month = date '2026-06-01') execute function pg_temp.fy_fail();
            """.formatted(mst));
        Savepoint sp = db.setSavepoint();
        assertThrows(SQLException.class, () -> call("portal_v2.unit_year_add_v1", addParams(2026, TODAY)));
        db.rollback(sp);
        assertEquals("2025", list());
        assertEquals("0", scalar("select count(*) from purchase.period where mst='" + mst + "'"));
        assertEquals("0", scalar("select count(*) from portal_v2.year_log where mst='" + mst + "'"));

        execute("drop trigger fy_fail on purchase.period");
        assertEquals(12, add(2026, TODAY).get("openedMonths").size());
    }

    // FY29
    @Test void remindsOnlyWhenAMissingYearCanBeAdded() throws Exception {
        years(2023, 2024, 2025);
        assertEquals("2026", remind(TODAY));
        years(2026);
        assertNull(remind("2026-11-30"));
        assertEquals("2027", remind("2026-12-01"));
        years(2027);
        assertNull(remind(TODAY));
    }

    @Test void noReminderBeforeTheFirstYearAndAGapIsRemindedWithItsOwnYear() throws Exception {
        years(2027);
        assertNull(remind(TODAY));
        execute("delete from public.tbldmnamtaichinh where mst='" + mst + "'");
        years(2023, 2025);
        assertNotNull(remind(TODAY));
        assertEquals("2024", scalar(next(TODAY)));
    }

    @Test void noReminderForAnExpiredOrReadOnlyBook() throws Exception {
        years(2025);
        commerceUnit("sme", "2025-01-01", "2020-01-01", false);
        assertNull(remind(TODAY));
        execute("update commerce.workspace set ends='2099-12-31' where id=(select workspace from commerce.unit where mst='" + mst + "')");
        assertEquals("2026", remind(TODAY));
        execute("update commerce.unit set read_only=true where mst='" + mst + "'");
        assertNull(remind(TODAY));
    }

    // FY33
    @Test void theFirstYearIsTheOpeningDateOnlyWhenTheUnitHasThatYear() throws Exception {
        years(2023, 2024);
        execute("insert into public.tblthongtindoanhnghiep(mst,ngay_nhap_so_du) values ('" + mst + "','2022-12-31')");
        assertEquals("2023", scalar("select portal_v2.unit_first_year('" + mst + "')"));
        execute("insert into public.tbldmnamtaichinh(mst,namtc,trang_thai) values ('" + mst + "',0,1)");
        assertEquals("2023", scalar("select portal_v2.unit_first_year('" + mst + "')"));

        assertTrue(one("portal_v2.opening_save_v1", opening(2023, "accounts")).get("ok").asBoolean());
        for (String tab : new String[]{"accounts", "details", "assets"}) {
            assertEquals("opening_first_year_only",
                    fails("portal_v2.opening_save_v1", opening(2024, tab)).get("code").asText(), tab);
        }
        assertTrue(one("portal_v2.opening_save_v1", opening(2024, "stock")).get("ok").asBoolean());

        execute("update public.tblthongtindoanhnghiep set ngay_nhap_so_du='2024-01-01' where mst='" + mst + "'");
        assertEquals("2024", scalar("select portal_v2.unit_first_year('" + mst + "')"));
    }

    // FY35
    @Test void theLegacyLockBecomesOneLockPerYearWithDataAndTheNewYearStaysOpen() throws Exception {
        years(2023, 2024, 2025);
        item();
        execute("""
            insert into portal_v2.item_opening(mst,year,warehouse,item_id,account,qty,amount,confirmed,version,updated_by)
                values ('%1$s',2022,'K1','%2$s','156',1,100,true,1,'boss');
            insert into portal_v2.opening_lock(mst,year,locked_by,locked_at) values ('%1$s',0,'old','2025-06-01 08:00:00+07');
            """.formatted(mst, itemId));

        add(2026, TODAY);
        assertEquals("2022,2023,2024,2025", locks());
        assertEquals("4", scalar("select count(*) from portal_v2.opening_lock where mst='" + mst
                + "' and locked_by='old' and locked_at='2025-06-01 08:00:00+07'"));

        var stock = opening(2026, "stock");
        stock.withArray("rows").addObject().put("code", "VT1").put("warehouse", "K1").put("account", "156")
                .put("x", 20).put("y", 2300000);
        assertTrue(one("portal_v2.opening_save_v1", stock).get("ok").asBoolean());
        assertEquals("locked", one("portal_v2.opening_save_v1", opening(2025, "stock")).get("error").asText());

        var change = json.createObjectNode().put("mst", mst).put("uid", "boss").put("year", 2026);
        one("portal_v2.opening_change_v1", change.put("locked", true));
        assertEquals("2022,2023,2024,2025,2026", locks());
        one("portal_v2.opening_change_v1", change.put("locked", false).put("reason", "nhập lại tồn"));
        assertEquals("2022,2023,2024,2025", locks());
    }

    // FY39
    @Test void aUnitWithoutAnyYearAddsOneBeforeEnteringOpenings() throws Exception {
        execute("insert into portal_v2.opening_lock(mst,year,locked_by) values ('" + mst + "',0,'old')");
        for (String tab : new String[]{"accounts", "stock"}) {
            var refused = fails("portal_v2.opening_save_v1", opening(2026, tab));
            assertEquals("Thêm năm làm việc trước khi nhập số dư.", refused.get("message").asText(), tab);
            assertEquals("opening_first_year_only", refused.get("code").asText(), tab);
        }
        assertTrue(add(2026, TODAY).get("created").asBoolean());
        assertEquals("0", locks());
    }

    // FY41
    @Test void oldMaterialsWithoutAYearDoNotStopTheSplit() throws Exception {
        years(2023, 2024, 2025);
        execute("""
            insert into public.tbldmvattu_hanghoa(mst,sohieutk,ma_kho,ma_nhom,ma_vattu,ten_vattu) values ('%1$s','156','K1','N','CU','Cũ');
            insert into public.tbldmnamtaichinh(mst,namtc,trang_thai) values ('%1$s',0,1);
            insert into portal_v2.opening_lock(mst,year,locked_by) values ('%1$s',0,'old');
            """.formatted(mst));
        assertTrue(add(2026, TODAY).get("created").asBoolean());
        assertEquals("2023,2024,2025", locks());
    }

    // FY17, FY18, FY19
    @Test void theNewYearStartsWithoutStockAndCarriesOnlyWhatWasDeclared() throws Exception {
        years(2025);
        item();
        execute("insert into purchase.period(mst,month,is_open) select '" + mst
                + "',d::date,true from generate_series(date '2025-01-01',date '2025-12-01',interval '1 month') d");
        // 2025 closes with 20 = 2,300,000: opening 30 = 3,450,000, ten issued, costed and applied.
        stockOpening(2025, "30", "3450000");
        move(false, "S1", "2025-01-10", 10, 0);
        apply(preview("2025-01-01", "2025-12-31"));

        add(2026, TODAY);
        assertEquals("0", scalar("select count(*) from portal_v2.item_opening where mst='" + mst + "' and year=2026"));
        // Costing 2025 is not held up by the empty new year.
        assertEquals(0, preview("2025-01-01", "2025-12-31").get("blockers").size());

        var stock = opening(2026, "stock");
        stock.withArray("rows").addObject().put("code", "VT1").put("warehouse", "K1").put("account", "156")
                .put("x", 20).put("y", 2300000);
        assertTrue(one("portal_v2.opening_save_v1", stock).get("ok").asBoolean());
        move(false, "X1", "2026-01-10", 5, 0);
        var cost = preview("2026-01-01", "2026-12-31");
        assertEquals("575000", cost.get("movements").get(0).get("computedAmount").asText(), cost.toString());

        // FY19: a backdated receipt of 2025 is carried into an opening that still equals the old closing stock.
        move(true, "R1", "2025-01-03", 10, 1350000);
        move(false, "S2", "2025-02-01", 10, 0);
        apply(preview("2025-01-01", "2025-12-31"));
        assertEquals("20/2400000", nextOpening());
        // A hand-entered opening is never overwritten.
        stockOpening(2026, "19", "2185000");
        move(true, "R2", "2025-01-04", 10, 1600000);
        move(false, "S3", "2025-03-01", 10, 0);
        var conflict = preview("2025-01-01", "2025-12-31");
        assertEquals("next_year_opening_conflict", conflict.get("blockers").get(0).get("code").asText(), conflict.toString());
        assertEquals("19/2185000", nextOpening());
    }

    /** A posted stock line of VT1 in warehouse K1, marked for costing as posting does. */
    private void move(boolean in, String id, String day, int qty, long amount) throws SQLException {
        execute(("insert into public.tblchungtu_dtl_%sattu(id,mst,hdr_id,ngay_ct,%s,%s,ma_vattu,soluong,don_gia,thanh_tien) "
                + "values ('%s','%s','%s','%s','156','K1','VT1',%d,0,%d)").formatted(in ? "nhapv" : "xuatv",
                in ? "tk_no" : "tk_co", in ? "tk_no_ma_kho" : "tk_co_ma_kho", mst + id, mst, mst + id, day, qty, amount));
        execute("select portal_v2.mark_cost_dirty('" + mst + "','" + day + "','K1','VT1','156','voucher_post','" + id + "','boss')");
    }

    private String nextOpening() throws SQLException {
        return scalar("select qty::bigint||'/'||amount::bigint from portal_v2.item_opening where mst='" + mst + "' and year=2026");
    }

    private void item() throws Exception {
        workflow();
        execute("""
            insert into purchase.member(mst,uid,reviewer) values ('%1$s','boss',true);
            insert into public.tbldmtaikhoan(mst,sohieutk,ten_tk,co_chitiet,su_dung,trang_thai,chitiet_doituong,du_no_dau_ky,du_co_dau_ky)
                select '%1$s',code,code,0,1,1,0,0,0 from unnest(array['156','632']) code;
            insert into portal_v2.item_group(mst,code,name,created_by) values ('%1$s','G1','Group 1','boss');
            """.formatted(mst));
        var p = json.createObjectNode().put("mst", mst).put("uid", "boss").put("code", "VT1")
                .put("name", "Item VT1").put("groupId", "G1").put("uom", "cai").put("requestId", UUID.randomUUID().toString());
        p.putArray("accounts").add("156");
        itemId = one("portal_v2.item_create_v1", p).get("id").asText();
    }

    private void stockOpening(int year, String qty, String amount) throws Exception {
        var p = json.createObjectNode().put("mst", mst).put("uid", "boss").put("warehouse", "K1")
                .put("itemId", itemId).put("year", year);
        var balance = p.putArray("balances").addObject().put("account", "156").put("qty", qty).put("amount", amount)
                .put("confirmed", true);
        String version = scalar("select max(version) from portal_v2.item_opening where mst='" + mst + "' and year=" + year);
        if (version != null) balance.put("version", Integer.parseInt(version));
        one("portal_v2.item_opening_save_v1", p);
    }

    private JsonNode preview(String from, String to) throws Exception {
        return one("portal_v2.cost_preview_v1", json.createObjectNode().put("mst", mst).put("uid", "boss")
                .put("from", from).put("to", to));
    }

    private void apply(JsonNode preview) throws Exception {
        var params = json.createObjectNode().put("mst", mst).put("uid", "boss").put("id", preview.get("id").asText())
                .put("requestId", UUID.randomUUID().toString()).put("version", 1)
                .put("sourceVersion", preview.get("sourceVersion").asText());
        assertEquals("applied", one("portal_v2.cost_apply_v1", params).get("state").asText(), preview.toString());
    }

    private void years(int... years) throws SQLException {
        for (int year : years) {
            execute("insert into public.tbldmnamtaichinh(mst,namtc,ten_namtc,trang_thai) values ('" + mst + "'," + year
                    + ",'Năm " + year + "',1)");
        }
    }

    private void workflow() throws SQLException {
        execute("insert into purchase.unit(mst,name) values ('" + mst + "','FY') on conflict do nothing");
    }

    private void commerceUnit(String mode, String opened, String ends, boolean readOnly) throws SQLException {
        String workspace = UUID.randomUUID().toString();
        execute("insert into commerce.workspace(id,name,ends) values ('" + workspace + "','FY','" + ends + "');"
                + "insert into commerce.unit(mst,workspace,opened,mode,name,read_only) values ('" + mst + "','" + workspace
                + "','" + opened + "','" + mode + "','FY'," + readOnly + ")");
    }

    private ObjectNode addParams(int year, String today) {
        return json.createObjectNode().put("mst", mst).put("uid", "boss").put("year", year).put("today", today);
    }

    private JsonNode add(int year, String today) throws Exception {
        return one("portal_v2.unit_year_add_v1", addParams(year, today));
    }

    private ObjectNode refused(int year, String today) throws Exception {
        return fails("portal_v2.unit_year_add_v1", addParams(year, today));
    }

    private ObjectNode opening(int year, String tab) {
        var p = json.createObjectNode().put("mst", mst).put("uid", "boss").put("year", year).put("tab", tab);
        p.putArray("rows");
        return p;
    }

    private String next(String today) {
        return "select portal_v2.unit_next_year('" + mst + "','" + today + "')";
    }

    private String remind(String today) throws SQLException {
        return scalar("select portal_v2.unit_remind_year('" + mst + "','" + today + "')");
    }

    private String list() throws SQLException {
        return scalar("select string_agg(namtc::text, ',' order by namtc desc) from public.tbldmnamtaichinh where mst='" + mst + "'");
    }

    private String locks() throws SQLException {
        return scalar("select string_agg(year::text, ',' order by year) from portal_v2.opening_lock where mst='" + mst + "'");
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
        try (var st = db.prepareStatement("call " + proc + "(?::text,'fy'::refcursor)")) {
            st.setString(1, params.toString());
            st.execute();
        }
        var rows = json.createArrayNode();
        try (Statement st = db.createStatement(); ResultSet rs = st.executeQuery("fetch all from fy")) {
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
        execute("close fy");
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
