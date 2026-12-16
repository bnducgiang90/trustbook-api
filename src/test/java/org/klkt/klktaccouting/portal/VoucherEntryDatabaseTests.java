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
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/** FEAT-VOUCHER-ENTRY-01 acceptance rules against PostgreSQL. Uses only made-up data in the isolated test database. */
@ScratchDatabaseTest
class VoucherEntryDatabaseTests {
    private final ObjectMapper json = new ObjectMapper();
    private final String mst = "98" + ThreadLocalRandom.current().nextLong(10_000_000L, 99_999_999L);
    private Connection db;
    private boolean committed;

    private static Connection open() throws SQLException {
        String url = System.getenv("TB_TEST_JDBC_URL");
        assertTrue(url.matches("jdbc:postgresql://localhost:5433/trustbook_agent_test"));
        assertEquals("trustbook_agent", System.getenv("TB_TEST_DB_USER"));
        var connection = DriverManager.getConnection(url, System.getenv("TB_TEST_DB_USER"), System.getenv("TB_TEST_DB_PASSWORD"));
        connection.setAutoCommit(false);
        return connection;
    }

    @BeforeEach void start() throws Exception {
        db = open();
        execute("""
            insert into purchase.unit(mst,name) values ('%1$s','Entry');
            insert into purchase.member(mst,uid,reviewer) values ('%1$s','author',false),('%1$s','reviewer',true),('%1$s','second',true);
            insert into purchase.period(mst,month,is_open) values ('%1$s','2026-01-01',true),('%1$s','2026-02-01',true),
                ('%1$s','2027-01-01',true);
            insert into portal_v2.unit_access(mst,user_id,role) values ('%1$s','boss','manager'),('%1$s','author','accountant');
            insert into public.tbldmtaikhoan(mst,sohieutk,ten_tk,co_chitiet,su_dung,trang_thai,chitiet_doituong,du_no_dau_ky,du_co_dau_ky)
                select '%1$s',code,code,0,1,1,0,0,0 from unnest(array['1111','1121','131','1331','141','152','156','1561','1388',
                    '211','214','331','33311','3388','511','632','6422']) code;
            insert into public.tbldmkhachhang(mst,id,mst_kh_ncc,ten_congty,khach_hang,nha_cungcap,trang_thai)
                values ('%1$s','%1$s','%1$s','Entry',false,true,1);
            insert into public.tbldmvattu_hanghoa(mst,sohieutk,ma_kho,ma_nhom,ma_vattu,ten_vattu,dvt,luong_dau_ky,gia_tri_dau_ky,nam,trang_thai)
                values ('%1$s','156','K','G','A','Item','kg',10,100000,2026,1);
            """.formatted(mst));
    }

    @AfterEach void finish() throws Exception {
        if (db == null) return;
        try (Connection connection = db) {
            connection.rollback();
            if (committed) cleanup();
        }
    }

    // Concurrency tests must commit; remove every row of the throwaway unit afterwards.
    private void cleanup() throws SQLException {
        execute("""
            do $$
            declare t record;
            begin
                for pass in 1..3 loop
                    for t in select c.table_schema s, c.table_name n from information_schema.columns c
                        join information_schema.tables x using (table_schema, table_name)
                        where c.column_name='mst' and x.table_type='BASE TABLE' and c.table_schema in ('public','portal_v2','purchase') loop
                        begin
                            execute format('delete from %%I.%%I where mst=%%L', t.s, t.n, '%s');
                        exception when others then null;
                        end;
                    end loop;
                end loop;
            end $$
            """.formatted(mst));
        db.commit();
    }

    private void execute(String sql) throws SQLException {
        try (Statement statement = db.createStatement()) { statement.execute(sql); }
    }

    private String scalar(String sql) throws SQLException {
        try (Statement statement = db.createStatement(); ResultSet row = statement.executeQuery(sql)) {
            assertTrue(row.next(), sql);
            return row.getString(1);
        }
    }

