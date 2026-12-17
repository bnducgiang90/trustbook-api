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
            insert into public.tblkhachhang_nhacungcap(mst,id,mst_kh_ncc,ten_congty,khach_hang,nha_cungcap,trang_thai,updated_by)
                values ('%1$s','%1$s','%1$s','Entry',false,true,1,'test');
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

    // ---- names, account details, employees and bank accounts (AC-06 to AC-08, AC-18, AC-19) ----

    private ObjectNode header(ObjectNode request) {
        return (ObjectNode) request.get("payload").get("header");
    }

    private ObjectNode entry(ObjectNode request) {
        return (ObjectNode) request.get("payload").get("entries").get(0);
    }

    @Test void aNameIsRequiredAndOneOfTheTwoIsEnough() throws Exception {
        var request = payment("2026-01-05");
        header(request).remove("tenDonVi");
        var refused = fails("portal_v2.review_submit_v1", request);
        assertEquals(400, refused.get("status").asInt());
        assertEquals("validation_failed", refused.get("code").asText());
        assertEquals("header", refused.get("errors").get(0).get("tab").asText());
        header(request).put("tenNguoiGiaoDich", "Khách lẻ");
        assertEquals("pending", submit(request).get("state").asText());
    }

    private String employee(String unit, String code, String status, boolean isNew) throws Exception {
        var params = json.createObjectNode().put("ma", code).put("ten", "Employee " + code).put("bo_phan", "Sales")
                .put("chuc_vu", "Staff").put("trang_thai", status).put("is_new", isNew);
        params.putObject("user").put("tax_code", unit);
        return one("portal_v2.employee_save_v1", params).get("outcome").asText();
    }

    @Test void advanceAndOtherReceivablesNeedAValidDetail() throws Exception {
        assertEquals("ok", employee(mst, "NV1", "1", true));
        assertEquals("duplicate", employee(mst, "NV1", "1", true));
        assertEquals("missing", employee(mst, "NV9", "1", false));
        assertEquals("ok", employee(mst, "NV2", "0", true));
        assertEquals("ok", employee(mst + "1", "NV3", "1", true));
        var request = voucher("phieuchitienmat", "2026-01-05", "141", "1111", 100);
        var refused = fails("portal_v2.review_submit_v1", request);
        assertEquals("Dòng 1 · Chi tiết Nợ TK 141 chưa chọn nhân viên.", refused.get("message").asText());
        assertEquals("chiTietNo", refused.get("errors").get(0).get("field").asText());
        assertEquals(1, refused.get("errors").get(0).get("line").asInt());
        for (String invalid : new String[]{"NV2", "NV3"}) {
            entry(request).put("chiTietNo", invalid);
            assertEquals("validation_failed", fails("portal_v2.review_submit_v1", request).get("code").asText(), invalid);
        }
        entry(request).put("chiTietNo", "NV1");
        assertEquals("pending", submit(request).get("state").asText());

        for (String account : new String[]{"1388", "3388"}) {
            var other = voucher("phieuchitienmat", "2026-01-05", account, "1111", 100);
            var undeclared = fails("portal_v2.review_submit_v1", other);
            assertEquals("/dm-tai-khoan/quan-ly", undeclared.get("errors").get(0).get("link").asText(), account);
        }

        var accounts = call(db, "portal_v2.lookup_accounts_v1", json.createObjectNode().put("mst", mst));
        for (var account : accounts) {
            if (!"141".equals(account.get("sohieutk").asText())) continue;
            assertEquals("account_detail", account.get("detail_source").asText());
            assertEquals("employee", account.get("detail_kind").asText());
        }
        var details = call(db, "portal_v2.lookup_details_v1", json.createObjectNode().put("mst", mst).put("code", "141"));
        assertEquals(1, details.size());
        assertEquals("NV1", details.get(0).get("ma_chitiet").asText());

        var search = json.createObjectNode().put("pageSize", 1).put("page", 2);
        search.putObject("user").put("tax_code", mst);
        var page = call(db, "portal_v2.employee_search_v1", search);
        assertEquals("NV2", page.get(0).get("ma").asText());
        assertEquals(2, page.get(0).get("total").asInt());
    }

    @Test void goodsAccountsWithoutStockLinesOnlyWarn() throws Exception {
        execute("update public.tbldmtaikhoan set tk_vattu_hanghoa=1 where mst='" + mst + "' and sohieutk in ('152','1561')");
        for (var request : new ObjectNode[]{voucher("phieuchitienmat", "2026-01-05", "1561", "1111", 100),
                voucher("phieunhapvattucongcu", "2026-01-05", "1561", "331", 100)}) {
            var sent = submit(request);
            assertEquals("stock_detail_missing", sent.get("warnings").get(0).get("code").asText());
            var approved = one("portal_v2.review_decide_v1", decision(request, 1, "approve"));
            var posted = one("portal_v2.review_decide_v1", decision(request, approved.get("version").asInt(), "post"));
            assertEquals("posted", posted.get("state").asText());
            assertEquals("stock_detail_missing", posted.get("warnings").get(0).get("code").asText());
        }
        var linked = voucher("phieunhapvattucongcu", "2026-01-05", "156", "331", 100);
        ((ObjectNode) linked.get("payload")).put("schemaVersion", 3).putArray("stockIn").addObject().put("maKhoNhap", "K")
                .put("maVatTu", "A").put("tenVatTu", "Item").put("tkNhap", "156").put("tkXuat", "331").put("soLuong", 1)
                .put("donGiaBan", 100).put("dongHachToan", 1);
        assertTrue(submit(linked).get("warnings").isEmpty());
    }

    @Test void cashVouchersMayBePaidByTransfer() throws Exception {
        var request = payment("2026-01-05");
        header(request).put("hinhThucTT", "CK");
        var posted = post(request);
        assertEquals("CK", scalar("select hinhthuctt from public.tblchungtu_hdr where id='" + posted.get("header_id").asText() + "'"));
    }

    private ObjectNode profile(Object... accounts) {
        var profile = json.createObjectNode().put("mst", mst).put("mst_kh_ncc", "0123456789").put("table_code", "tbldmkhachhang")
                .put("id", "C1").put("has_email", false).put("sync_banks", true);
        var banks = profile.putArray("bank_accounts");
        for (int i = 0; i < accounts.length; i += 2) {
            banks.addObject().put("code", (String) accounts[i]).put("name", "Bank").put("active", (boolean) accounts[i + 1]);
        }
        return profile;
    }

    private ArrayNode view(String view, String status) throws Exception {
        var query = json.createObjectNode().put("view", view).put("mst", mst).put("ref", "0123456789").put("search", "")
                .put("size", 500).put("offset", 0).put("status", status);
        return call(db, "portal_v2.read_view_v1", query);
    }

    @Test void deactivatedBankAccountsStayHiddenAndPostedVouchersKeepThem() throws Exception {
        execute("""
            insert into public.tblkhachhang_nhacungcap(mst,id,mst_kh_ncc,ten_congty,tai_khoan,ngan_hang,trang_thai,khach_hang,updated_by)
                values ('%s','C1','0123456789','Buyer','001','Card bank',1,true,'test')
            """.formatted(mst));
        call(db, "portal_v2.partner_profile_sync_v1", profile("001", true, "002", true));
        var request = payment("2026-01-05");
        header(request).put("soTaiKhoan", "001").put("nganHang", "Bank");
        var posted = post(request);

        call(db, "portal_v2.partner_profile_sync_v1", profile("001", false, "002", true));
        var inUse = view("PARTNER_BANKS", "");
        assertEquals(1, inUse.size());
        assertEquals("002", inUse.get(0).get("code").asText());
        var all = view("PARTNER_BANKS", "all");
        assertEquals(2, all.size());
        assertTrue(all.toString().contains("\"active\":\"false\""));
        assertEquals("002", view("PARTNERS", "").get(0).get("bank_account").asText());

        // An older screen saves the partner again and no longer lists the hidden account.
        var old = profile("002", true);
        ((ObjectNode) old.get("bank_accounts").get(0)).remove("active");
        call(db, "portal_v2.partner_profile_sync_v1", old);
        var again = payment("2026-01-06");
        header(again).put("soTaiKhoan", "001").put("nganHang", "Bank");
        post(again);
        assertEquals("f", scalar("select active from portal_v2.partner_bank_account where mst='" + mst + "' and account_number='001'"));
        assertEquals("001", scalar("select so_tknh from public.tblchungtu_hdr where id='" + posted.get("header_id").asText() + "'"));
    }

    // ---- stock on issue (AC-09, AC-10) ----

    /** Issues quantity of item A from warehouse K, where the year opens with 10. */
    private ObjectNode issue(String day, int... quantities) {
        var request = voucher("phieuxuatvattucongcu", day, "632", "156", 100);
        var lines = ((ObjectNode) request.get("payload")).put("schemaVersion", 3).putArray("stockOut");
        for (int quantity : quantities) {
            lines.addObject().put("maKhoXuat", "K").put("maVatTu", "A").put("tenVatTu", "Item").put("tkNhap", "632")
                    .put("tkXuat", "156").put("soLuong", quantity).put("dongHachToan", 1);
        }
        return request;
    }

    private JsonNode inventory(String from, String to) throws Exception {
        var query = json.createObjectNode().put("view", "INVENTORY").put("mst", mst).put("from", from).put("to", to)
                .put("ref", "").put("search", "").put("size", 500).put("offset", 0);
        return call(db, "portal_v2.read_view_v1", query).get(0);
    }

    @Test void theBalanceOnAVoucherEqualsTheStockReport() throws Exception {
        post(issue("2026-01-05", 3));
        post(issue("2026-02-05", 2));
        var january = inventory("2026-01-31", "2026-01-31");
        assertEquals(7, january.get("closing_qty").asDouble());
        assertEquals(7, january.get("on_hand").asDouble());
        var later = issue("2026-01-31", 4, 4);
        var warning = submit(later).get("warnings").get(0);
        assertEquals("stock_short", warning.get("code").asText());
        assertEquals(1, warning.get("line").asInt());
        assertEquals("Dòng 1 · Vật tư A kho K: tồn 7, xuất 8, thiếu 1.", warning.get("message").asText());

        // An item without an opening balance counts as zero on hand and keeps an empty closing quantity.
        execute("""
            insert into public.tblchungtu_dtl_nhapvattu(id,mst,hdr_id,ngay_ct,tk_no_ma_kho,ma_vattu,ten_vattu,soluong,thanh_tien)
                values ('%1$sN','%1$s','%1$sN','2026-01-10','K','B','New',5,50)
            """.formatted(mst));
        var query = json.createObjectNode().put("view", "INVENTORY").put("mst", mst).put("from", "2026-01-31")
                .put("to", "2026-01-31").put("ref", "").put("search", "New").put("size", 500).put("offset", 0);
        var fresh = call(db, "portal_v2.read_view_v1", query).get(0);
        assertTrue(fresh.get("closing_qty").isNull());
        assertEquals(5, fresh.get("on_hand").asDouble());
    }

    private java.util.List<JsonNode> postTogether(String overstock) throws Exception {
        settings("on_approve", overstock, false);
        var first = issue("2026-01-05", 8);
        var second = issue("2026-01-05", 8);
        approve(first);
        approve(second);
        db.commit();
        committed = true;
        return together(first, second, "post", 2);
    }

    @Test void twoIssuesAtOnceCannotBothTakeTheLastStockWhenBlocking() throws Exception {
        var results = postTogether("block");
        var posted = results.stream().filter(r -> "posted".equals(r.path("state").asText())).toList();
        var refused = results.stream().filter(r -> "stock_short".equals(r.path("code").asText())).toList();
        assertEquals(1, posted.size(), results.toString());
        assertEquals(1, refused.size(), results.toString());
        assertEquals("stockOut", refused.get(0).get("errors").get(0).get("tab").asText());
        assertEquals("1", scalar("select count(*) from public.tblchungtu_dtl_xuatvattu where mst='" + mst + "'"));
        assertEquals("1", scalar("select max(stt_gs) from public.tblchungtu_hdr where mst='" + mst + "'"));
    }

    @Test void twoIssuesAtOnceBothPostWithAWarningWhenWarning() throws Exception {
        var results = postTogether("warn");
        assertTrue(results.stream().allMatch(r -> "posted".equals(r.path("state").asText())), results.toString());
        assertEquals(1, results.stream().filter(r -> !r.get("warnings").isEmpty()).count(), results.toString());
        assertEquals("2", scalar("select count(*) from public.tblchungtu_dtl_xuatvattu where mst='" + mst + "'"));
    }

    // ---- taxable goods, non-deductible tax and invoices issued later (AC-11 to AC-14, AC-24) ----

    /** Goods bought for 1,000,000 with 10% tax, received into stock. */
    private ObjectNode goods(boolean nonDeductible) {
        var request = voucher("phieunhapvattucongcu", "2026-01-05", "156", "331", 1_000_000);
        var payload = (ObjectNode) request.get("payload");
        payload.put("schemaVersion", 3);
        var line = payload.putArray("stockIn").addObject().put("maKhoNhap", "K").put("maVatTu", "A").put("tenVatTu", "Item")
                .put("tkNhap", "156").put("tkXuat", "331").put("soLuong", 1).put("donGiaBan", 1_000_000).put("dongHachToan", 1);
        var invoice = payload.putArray("invoiceIn").addObject().put("soHoaDon", "1").put("kyHieu", "C26").put("ngayHoaDon", "2026-01-05")
                .put("maSoThue", "0123456789").put("nguoiMuaBan", "Seller").put("tienHang", 1_000_000).put("thueSuat", 10)
                .put("tienThue", 100_000).put("tongTien", 1_100_000).put("tkThueDauVao", "1331").put("hangHoaChiuThue", "10%");
        if (nonDeductible) {
            invoice.put("khongKhauTru", true);
            line.put("thueKhongKhauTru", 100_000);
        } else {
            ((com.fasterxml.jackson.databind.node.ArrayNode) payload.get("entries")).addObject()
                    .put("debit", "1331").put("credit", "331").put("amount", 100_000);
        }
        return request;
    }

    private void resend(ObjectNode request, int version) throws Exception {
        one("portal_v2.review_decide_v1", decision(request, version, "return"));
    }

    private JsonNode vat() throws Exception {
        var query = json.createObjectNode().put("view", "VAT").put("mst", mst).put("from", "2026-01-01").put("to", "2026-12-31")
                .put("ref", "").put("search", "").put("size", 500).put("offset", 0);
        for (var row : call(db, "portal_v2.read_view_v1", query)) if ("Mua vào".equals(row.get("kind").asText())) return row;
        return null;
    }

    @Test void nonDeductibleTaxBecomesPartOfTheGoodsHoweverOftenItIsToggled() throws Exception {
        var request = goods(true);
        submit(request);
        resend(request, 1);
        var unmarked = goods(false).put("id", request.get("id").asText());
        submit(unmarked);
        resend(request, 3);
        var posted = post(goods(true).put("id", request.get("id").asText()));
        String header = posted.get("header_id").asText();
        assertEquals("0", scalar("select count(*) from public.tblchungtu_dtl_hachtoan where hdr_id='" + header + "' and tk_no like '133%'"));
        assertEquals("1100000", scalar("select trim_scale(sum(so_tien))::text from public.tblchungtu_dtl_hachtoan where hdr_id='" + header + "'"));
        assertEquals("1100000", scalar("select trim_scale(sum(thanh_tien))::text from public.tblchungtu_dtl_nhapvattu where hdr_id='" + header + "'"));
        assertEquals("t|32", scalar("select concat_ws('|',khong_khau_tru,ma_loai_thuesuat) from public.tblchungtu_dtl_hoadon where hdr_id='" + header + "'"));
        // [24] keeps all input tax, [25] only what can be deducted.
        var declared = vat();
        assertEquals(100_000, declared.get("tax").asDouble());
        assertEquals(0, declared.get("deductible_tax").asDouble());
    }

    @Test void theAllocationMustMatchTheMarkedTaxInAnyCurrency() throws Exception {
        var request = voucher("phieuchitienmat", "2026-01-05", "6422", "1111", 1);
        var payload = (ObjectNode) request.get("payload");
        payload.put("currency", "USD").put("rate", 25000);
        var lines = payload.putArray("entries");
        for (String part : new String[]{"3.33", "3.33", "3.33"}) {
            lines.addObject().put("debit", "6422").put("credit", "1111").put("amount", 33.33).put("thueKhongKhauTru", part);
        }
        payload.putArray("invoiceIn").addObject().put("soHoaDon", "2").put("kyHieu", "C26").put("ngayHoaDon", "2026-01-05")
                .put("maSoThue", "0123456789").put("nguoiMuaBan", "Seller").put("tienHang", 99.99).put("thueSuat", 10)
                .put("tienThue", 10.00).put("tongTien", 109.99).put("khongKhauTru", true);
        var refused = fails("portal_v2.review_submit_v1", request);
        assertEquals("invoiceIn", refused.get("errors").get(0).get("tab").asText());
        ((ObjectNode) lines.get(2)).put("thueKhongKhauTru", "3.34");
        var posted = post(request);
        String header = posted.get("header_id").asText();
        assertEquals("2749750", scalar("select trim_scale(sum(so_tien))::text from public.tblchungtu_dtl_hachtoan where hdr_id='" + header + "'"));
    }

    private ObjectNode sale(String number) {
        var request = voucher("banhangthutiensau", "2026-01-05", "131", "511", 100);
        var line = ((ObjectNode) request.get("payload")).putArray("invoiceOut").addObject().put("nguoiMuaBan", "Retail")
                .put("tienHang", 100).put("thueSuat", 10).put("tienThue", 10).put("tongTien", 110).put("hangHoaChiuThue", "32");
        if (number != null) line.put("soHoaDon", number).put("kyHieu", "C26").put("ngayHoaDon", "2026-01-05").put("maSoThue", "0123456789");
        return request;
    }

    private ObjectNode invoice(ObjectNode request, String user, int version, String number, String day, String reason) {
        return json.createObjectNode().put("mst", mst).put("uid", user).put("year", 2026).put("id", request.get("id").asText())
                .put("version", version).put("line", 1).put("mauHoaDon", "1").put("kyHieu", "C26").put("soHoaDon", number)
                .put("ngayHoaDon", day).put("maTraCuu", "").put("reason", reason);
    }

    @Test void withoutThePendingSettingASaleNeedsItsInvoiceNumber() throws Exception {
        var request = sale(null);
        var approved = approve(request);
        assertEquals("validation_failed", fails("portal_v2.review_decide_v1",
                decision(request, approved.get("version").asInt(), "post")).get("code").asText());
    }

    @Test void thePendingInvoiceIsFilledInLaterWithoutTouchingMoneyDateOrNumber() throws Exception {
        settings("on_approve", "warn", true);
        var request = sale(null);
        assertEquals("pending", submit(request).get("invoice_status").asText());
        one("portal_v2.review_decide_v1", decision(request, 1, "approve"));
        var posted = one("portal_v2.review_decide_v1", decision(request, 2, "post"));
        String header = posted.get("header_id").asText();
        String before = scalar("select concat_ws('|',ngay_ct,stt_gs,kyhieu_ct) from public.tblchungtu_hdr where id='" + header + "'");
        String money = scalar("select concat_ws('|',ngay_ct,tien_hang,thue,tongtien) from public.tblchungtu_dtl_hoadon_banra where hdr_id='" + header + "'");

        var filled = one("portal_v2.review_invoice_v1", invoice(request, "author", 3, "125", "2026-02-10", ""));
        assertEquals(4, filled.get("version").asInt());
        assertEquals("issued", filled.get("invoice_status").asText());
        assertEquals("125", filled.get("invoice_lines").get(0).get("soHoaDon").asText());
        assertEquals(before, scalar("select concat_ws('|',ngay_ct,stt_gs,kyhieu_ct) from public.tblchungtu_hdr where id='" + header + "'"));
        assertEquals(money, scalar("select concat_ws('|',ngay_ct,tien_hang,thue,tongtien) from public.tblchungtu_dtl_hoadon_banra where hdr_id='" + header + "'"));

        // The same values again, even with the old version, return the stored result.
        assertEquals(4, one("portal_v2.review_invoice_v1", invoice(request, "author", 3, "125", "2026-02-10", "")).get("version").asInt());
        var author = fails("portal_v2.review_invoice_v1", invoice(request, "author", 4, "126", "2026-02-10", "typo"));
        assertEquals(403, author.get("status").asInt());
        assertEquals("validation_failed",
                fails("portal_v2.review_invoice_v1", invoice(request, "reviewer", 4, "126", "2026-02-10", "")).get("code").asText());
        assertEquals("version_conflict",
                fails("portal_v2.review_invoice_v1", invoice(request, "reviewer", 3, "126", "2026-02-10", "typo")).get("code").asText());
        assertEquals("not_found",
                fails("portal_v2.review_invoice_v1", invoice(request, "stranger", 4, "126", "2026-02-10", "typo")).get("code").asText());

        execute("insert into portal_v2.period_lock(mst,month,locked_by) values ('" + mst + "','2026-02-01','boss')");
        var locked = fails("portal_v2.review_invoice_v1", invoice(request, "reviewer", 4, "126", "2026-02-10", "typo"));
        assertEquals("period_locked", locked.get("code").asText());
        execute("delete from portal_v2.period_lock where mst='" + mst + "'");
        assertEquals(5, one("portal_v2.review_invoice_v1", invoice(request, "reviewer", 4, "126", "2026-02-10", "typo")).get("version").asInt());

        // Another sale cannot take the same series, number and year.
        var other = sale(null);
        other.put("id", UUID.randomUUID().toString());
        var second = post(other);
        var duplicate = fails("portal_v2.review_invoice_v1", invoice(other, "author", second.get("version").asInt(), "126", "2026-03-01", ""));
        assertEquals("invoice_duplicate", duplicate.get("code").asText());
        assertEquals(409, duplicate.get("status").asInt());
    }

    @Test void anInvoiceRecordedAtPostingCannotBeReplaced() throws Exception {
        var request = sale("9");
        var posted = post(request);
        var refused = fails("portal_v2.review_invoice_v1",
                invoice(request, "reviewer", posted.get("version").asInt(), "10", "2026-01-05", "typo"));
        assertEquals("invoice_already_issued", refused.get("code").asText());
    }

    // ---- list and menu counts, resending, speed and upgrade (AC-15, AC-16, AC-20 to AC-23) ----

    private ObjectNode listQuery(String user) {
        return json.createObjectNode().put("mst", mst).put("uid", user).put("from", "2026-01-01").put("to", "2026-12-31")
                .put("search", "").put("ref", "").put("size", 500).put("offset", 0);
    }

    private long total(String user, String... filters) throws Exception {
        var query = listQuery(user);
        for (int i = 0; i < filters.length; i += 2) query.put(filters[i], filters[i + 1]);
        return call(db, "portal_v2.voucher_list_v1", query).get(0).get("total").asLong();
    }

    private JsonNode counts(String user, String kind, String... filters) throws Exception {
        var query = listQuery(user);
        for (int i = 0; i < filters.length; i += 2) query.put(filters[i], filters[i + 1]);
        for (var row : call(db, "portal_v2.voucher_counts_v1", query)) if (kind.equals(row.get("kind").asText())) return row;
        return fail("no count row " + kind);
    }

    @Test void menuCountsMatchTheListAndAVoucherShowsOnce() throws Exception {
        var sent = payment("2026-01-05");
        one("portal_v2.work_save_v1", draft(sent, 0));
        submit(sent);
        var unsent = payment("2026-01-06");
        one("portal_v2.work_save_v1", draft(unsent, 0));
        post(voucher("phieuthutienmat", "2026-01-07", "1111", "131", 250));
        // A posted voucher from before the menu existed, of a type no menu item covers.
        execute("""
            insert into public.tblchungtu_hdr(id,mst,kyhieu_ct,stt_gs,loai_chungtu,ngay_ct,noi_dung)
                values ('%1$sX','%1$s','XX-1',90,'XX','2026-01-08','Old')
            """.formatted(mst));

        var all = counts("author", "all");
        assertEquals(4, all.get("total").asLong());
        assertEquals(1, all.get("draft").asLong());
        assertEquals(1, all.get("pending").asLong());
        assertEquals(2, all.get("posted").asLong());
        long sum = 0;
        var rows = call(db, "portal_v2.voucher_counts_v1", listQuery("author"));
        assertEquals(13, rows.size());
        for (var row : rows) {
            if ("all".equals(row.get("kind").asText())) continue;
            sum += row.get("total").asLong();
            assertEquals(row.get("total").asLong(), total("author", "kind", row.get("kind").asText()), row.get("kind").asText());
        }
        assertEquals(all.get("total").asLong(), sum + 1);
        assertEquals(all.get("total").asLong(), total("author"));
        for (String[] filter : new String[][]{{"approval", "draft"}, {"posting", "posted"}, {"search", "buyer"}}) {
            assertEquals(counts("author", "all", filter).get("total").asLong(), total("author", filter), filter[0]);
        }

        var listed = call(db, "portal_v2.voucher_list_v1", listQuery("author").put("ref", sent.get("id").asText()));
        assertEquals(1, listed.size());
        assertEquals("review", listed.get(0).get("source").asText());
        assertEquals("pending", listed.get(0).get("approval").asText());
        assertEquals("100", listed.get(0).get("amount").asText());
        assertTrue(listed.get(0).get("mine").asBoolean());

        // A reviewer sees what was sent, never somebody else's draft; an outsider only the books.
        assertEquals(3, total("reviewer"));
        assertEquals(0, counts("reviewer", "all").get("draft").asLong());
        assertEquals(0, total("reviewer", "approval", "draft"));
        assertEquals(2, total("outsider"));
    }

    @Test void draftAmountsAreInDongOrLeftBlank() throws Exception {
        String amount = "select portal_v2.draft_amount('%s'::jsonb)::text";
        assertEquals("50001", scalar(amount.formatted(
                "{\"currency\":\"USD\",\"rate\":\"25.000,5\",\"entries\":[{\"debit\":\"1111\",\"amount\":\"2\"},{}]}")));
        assertNull(scalar(amount.formatted("{\"entries\":[{\"debit\":\"1111\",\"amount\":\"\"}]}")));
        assertNull(scalar(amount.formatted("{}")));
    }

    @Test void resendingGetsTheEarlierAnswer() throws Exception {
        var request = payment("2026-01-05");
        submit(request);
        assertEquals(1, submit(request).get("version").asInt());
        var changed = request.deepCopy();
        changed.put("title", "Changed");
        assertEquals("version_conflict", fails("portal_v2.review_submit_v1", changed).get("code").asText());

        var returned = one("portal_v2.review_decide_v1", decision(request, 1, "return"));
        assertEquals(returned, one("portal_v2.review_decide_v1", decision(request, 1, "return")));
        var late = request.deepCopy().put("version", 1);
        var conflict = fails("portal_v2.review_submit_v1", late);
        assertEquals(409, conflict.get("status").asInt());
        assertEquals("version_conflict", conflict.get("code").asText());

        var again = request.deepCopy().put("version", 2);
        assertEquals(3, submit(again).get("version").asInt());
        var approved = one("portal_v2.review_decide_v1", decision(request, 3, "approve"));
        var posted = one("portal_v2.review_decide_v1", decision(request, approved.get("version").asInt(), "post"));
        var resent = submit(again);
        assertEquals("posted", resent.get("state").asText());
        assertEquals(posted.get("header_id"), resent.get("header_id"));
        assertEquals("1", scalar("select count(*) from public.tblchungtu_hdr where mst='" + mst + "'"));
    }

    @Test void theCurrentScreensStillWork() throws Exception {
        // Exactly what the released frontend sends: no kind key, version or other new field.
        var cash = payment("2026-01-05");
        var sale = voucher("banhangthutiensau", "2026-01-05", "131", "511", 100);
        ((ObjectNode) sale.get("payload")).putArray("invoiceOut").addObject().put("soHoaDon", "7").put("kyHieu", "C26")
                .put("ngayHoaDon", "2026-01-05").put("maSoThue", "0123456789").put("nguoiMuaBan", "Buyer").put("tienHang", 100)
                .put("thueSuat", 10).put("tienThue", 10).put("tongTien", 110);
        for (var request : new ObjectNode[]{cash, sale}) {
            var old = draft(request, 0);
            ((ObjectNode) old.get("details")).remove("kindKey");
            one("portal_v2.work_save_v1", old);
            assertEquals("posted", post(request).get("state").asText());
        }
    }

    @Test void twentyThousandVouchersListAndCountWithinASecond() throws Exception {
        execute("""
            create temp table bulk on commit drop as
                select n, gen_random_uuid() as id, date '2026-01-01' + (n %% 360) as day from generate_series(1,20000) n;
            insert into public.tblchungtu_hdr(id,mst,kyhieu_ct,stt_gs,loai_chungtu,ngay_ct,noi_dung,ten_donvi)
                select '%1$sP'||n,'%1$s','PC26-'||n,n,'PC',day,'Bulk','Buyer' from bulk where n<=15000;
            insert into public.tblchungtu_dtl_hachtoan(id,mst,hdr_id,ngay_ct,dong_ct,tk_no,tk_co,so_tien)
                select '%1$sD'||n,'%1$s','%1$sP'||n,day,1,'331','1111',100 from bulk where n<=15000;
            insert into portal_v2.voucher_review(mst,id,author,day,kind,title,payload,state,version,history,header_id)
                select '%1$s',id,'author',day,'phieuchitienmat','Bulk','{"header":{"tenDonVi":"Buyer"},"entries":[{"amount":100}]}',
                    'posted',3,'[]','%1$sP'||n from bulk where n<=10000;
            insert into portal_v2.work_item(mst,owner_id,category,item_id,title,work_date,details)
                select '%1$s','author','vouchers',id,'Bulk',day,'{"kindKey":"phieuchitienmat","entries":[{"debit":"331","amount":"100"}]}'
                from bulk where n>15000;
            analyze public.tblchungtu_hdr; analyze public.tblchungtu_dtl_hachtoan; analyze portal_v2.voucher_review;
            analyze portal_v2.work_item
            """.formatted(mst));
        var query = listQuery("author").put("size", 25);
        long start = System.nanoTime();
        var page = call(db, "portal_v2.voucher_list_v1", query);
        long listMillis = (System.nanoTime() - start) / 1_000_000;
        start = System.nanoTime();
        var all = counts("author", "all");
        long countMillis = (System.nanoTime() - start) / 1_000_000;
        System.out.println("AC-22 voucher_list " + listMillis + " ms, voucher_counts " + countMillis + " ms");
        for (int run = 0; run < 7; run++) {
            start = System.nanoTime();
            call(db, "portal_v2.voucher_list_v1", query);
            counts("author", "all");
            long both = (System.nanoTime() - start) / 1_000_000;
            assertTrue(both < 2000, "run " + run + " took " + both);
        }
        assertEquals(20_000, page.get(0).get("total").asLong());
        assertEquals(20_000, all.get("total").asLong());
        assertTrue(listMillis < 1000, "list " + listMillis);
        assertTrue(countMillis < 1000, "counts " + countMillis);
    }

    private void migrate(String file) throws Exception {
        String sql = java.nio.file.Files.readString(java.nio.file.Path.of("src/main/resources/db", file + ".sql"))
                .replaceAll("(?im)^(BEGIN|COMMIT);[ \\t]*\\r?$", "")
                .replace(":\"app_role\"", "CURRENT_USER"); // the rollback script names the application role; this connection is rolled back
        execute(sql);
    }

    private String definitions() throws SQLException {
        return scalar("""
            select md5(string_agg(pg_get_functiondef(p.oid), '' order by p.oid::regprocedure::text))
            from pg_proc p join pg_namespace n on n.oid=p.pronamespace where n.nspname in ('portal_v2','purchase','commerce')
            """);
    }

    @Test void theUpgradeRepeatsAndRollsBackKeepingData() throws Exception {
        settings("on_create", "block", true);
        var request = payment("2026-01-05");
        one("portal_v2.work_save_v1", draft(request, 0));
        var files = new String[]{"portal-voucher-data-v1", "portal-voucher-entry-v1", "portal-voucher-numbering-v1",
                "portal-review-v1", "portal-work-v1", "portal-read-v1", "portal-lookup-v1", "commerce-book-v1"};
        for (var file : files) migrate(file);
        String upgraded = definitions();
        for (var file : files) migrate(file);
        assertEquals(upgraded, definitions());

        migrate("rollback/portal-voucher-entry-v1-rollback");
        assertEquals("0", scalar("select count(*) from pg_proc where proname in ('voucher_list_v1','review_invoice_v1','fail')"));
        assertEquals("0", scalar("select count(*) from pg_proc where proname in ('review_submit_v1','work_save_v1','post_voucher') "
                + "and prosrc like '%assert_number_scope%'"));
        assertEquals("on_create", scalar("select numbering from portal_v2.voucher_setting where mst='" + mst + "'"));
        assertEquals("PC26-1", scalar("select voucher_number from portal_v2.voucher_number_registry where mst='" + mst + "'"));
        for (var file : files) migrate(file);
        assertEquals(upgraded, definitions());
    }
}
