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
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/** FEAT-BA-1712 / TASK-B4R3-BE acceptance tests against isolated trustbook_agent_test PostgreSQL. */
@ScratchDatabaseTest
class Ba1712B4r3DatabaseTests {
    private final ObjectMapper json = new ObjectMapper();
    private final String mst = "97" + ThreadLocalRandom.current().nextLong(10_000_000L, 99_999_999L);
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
            insert into purchase.unit(mst,name) values ('%1$s','B4R3');
            insert into purchase.member(mst,uid,reviewer) values
                ('%1$s','author',false),('%1$s','reviewer',true),('%1$s','signer',true),('%1$s','reopener',true);
            insert into purchase.period(mst,month,is_open) values
                ('%1$s','2026-01-01',true),('%1$s','2026-02-01',true),('%1$s','2027-01-01',true);
            insert into portal_v2.unit_access(mst,user_id,role) values
                ('%1$s','boss','manager'),('%1$s','author','accountant'),('%1$s','reviewer','accountant'),
                ('%1$s','signer','accountant'),('%1$s','reopener','accountant');
            insert into portal_v2.unit_permission(mst,user_id,permission,granted_by) values
                ('%1$s','reopener','voucher.reopen','boss');
            insert into public.tbldmtaikhoan(mst,sohieutk,ten_tk,co_chitiet,su_dung,trang_thai,chitiet_doituong,du_no_dau_ky,du_co_dau_ky)
                select '%1$s',code,code,0,1,1,0,0,0 from unnest(array['1111','1121','131','1331','141','152','156','1561','1388',
                    '211','214','331','33311','3388','511','632','6422']) code;
            insert into public.tblkhachhang_nhacungcap(mst,id,mst_kh_ncc,ten_congty,khach_hang,nha_cungcap,trang_thai,updated_by)
                values ('%1$s','SUP1','0101234567','Supplier 1',true,true,1,'test');
            insert into public.tbldmvattu_hanghoa(mst,sohieutk,ma_kho,ma_nhom,ma_vattu,ten_vattu,dvt,luong_dau_ky,gia_tri_dau_ky,nam,trang_thai)
                values ('%1$s','156','K1','G1','VT1','Vat tu 1','kg',10,100000,2026,1);
            """.formatted(mst));
    }

    @AfterEach void finish() throws Exception {
        if (db == null) return;
        try (Connection connection = db) {
            connection.rollback();
            if (committed) cleanup();
        }
    }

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
        try (Statement s = db.createStatement()) { s.execute(sql); }
    }

    private String scalar(String sql) throws SQLException {
        try (Statement s = db.createStatement(); ResultSet r = s.executeQuery(sql)) {
            assertTrue(r.next());
            return r.getString(1);
        }
    }

    private ArrayNode call(Connection conn, String proc, ObjectNode params) throws Exception {
        try (var st = conn.prepareStatement("call " + proc + "(?::text,'b4r3'::refcursor)")) {
            st.setString(1, params.toString());
            st.execute();
        }
        var rows = json.createArrayNode();
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery("fetch all from b4r3")) {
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
        try (Statement st = conn.createStatement()) { st.execute("close b4r3"); }
        return rows;
    }

    private JsonNode one(String proc, ObjectNode params) throws Exception {
        var rows = call(db, proc, params);
        assertEquals(1, rows.size(), proc);
        return rows.get(0);
    }

    private ObjectNode fails(String proc, ObjectNode params) throws Exception {
        Savepoint sp = db.setSavepoint();
        SQLException ex = assertThrows(SQLException.class, () -> call(db, proc, params));
        db.rollback(sp);
        var resp = new VoucherErrors().database(ex);
        return ((ObjectNode) resp.getBody()).put("status", resp.getStatusCode().value());
    }

    private List<String> allocAmounts(String total, int scale, String[] ids, String[] bases) throws Exception {
        var p = json.createObjectNode().put("total", total).put("scale", scale);
        var targets = p.putArray("targets");
        for (int i = 0; i < ids.length; i++) targets.addObject().put("id", ids[i]).put("base", bases[i]);
        var res = one("portal_v2.allocate_largest_remainder_v1", p).get("allocations");
        var out = new ArrayList<String>();
        res.forEach(n -> out.add(n.get("amount").asText()));
        return out;
    }

    @Test void largestRemainderMatchesR311AndR312AndIgnoresInputOrder() throws Exception {
        // R3-11: [2,1,2] and [1,0,1]
        assertEquals(List.of("2", "1", "2"), allocAmounts("5", 0, new String[]{"A", "B", "C"}, new String[]{"4", "3", "3"}));
        assertEquals(List.of("1", "0", "1"), allocAmounts("2", 0, new String[]{"A", "B", "C"}, new String[]{"11", "10", "10"}));
        // R3-12: [0,1], [0,0,1], [-2,-1,-2], all 0, VND 1.5 -> [1,1]
        assertEquals(List.of("0", "1"), allocAmounts("1", 0, new String[]{"A", "B"}, new String[]{"50", "50"}));
        assertEquals(List.of("0", "0", "1"), allocAmounts("1", 0, new String[]{"A", "B", "C"}, new String[]{"1", "1", "1"}));
        assertEquals(List.of("-2", "-1", "-2"), allocAmounts("-5", 0, new String[]{"A", "B", "C"}, new String[]{"4", "3", "3"}));
        assertEquals(List.of("0", "0"), allocAmounts("0", 0, new String[]{"A", "B"}, new String[]{"0", "0"}));
        assertEquals(List.of("1", "1"), allocAmounts("1.5", 0, new String[]{"A", "B"}, new String[]{"1", "1"}));
        // Reverse input order preserves per-ID result
        assertEquals(List.of("2", "1", "2"), allocAmounts("5", 0, new String[]{"C", "B", "A"}, new String[]{"3", "3", "4"}));
        // Zero base sum with non-zero total is blocked
        var zeroBase = json.createObjectNode().put("total", "5").put("scale", 0);
        zeroBase.putArray("targets").addObject().put("id", "A").put("base", "0");
        assertEquals(400, fails("portal_v2.allocate_largest_remainder_v1", zeroBase).get("status").asInt());
    }

    @Test void multiTargetAllocationsDetectPlusMinusCancellationAndBlockBeforeNumbering() throws Exception {
        // CT02 + CT03 + CT08: +1 / -1 deltas do NOT cancel; draft blocks BEFORE numbering
        execute("insert into portal_v2.voucher_setting(mst,numbering) values ('" + mst + "','on_create')");
        var id = UUID.randomUUID().toString();
        var details = json.createObjectNode().put("kindKey", "phieuchitienmat").put("currency", "VND").put("schemaVersion", 4);
        details.putObject("header").put("tenDonVi", "Supplier 1");
        var entries = details.putArray("entries");
        entries.addObject().put("lineId", "E1").put("debit", "156").put("credit", "1111").put("amount", 60);
        entries.addObject().put("lineId", "E2").put("debit", "156").put("credit", "1111").put("amount", 40);
        entries.addObject().put("lineId", "E3").put("debit", "1331").put("credit", "1111").put("amount", 10);
        var inv = details.putArray("invoiceIn").addObject()
                .put("tienHang", "100").put("tienThue", "10").put("tongTien", "110");
        var allocs = inv.putArray("allocations");
        // E1 gets 61 (+1), E2 gets 39 (-1): total is still 100, but BOTH targets mismatch!
        allocs.addObject().put("entryId", "E1").put("role", "goods").put("side", "debit").put("account", "156").put("amount", "61");
        allocs.addObject().put("entryId", "E2").put("role", "goods").put("side", "debit").put("account", "156").put("amount", "39");
        allocs.addObject().put("entryId", "E3").put("role", "tax_deductible").put("side", "debit").put("account", "1331").put("amount", "10");

        var saveReq = json.createObjectNode().put("mst", mst).put("owner", "author").put("category", "vouchers")
                .put("id", id).put("title", "CT02").put("date", "2026-01-10").put("version", 0);
        saveReq.set("details", details);

        var err = fails("portal_v2.work_save_v1", saveReq);
        assertEquals(400, err.get("status").asInt());
        assertEquals("validation_failed", err.get("code").asText());
        assertEquals(2, err.get("issues").size());
        assertEquals("0", scalar("select count(*) from portal_v2.voucher_number_registry where mst='" + mst + "'"));

        // Fix allocations -> saves cleanly and issues PC26-1
        ((ObjectNode) allocs.get(0)).put("amount", "60");
        ((ObjectNode) allocs.get(1)).put("amount", "40");
        var saved = one("portal_v2.work_save_v1", saveReq);
        assertEquals("PC26-1", saved.get("voucher_number").asText());

        // Legacy FE (no schemaVersion>=4) trying to strip allocations -> 409 client_upgrade_required
        var stripped = details.deepCopy();
        ((ObjectNode) stripped).remove("schemaVersion");
        ((ObjectNode) stripped.get("invoiceIn").get(0)).remove("allocations");
        var oldFe = saveReq.deepCopy().put("version", 1);
        oldFe.set("details", stripped);
        var upgradeErr = fails("portal_v2.work_save_v1", oldFe);
        assertEquals(409, upgradeErr.get("status").asInt());
        assertEquals("client_upgrade_required", upgradeErr.get("code").asText());
    }

    @Test void reopenSignedVoucherEnforcesPermissionsClearsSignatureAndRequiresIndependentResign() throws Exception {
        // CT05, CT06, R3-20
        execute("insert into public.k_users(u_id,username,email,hash_password,password,org_id,org_u_id) values ('signer','signer_u','signer@example.test','x','x',1,'org1')");
        execute("insert into portal_v2.voucher_signer(mst,uid) values ('" + mst + "','signer')");

        var id = UUID.randomUUID().toString();
        var req = json.createObjectNode().put("mst", mst).put("uid", "author").put("year", "2026")
                .put("id", id).put("day", "2026-01-15").put("kind", "phieuchitienmat").put("title", "Reopen test");
        var payload = req.putObject("payload").put("currency", "VND");
        payload.putObject("header").put("tenDonVi", "Supplier 1");
        payload.putArray("entries").addObject().put("debit", "331").put("credit", "1111").put("amount", 500);

        var submitted = one("portal_v2.review_submit_v1", req);
        assertEquals(1, submitted.get("version").asInt());

        var approved = one("portal_v2.review_decide_v1", json.createObjectNode().put("mst", mst).put("uid", "reviewer")
                .put("id", id).put("year", "2026").put("version", 1).put("action", "approve").put("validReason", true));
        assertEquals(2, approved.get("version").asInt());

        var signed = one("portal_v2.review_decide_v1", json.createObjectNode().put("mst", mst).put("uid", "signer")
                .put("id", id).put("year", "2026").put("version", 2).put("action", "sign").put("validReason", true));
        assertEquals(3, signed.get("version").asInt());
        String voucherNum = signed.get("voucher_number").asText();
        assertNotNull(voucherNum);

        // CT05: author self-reopen (even if granted voucher.reopen) is blocked
        execute("insert into portal_v2.unit_permission(mst,user_id,permission,granted_by) values ('" + mst + "','author','voucher.reopen','boss')");
        assertEquals(403, fails("portal_v2.review_reopen_v1", json.createObjectNode().put("mst", mst).put("uid", "author")
                .put("id", id).put("year", "2026").put("version", 3).put("reason", "Self").put("requestId", UUID.randomUUID().toString())).get("status").asInt());
        // Missing permission (reviewer has no voucher.reopen) is blocked
        assertEquals(403, fails("portal_v2.review_reopen_v1", json.createObjectNode().put("mst", mst).put("uid", "reviewer")
                .put("id", id).put("year", "2026").put("version", 3).put("reason", "No perm").put("requestId", UUID.randomUUID().toString())).get("status").asInt());
        // Wrong year blocked
        assertEquals(400, fails("portal_v2.review_reopen_v1", json.createObjectNode().put("mst", mst).put("uid", "reopener")
                .put("id", id).put("year", "2027").put("version", 3).put("reason", "Wrong year").put("requestId", UUID.randomUUID().toString())).get("status").asInt());

        // Valid reopen by reopener -> immutable snapshot recorded, approved_by & signed_by cleared to NULL
        String reopenReqId = UUID.randomUUID().toString();
        var reopened = one("portal_v2.review_reopen_v1", json.createObjectNode().put("mst", mst).put("uid", "reopener")
                .put("id", id).put("year", "2026").put("version", 3).put("reason", "Sửa hạch toán").put("requestId", reopenReqId));
        assertEquals("returned", reopened.get("state").asText());
        assertEquals(4, reopened.get("version").asInt());
        assertEquals(voucherNum, reopened.get("voucher_number").asText());
        assertTrue(reopened.get("requiresSignature").asBoolean());
        assertEquals("1", scalar("select count(*) from portal_v2.voucher_reopen_snapshot where mst='" + mst + "' and source_id='" + id + "'"));
        assertNull(scalar("select approved_by from portal_v2.voucher_review where mst='" + mst + "' and id='" + id + "'"));
        assertNull(scalar("select signed_by from portal_v2.voucher_review where mst='" + mst + "' and id='" + id + "'"));

        // Idempotent replay with same requestId returns identical result
        assertEquals(reopened, one("portal_v2.review_reopen_v1", json.createObjectNode().put("mst", mst).put("uid", "reopener")
                .put("id", id).put("year", "2026").put("version", 3).put("reason", "Sửa hạch toán").put("requestId", reopenReqId)));

        // Old version (3) post is rejected
        assertEquals(409, fails("portal_v2.review_decide_v1", json.createObjectNode().put("mst", mst).put("uid", "reviewer")
                .put("id", id).put("year", "2026").put("version", 3).put("action", "post").put("validReason", true)).get("status").asInt());

        // Resubmit + re-approve -> post BEFORE independent re-sign is blocked!
        one("portal_v2.review_submit_v1", req.deepCopy().put("version", 4));
        one("portal_v2.review_decide_v1", json.createObjectNode().put("mst", mst).put("uid", "reviewer")
                .put("id", id).put("year", "2026").put("version", 5).put("action", "approve").put("validReason", true));
        assertEquals(400, fails("portal_v2.review_decide_v1", json.createObjectNode().put("mst", mst).put("uid", "reviewer")
                .put("id", id).put("year", "2026").put("version", 6).put("action", "post").put("validReason", true)).get("status").asInt());

        // New independent sign on version 6 -> then post succeeds keeping same voucher number
        one("portal_v2.review_decide_v1", json.createObjectNode().put("mst", mst).put("uid", "signer")
                .put("id", id).put("year", "2026").put("version", 6).put("action", "sign").put("validReason", true));
        var posted = one("portal_v2.review_decide_v1", json.createObjectNode().put("mst", mst).put("uid", "reviewer")
                .put("id", id).put("year", "2026").put("version", 7).put("action", "post").put("validReason", true));
        assertEquals("posted", posted.get("state").asText());
        assertEquals(voucherNum, posted.get("voucher_number").asText());
    }

    @Test void theReviewListNamesTheSenderAndEveryActorOfTheUnit() throws Exception {
        // TASK-REVIEW-NAMES. The account of "signer" is deleted after signing.
        execute("insert into public.k_users(u_id,username,email,hash_password,password,org_id,org_u_id,fullname) values "
                + "('author','author_login','author@example.test','x','x',1,'org1','Người Lập'),"
                + "('reviewer','reviewer_login','reviewer@example.test','x','x',1,'org1',' '),"
                + "('reopener','reopener_login','reopener@example.test','x','x',1,'org1','Người Mở Lại'),"
                + "('signer','signer_login','signer@example.test','x','x',1,'org1','Người Ký')");
        execute("insert into portal_v2.voucher_signer(mst,uid) values ('" + mst + "','signer')");
        var id = UUID.randomUUID().toString();
        var req = json.createObjectNode().put("mst", mst).put("uid", "author").put("year", "2026")
                .put("id", id).put("day", "2026-01-15").put("kind", "phieuchitienmat").put("title", "Names");
        var payload = req.putObject("payload").put("currency", "VND");
        payload.putObject("header").put("tenDonVi", "Supplier 1");
        payload.putArray("entries").addObject().put("debit", "331").put("credit", "1111").put("amount", 500);
        one("portal_v2.review_submit_v1", req);
        var decide = json.createObjectNode().put("mst", mst).put("id", id).put("year", "2026").put("validReason", true);
        one("portal_v2.review_decide_v1", decide.deepCopy().put("uid", "reviewer").put("version", 1).put("action", "approve"));
        one("portal_v2.review_decide_v1", decide.deepCopy().put("uid", "signer").put("version", 2).put("action", "sign"));
        one("portal_v2.review_reopen_v1", json.createObjectNode().put("mst", mst).put("uid", "reopener").put("id", id)
                .put("year", "2026").put("version", 3).put("reason", "Sửa hạch toán").put("requestId", UUID.randomUUID().toString()));

        execute("delete from public.k_users where u_id='signer'");

        var queue = json.createObjectNode().put("mst", mst).put("uid", "reviewer").put("year", "2026");
        var row = one("portal_v2.review_queue_v1", queue);
        assertEquals("Người Lập", row.path("submitted_by_name").asText());
        var history = json.readTree(row.get("history").asText());
        assertEquals(4, history.size(), history.toString());
        assertEquals("author", history.get(0).get("actor").asText());
        assertEquals("Người Lập", history.get(0).path("actorName").asText());
        assertEquals("reviewer_login", history.get(1).path("actorName").asText(), "no full name: the login name");
        assertTrue(history.get(2).has("actorName") && history.get(2).get("actorName").isNull(), history.toString());
        assertFalse(history.get(0).has("reopenedByName"), history.toString());
        assertEquals("reopener", history.get(3).get("reopenedBy").asText());
        assertEquals("Người Mở Lại", history.get(3).path("actorName").asText());
        assertEquals("Người Mở Lại", history.get(3).path("reopenedByName").asText());

        // Someone who no longer belongs to the unit of the voucher is not named.
        execute("delete from portal_v2.unit_access where mst='" + mst + "' and user_id='reopener'");
        execute("delete from portal_v2.unit_permission where mst='" + mst + "' and user_id='reopener'");
        execute("delete from purchase.member where mst='" + mst + "' and uid='reopener'");
        var after = json.readTree(one("portal_v2.review_queue_v1", queue).get("history").asText()).get(3);
        assertTrue(after.get("actorName").isNull() && after.get("reopenedByName").isNull(), after.toString());
    }

    @Test void reopenVsPostRaceAllowsOnlyOneWinner() throws Exception {
        // CT07: concurrent reopen and post on approved voucher -> exactly 1 succeeds
        var id = UUID.randomUUID().toString();
        var req = json.createObjectNode().put("mst", mst).put("uid", "author").put("year", "2026")
                .put("id", id).put("day", "2026-01-12").put("kind", "phieuchitienmat").put("title", "Race");
        var payload = req.putObject("payload").put("currency", "VND");
        payload.putObject("header").put("tenDonVi", "Supplier 1");
        payload.putArray("entries").addObject().put("debit", "331").put("credit", "1111").put("amount", 200);
        one("portal_v2.review_submit_v1", req);
        one("portal_v2.review_decide_v1", json.createObjectNode().put("mst", mst).put("uid", "reviewer")
                .put("id", id).put("year", "2026").put("version", 1).put("action", "approve").put("validReason", true));
        db.commit();
        committed = true;

        var barrier = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<String> postFuture = pool.submit(() -> {
                try (Connection c = open()) {
                    barrier.await();
                    try {
                        call(c, "portal_v2.review_decide_v1", json.createObjectNode().put("mst", mst).put("uid", "reviewer")
                                .put("id", id).put("year", "2026").put("version", 2).put("action", "post").put("validReason", true));
                        c.commit();
                        return "post";
                    } catch (SQLException e) {
                        c.rollback();
                        return "fail:" + e.getSQLState();
                    }
                }
            });
            Future<String> reopenFuture = pool.submit(() -> {
                try (Connection c = open()) {
                    barrier.await();
                    try {
                        call(c, "portal_v2.review_reopen_v1", json.createObjectNode().put("mst", mst).put("uid", "reopener")
                                .put("id", id).put("year", "2026").put("version", 2).put("reason", "Race")
                                .put("requestId", UUID.randomUUID().toString()));
                        c.commit();
                        return "reopen";
                    } catch (SQLException e) {
                        c.rollback();
                        return "fail:" + e.getSQLState();
                    }
                }
            });
            String r1 = postFuture.get(15, TimeUnit.SECONDS);
            String r2 = reopenFuture.get(15, TimeUnit.SECONDS);
            assertTrue((r1.equals("post") && r2.startsWith("fail:")) || (r2.equals("reopen") && r1.startsWith("fail:")),
                    "Exactly one winner expected, got: " + r1 + " / " + r2);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test void coreDirectPostChecksValidationAndMarksCostDirty() throws Exception {
        // R3-15: C133 direct post blocks mismatched payload with 0 numbers/dirty; valid stock marks cost_dirty
        var bad = json.createObjectNode().put("mst", mst).put("uid", "author").put("year", "2026")
                .put("kind", "phieunhapvattucongcu").put("day", "2026-01-20").put("sourceId", UUID.randomUUID().toString());
        var badPayload = bad.putObject("payload").put("currency", "VND");
        badPayload.putArray("entries").addObject().put("debit", "156").put("credit", "331").put("amount", 100);
        badPayload.putArray("invoiceIn").addObject().put("tienHang", "100").put("tienThue", "10").put("tongTien", "120");
        assertEquals(400, fails("portal_v2.core_direct_prepare_v1", bad).get("status").asInt());
        assertEquals("0", scalar("select count(*) from portal_v2.voucher_number_registry where mst='" + mst + "'"));

        var good = json.createObjectNode().put("mst", mst).put("uid", "author").put("year", "2026")
                .put("kind", "phieunhapvattucongcu").put("day", "2026-01-20").put("sourceId", UUID.randomUUID().toString());
        var goodPayload = good.putObject("payload").put("currency", "VND");
        goodPayload.putArray("entries").addObject().put("debit", "156").put("credit", "331").put("amount", 100);
        goodPayload.putArray("stockIn").addObject().put("maKhoNhap", "K1").put("maVatTu", "VT1").put("tkNhap", "156").put("thanhTien", "100").put("dongHachToan", "1");
        var prepared = one("portal_v2.core_direct_prepare_v1", good);
        assertTrue(prepared.get("ok").asBoolean());
        assertEquals("PN26-1", prepared.get("voucher_number").asText());
        one("portal_v2.core_direct_finalize_v1", good.deepCopy().put("hdrId", "DIRECT-1"));
        assertEquals("1", scalar("select count(*) from portal_v2.cost_dirty where mst='" + mst + "' and item_code='VT1' and warehouse='K1'"));
    }

    @Test void purchaseReceiptReopenReturnsToDraftAndEnforcesNumberScope() throws Exception {
        // CT06, CT07, R3-20 on C003 purchase.change_v1
        String docId = UUID.randomUUID().toString();
        var draft = json.createObjectNode().put("date", "2026-01-10").put("invoiceDate", "2026-01-10")
                .put("supplier", "SUP1").put("series", "1C26T").put("invoice", "000101").put("note", "Mua hang");
        draft.putArray("lines").addObject().put("sku", "VT1").put("account", "156").put("warehouse", "K1")
                .put("group", "G1").put("qty", 2).put("price", 10000).put("vat", 10);

        var save = json.createObjectNode().put("uid", "author").put("username", "author").put("mst", mst)
                .put("month", "2026-01-01").put("id", docId).put("version", 0).put("action", "SAVE");
        save.set("draft", draft);
        assertEquals(1, one("purchase.change_v1", save).get("version").asInt());

        assertEquals(2, one("purchase.change_v1", json.createObjectNode().put("uid", "author").put("username", "author")
                .put("mst", mst).put("month", "2026-01-01").put("id", docId).put("version", 1).put("action", "SUBMIT")).get("version").asInt());
        assertEquals(3, one("purchase.change_v1", json.createObjectNode().put("uid", "reviewer").put("username", "reviewer")
                .put("mst", mst).put("month", "2026-01-01").put("id", docId).put("version", 2).put("action", "APPROVE")).get("version").asInt());

        String voucherNum = scalar("select voucher_number from purchase.receipt where id='" + docId + "'");
        assertNotNull(voucherNum);

        // Self-reopen or missing perm blocked
        assertEquals(403, fails("purchase.change_v1", json.createObjectNode().put("uid", "reviewer").put("username", "reviewer")
                .put("mst", mst).put("month", "2026-01-01").put("id", docId).put("version", 3).put("action", "REOPEN")
                .put("reason", "No perm").put("requestId", UUID.randomUUID().toString())).get("status").asInt());

        // Authorized reopener reopens -> DRAFT, version 4, keeps voucher_number, writes immutable snapshot
        String reqId = UUID.randomUUID().toString();
        assertEquals(4, one("purchase.change_v1", json.createObjectNode().put("uid", "reopener").put("username", "reopener")
                .put("mst", mst).put("month", "2026-01-01").put("id", docId).put("version", 3).put("action", "REOPEN")
                .put("reason", "Sua gia").put("requestId", reqId)).get("version").asInt());
        assertEquals("DRAFT", scalar("select status from purchase.receipt where id='" + docId + "'"));
        assertEquals(voucherNum, scalar("select voucher_number from purchase.receipt where id='" + docId + "'"));
        assertEquals("1", scalar("select count(*) from portal_v2.voucher_reopen_snapshot where source_type='purchase_receipt' and source_id='" + docId + "'"));

        // Attempting to change date to 2027 after reopen is blocked by assert_number_scope (R3-20)
        var crossYear = draft.deepCopy().put("date", "2027-01-05");
        var badSave = json.createObjectNode().put("uid", "author").put("username", "author").put("mst", mst)
                .put("month", "2026-01-01").put("id", docId).put("version", 4).put("action", "SAVE");
        badSave.set("draft", crossYear);
        assertEquals("number_locked", fails("purchase.change_v1", badSave).get("code").asText());
    }
}