    private ArrayNode call(Connection connection, String procedure, ObjectNode params) throws Exception {
        try (var statement = connection.prepareStatement("call " + procedure + "(?::text,'entry'::refcursor)")) {
            statement.setString(1, params.toString());
            statement.execute();
        }
        var rows = json.createArrayNode();
        try (Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery("fetch all from entry")) {
            var meta = result.getMetaData();
            while (result.next()) {
                var row = rows.addObject();
                for (int i = 1; i <= meta.getColumnCount(); i++) {
                    String name = meta.getColumnLabel(i), type = meta.getColumnTypeName(i), text = result.getString(i);
                    if (text == null) row.putNull(name);
                    else if (type.startsWith("json")) row.set(name, json.readTree(text));
                    else if (type.equals("bool")) row.put(name, result.getBoolean(i));
                    else if (type.equals("int4") || type.equals("int8")) row.put(name, result.getLong(i));
                    else row.put(name, text);
                }
            }
        }
        try (Statement statement = connection.createStatement()) { statement.execute("close entry"); }
        return rows;
    }

    private JsonNode one(String procedure, ObjectNode params) throws Exception {
        var rows = call(db, procedure, params);
        assertEquals(1, rows.size(), procedure);
        return rows.get(0);
    }

    /** Runs a call that must fail and returns the HTTP body the API would send, plus its SQLSTATE. */
    private ObjectNode fails(String procedure, ObjectNode params) throws Exception {
        Savepoint point = db.setSavepoint();
        SQLException error = assertThrows(SQLException.class, () -> call(db, procedure, params));
        db.rollback(point);
        var response = new VoucherErrors().database(error);
        return ((ObjectNode) response.getBody()).put("status", response.getStatusCode().value());
    }

    private ObjectNode voucher(String kind, String day, String debit, String credit, long amount) {
        var request = json.createObjectNode().put("mst", mst).put("uid", "author").put("year", day.substring(0, 4))
                .put("id", UUID.randomUUID().toString()).put("day", day).put("kind", kind).put("title", "Entry");
        var payload = request.putObject("payload").put("currency", "VND");
        payload.putObject("header").put("tenDonVi", "Buyer").put("maSoThue", "0123456789");
        payload.putArray("entries").addObject().put("debit", debit).put("credit", credit).put("amount", amount);
        return request;
    }

    private ObjectNode payment(String day) {
        return voucher("phieuchitienmat", day, "331", "1111", 100);
    }

    private ObjectNode decision(ObjectNode request, int version, String action) {
        return json.createObjectNode().put("mst", mst).put("uid", "reviewer").put("id", request.get("id").asText())
                .put("year", request.get("year").asText()).put("version", version).put("action", action).put("validReason", true)
                .put("reason", "Entry");
    }

    private JsonNode submit(ObjectNode request) throws Exception {
        return one("portal_v2.review_submit_v1", request);
    }

    private JsonNode approve(ObjectNode request) throws Exception {
        var sent = submit(request);
        return one("portal_v2.review_decide_v1", decision(request, sent.get("version").asInt(), "approve"));
    }

    private JsonNode post(ObjectNode request) throws Exception {
        var approved = approve(request);
        return one("portal_v2.review_decide_v1", decision(request, approved.get("version").asInt(), "post"));
    }

    private ObjectNode setting(String user, String numbering, String overstock, boolean pending, int version) {
        return json.createObjectNode().put("mst", mst).put("uid", user).put("numbering", numbering)
                .put("overstock", overstock).put("pending_invoice", pending).put("version", version);
    }

    private void settings(String numbering, String overstock, boolean pending) throws Exception {
        int version = one("portal_v2.voucher_setting_get_v1", json.createObjectNode().put("mst", mst).put("uid", "boss"))
                .get("version").asInt();
        one("portal_v2.voucher_setting_save_v1", setting("boss", numbering, overstock, pending, version));
    }

    // ---- kinds, settings and numbering (AC-01 to AC-05) ----

    @Test void kindCatalogMatchesTheMenu() throws Exception {
        var kinds = call(db, "portal_v2.voucher_kinds_v1", json.createObjectNode());
        assertEquals(12, kinds.size());
        var codes = new ArrayList<String>();
        kinds.forEach(k -> codes.add(k.get("code").asText()));
        assertEquals("PT,PC,NH,PN,BH,PN,LC,TT,GT,GS,PX,KH", String.join(",", codes));
        assertEquals("purchase.receipt", kinds.get(3).get("kind").asText());
        assertEquals("stockOut", kinds.get(0).get("tabs").get(0).asText());
    }

    @Test void onlyTheUnitManagerChangesSettings() throws Exception {
        var read = json.createObjectNode().put("mst", mst).put("uid", "author");
        var before = one("portal_v2.voucher_setting_get_v1", read);
        assertEquals("on_approve", before.get("numbering").asText());
        assertEquals("warn", before.get("overstock").asText());
        assertFalse(before.get("pending_invoice").asBoolean());
        assertFalse(before.get("may_edit").asBoolean());

        var denied = fails("portal_v2.voucher_setting_save_v1", setting("author", "on_create", "block", true, 0));
        assertEquals(403, denied.get("status").asInt());
        assertEquals("not_allowed", denied.get("code").asText());

        var saved = one("portal_v2.voucher_setting_save_v1", setting("boss", "on_create", "block", true, 0));
        assertEquals(1, saved.get("version").asInt());
        assertTrue(saved.get("may_edit").asBoolean());
        // The same values again, even from an older screen, return what is stored.
        assertEquals(1, one("portal_v2.voucher_setting_save_v1", setting("boss", "on_create", "block", true, 0)).get("version").asInt());
        var stale = fails("portal_v2.voucher_setting_save_v1", setting("boss", "on_approve", "block", true, 0));
        assertEquals("version_conflict", stale.get("code").asText());
        assertEquals("validation_failed",
                fails("portal_v2.voucher_setting_save_v1", setting("boss", "later", "block", true, 1)).get("code").asText());
    }

    @Test void numbersRestartEachYearByKind() throws Exception {
        assertEquals("PC27-1", approve(payment("2027-01-05")).get("voucher_number").asText());
        assertEquals("PT27-1", approve(voucher("phieuthutienmat", "2027-01-05", "1111", "131", 100)).get("voucher_number").asText());
        assertEquals("PC26-1", approve(payment("2026-01-05")).get("voucher_number").asText());
    }

    @Test void twoReviewersAtOnceGetDifferentNumbers() throws Exception {
        var first = payment("2026-01-05");
        var second = payment("2026-01-05");
        submit(first);
        submit(second);
        db.commit();
        committed = true;
        var numbers = together(first, second, "approve", 1);
        assertEquals(2, numbers.stream().map(r -> r.get("voucher_number").asText()).distinct().count());
    }

    /** Runs one decision on each voucher in two transactions that are both open before either commits. */
    private java.util.List<JsonNode> together(ObjectNode first, ObjectNode second, String action, int version) throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        var gate = new CyclicBarrier(2);
        try {
            var tasks = new ArrayList<Future<JsonNode>>();
            for (var request : new ObjectNode[]{first, second}) {
                tasks.add(pool.submit(() -> {
                    try (Connection connection = open()) {
                        gate.await(20, TimeUnit.SECONDS);
                        try {
                            var row = call(connection, "portal_v2.review_decide_v1", decision(request, version, action)).get(0);
                            Thread.sleep(300);
                            connection.commit();
                            return row;
                        } catch (SQLException error) {
                            connection.rollback();
                            return new VoucherErrors().database(error).getBody();
                        }
                    }
                }));
            }
            var results = new ArrayList<JsonNode>();
            for (var task : tasks) results.add(task.get(60, TimeUnit.SECONDS));
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test void postingGivesEveryVoucherItsOwnBookNumberAndAFailureLosesNone() throws Exception {
        assertEquals(1, post(payment("2026-01-05")).get("stt_gs").asInt());
        // Fails after the book number was taken: an asset voucher without an asset card.
        var broken = voucher("tangtaisan", "2026-01-06", "211", "331", 100);
        var approved = approve(broken);
        fails("portal_v2.review_decide_v1", decision(broken, approved.get("version").asInt(), "post"));
        assertEquals(2, post(payment("2026-01-07")).get("stt_gs").asInt());
        assertEquals("0", scalar("select count(*)-count(distinct stt_gs) from public.tblchungtu_hdr where mst='" + mst + "'"));
    }

    private ObjectNode draft(ObjectNode request, int version) {
        var draft = json.createObjectNode().put("mst", mst).put("owner", "author").put("category", "vouchers")
                .put("id", request.get("id").asText()).put("title", "Draft").put("date", request.get("day").asText())
                .put("version", version);
        var details = (ObjectNode) request.get("payload").deepCopy();
        details.put("kindKey", request.get("kind").asText());
        draft.set("details", details);
        return draft;
    }

    @Test void onCreateNumbersAtTheFirstSaveAndKeepsIt() throws Exception {
        settings("on_create", "warn", false);
        var request = payment("2026-01-05");
        assertEquals("PC26-1", one("portal_v2.work_save_v1", draft(request, 0)).get("voucher_number").asText());
        assertEquals("PC26-1", one("portal_v2.work_save_v1", draft(request, 1)).get("voucher_number").asText());
        assertTrue(call(db, "portal_v2.work_save_v1", draft(request, 0)).isEmpty());
        assertEquals("1", scalar("select count(*) from portal_v2.voucher_number_registry where mst='" + mst + "'"));
        var listed = call(db, "portal_v2.work_list_v1",
                json.createObjectNode().put("mst", mst).put("owner", "author").put("category", "vouchers"));
        assertEquals("PC26-1", listed.get(0).get("voucher_number").asText());

        var otherKind = draft(request, 2);
        ((ObjectNode) otherKind.get("details")).put("kindKey", "phieuthutienmat");
        assertEquals("number_locked", fails("portal_v2.work_save_v1", otherKind).get("code").asText());
        var otherYear = draft(request, 2).put("date", "2027-01-05");
        var locked = fails("portal_v2.work_save_v1", otherYear);
        assertEquals("number_locked", locked.get("code").asText());
        assertEquals(409, locked.get("status").asInt());

        assertEquals("PC26-1", submit(request).get("voucher_number").asText());
        assertEquals("PC26-1", one("portal_v2.review_decide_v1", decision(request, 1, "approve")).get("voucher_number").asText());
        var posted = one("portal_v2.review_decide_v1", decision(request, 2, "post"));
        assertEquals("PC26-1", scalar("select kyhieu_ct from public.tblchungtu_hdr where id='" + posted.get("header_id").asText() + "'"));
    }

    @Test void oldDraftsWithoutAKindKeyAreNumberedWhenSent() throws Exception {
        settings("on_create", "warn", false);
        var request = payment("2026-01-05");
        var old = draft(request, 0);
        ((ObjectNode) old.get("details")).remove("kindKey");
        assertTrue(one("portal_v2.work_save_v1", old).get("voucher_number").isNull());
        assertEquals("PC26-1", submit(request).get("voucher_number").asText());
    }

    @Test void purchaseReceiptIsNumberedAtTheFirstSaveWhenOnCreate() throws Exception {
        settings("on_create", "warn", false);
        UUID id = UUID.randomUUID();
        String body = """
                {"date":"2026-01-02","supplier":"%s","series":"E","invoice":"1","invoiceDate":"2026-01-02",
                 "note":"E","lines":[{"account":"156","warehouse":"K","group":"G","sku":"A","qty":1,"price":100,"vat":0}]}
                """.formatted(mst);
        scalar("select purchase.change_receipt('author','author','%s','2026-01-01','%s',0,'SAVE','%s'::jsonb,'E')"
                .formatted(mst, id, body));
        assertEquals("PN26-1", scalar("select voucher_number from purchase.receipt where id='" + id + "'"));
    }

    @Test void assetIncreaseUsesTtAndKeepsOldTsNumbers() throws Exception {
        var fresh = voucher("tangtaisan", "2027-01-05", "211", "331", 100);
        assertEquals("TT27-1", approve(fresh).get("voucher_number").asText());

        execute("""
            insert into public.tbldmtaisan(mst,sohieutk,ma_kho,ma_nhom,ma_taisan,ten_taisan,dvt,soluong_dauky,nguyengia,trang_thai)
                values ('%s','211','K','G','TS1','Asset','cai',0,0,1)
            """.formatted(mst));
        var old = voucher("tangtaisan", "2026-01-05", "211", "331", 100);
        ((ObjectNode) old.get("payload")).putArray("assets").addObject().put("code", "TS1").put("account", "211")
                .put("warehouse", "K").put("group", "G").put("entry", 1).put("quantity", 1).put("value", 100);
        execute("""
            insert into portal_v2.voucher_number_registry(mst,year,voucher_number,kind_code,source_type,source_id)
                values ('%s',2026,'TS+26-3','TS+','voucher_review','%s')
            """.formatted(mst, old.get("id").asText()));
        var posted = post(old);
        assertEquals("TS+26-3", posted.get("voucher_number").asText());
        assertEquals("TS+", scalar("select loai_chungtu from public.tblchungtu_hdr where id='" + posted.get("header_id").asText() + "'"));
    }
}
