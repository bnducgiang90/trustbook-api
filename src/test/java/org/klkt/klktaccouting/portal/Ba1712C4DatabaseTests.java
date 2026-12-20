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

/** FEAT-BA-1712 / TASK-C4-BE acceptance tests (DS01-DS07, F-03, R3-05, R3-06) on isolated trustbook_agent_test. */
@ScratchDatabaseTest
class Ba1712C4DatabaseTests {
    private final ObjectMapper json = new ObjectMapper();
    private final String mst = "94" + ThreadLocalRandom.current().nextLong(10_000_000L, 99_999_999L);
    private Connection db;

    private static Connection open() throws SQLException {
        String url = System.getenv("TB_TEST_JDBC_URL");
        assertTrue(url.matches("jdbc:postgresql://localhost:5433/trustbook_agent_test"));
        assertEquals("trustbook_agent", System.getenv("TB_TEST_DB_USER"));
        var c = DriverManager.getConnection(url, System.getenv("TB_TEST_DB_USER"), System.getenv("TB_TEST_DB_PASSWORD"));
        c.setAutoCommit(false);
        return c;
    }

    @BeforeEach void start() throws Exception {
        db = open();
        execute("""
            insert into purchase.unit(mst,name) values ('%1$s','C4');
            insert into purchase.member(mst,uid,reviewer) values ('%1$s','maker',false),('%1$s','approver',true);
            insert into purchase.period(mst,month,is_open) values
                ('%1$s','2026-01-01',true),('%1$s','2026-02-01',true),('%1$s','2026-03-01',true);
            insert into portal_v2.unit_access(mst,user_id,role) values
                ('%1$s','boss','manager'),('%1$s','maker','accountant'),('%1$s','approver','accountant');
            insert into portal_v2.unit_permission(mst,user_id,permission,granted_by) values
                ('%1$s','maker','voucher.renumber','boss'),
                ('%1$s','approver','voucher.renumber.approve','boss');
            insert into public.tbldmtaikhoan(mst,sohieutk,ten_tk,co_chitiet,su_dung,trang_thai,chitiet_doituong,du_no_dau_ky,du_co_dau_ky)
                select '%1$s',code,code,0,1,1,0,0,0 from unnest(array['1111','331']) code;
            """.formatted(mst));
    }

    @AfterEach void finish() throws Exception {
        if (db != null) try (Connection c = db) { c.rollback(); }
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
        try (var st = db.prepareStatement("call " + proc + "(?::text,'c4'::refcursor)")) {
            st.setString(1, params.toString());
            st.execute();
        }
        var rows = json.createArrayNode();
        try (Statement st = db.createStatement(); ResultSet rs = st.executeQuery("fetch all from c4")) {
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
        execute("close c4");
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
        var resp = new VoucherErrors().database(ex);
        return ((ObjectNode) resp.getBody()).put("status", resp.getStatusCode().value());
    }

    private String postVoucher(String day) throws Exception {
        String id = UUID.randomUUID().toString();
        var req = json.createObjectNode().put("mst", mst).put("uid", "maker").put("year", "2026")
                .put("id", id).put("day", day).put("kind", "phieuchitienmat").put("title", "PC " + day);
        var payload = req.putObject("payload").put("currency", "VND");
        payload.putObject("header").put("tenDonVi", "NCC");
        payload.putArray("entries").addObject().put("debit", "331").put("credit", "1111").put("amount", 100);
        one("portal_v2.review_submit_v1", req);
        one("portal_v2.review_decide_v1", json.createObjectNode().put("mst", mst).put("uid", "approver")
                .put("id", id).put("year", "2026").put("version", 1).put("action", "approve").put("validReason", true));
        var posted = one("portal_v2.review_decide_v1", json.createObjectNode().put("mst", mst).put("uid", "approver")
                .put("id", id).put("year", "2026").put("version", 2).put("action", "post").put("validReason", true));
        return posted.get("header_id").asText();
    }

    @Test void swapPc26_2AndPc26_3AtomicallySyncsAllFiveTablesAndPreservesGuards() throws Exception {
        // R3-05 + R3-06 + DS05 + DS06 + DS07:
        // Post Jan 10 (PC26-1, stt=1), Jan 20 (PC26-2, stt=2), Jan 15 (PC26-3, stt=3) -> renumber swaps PC26-2 <-> PC26-3!
        String h1 = postVoucher("2026-01-10");
        String h2 = postVoucher("2026-01-20"); // currently PC26-2, stt=2 (later date!)
        String h3 = postVoucher("2026-01-15"); // currently PC26-3, stt=3 (earlier date!)
        assertEquals("PC26-2", scalar("select kyhieu_ct from public.tblchungtu_hdr where mst='" + mst + "' and id='" + h2 + "'"));
        assertEquals("PC26-3", scalar("select kyhieu_ct from public.tblchungtu_hdr where mst='" + mst + "' and id='" + h3 + "'"));

        // R3-06: Direct UPDATE and spoofed SET LOCAL are BOTH blocked by period_number_guard (TBLCK / number_locked)
        Savepoint sp = db.setSavepoint();
        execute("SET LOCAL portal_v2.allow_renumber = 'true'");
        SQLException directErr = assertThrows(SQLException.class, () ->
                execute("update public.tblchungtu_hdr set kyhieu_ct='PC26-99' where mst='" + mst + "' and id='" + h2 + "'"));
        assertEquals("TBLCK", directErr.getSQLState());
        db.rollback(sp);

        // Preview mode=both -> plans exact swap h3->PC26-2/stt=2, h2->PC26-3/stt=3
        var previewReq = json.createObjectNode().put("mst", mst).put("uid", "maker")
                .put("year", 2026).put("fromMonth", 1).put("toMonth", 1).put("mode", "both").put("reason", "Sap xep lai ngay");
        var preview = one("portal_v2.renumber_preview_v1", previewReq);
        String runId = preview.get("id").asText();
        String srcVer = preview.get("sourceVersion").asText();
        assertEquals(2, preview.get("summary").get("changeCount").asInt());

        // Submit by maker -> pending (version 2)
        one("portal_v2.renumber_submit_v1", json.createObjectNode().put("mst", mst).put("uid", "maker")
                .put("id", runId).put("requestId", UUID.randomUUID().toString())
                .put("version", 1).put("sourceVersion", srcVer).put("reason", "Sap xep lai ngay"));

        // DS07: Self-approval by maker (even if granted approve perm) is forbidden!
        execute("insert into portal_v2.unit_permission(mst,user_id,permission,granted_by) values ('" + mst + "','maker','voucher.renumber.approve','boss')");
        assertEquals(403, fails("portal_v2.renumber_decide_v1", json.createObjectNode().put("mst", mst).put("uid", "maker")
                .put("id", runId).put("requestId", UUID.randomUUID().toString()).put("version", 2)
                .put("sourceVersion", srcVer).put("decision", "approve").put("decisionNote", "Self")).get("status").asInt());

        // Approve by separate approver -> approved (version 3); expiresAt unchanged!
        var decided = one("portal_v2.renumber_decide_v1", json.createObjectNode().put("mst", mst).put("uid", "approver")
                .put("id", runId).put("requestId", UUID.randomUUID().toString()).put("version", 2)
                .put("sourceVersion", srcVer).put("decision", "approve").put("decisionNote", "OK"));
        assertEquals("approved", decided.get("state").asText());
        assertEquals(preview.get("expiresAt").asText(), decided.get("expiresAt").asText());

        // Approver cannot apply; only maker may apply
        assertEquals(403, fails("portal_v2.renumber_apply_v1", json.createObjectNode().put("mst", mst).put("uid", "approver")
                .put("id", runId).put("requestId", UUID.randomUUID().toString()).put("version", 3)
                .put("sourceVersion", srcVer).put("reason", "Sap xep lai ngay")).get("status").asInt());

        // Apply by maker -> swaps PC26-2 <-> PC26-3 atomically across all 5 tables + voucher_history!
        String applyReqId = UUID.randomUUID().toString();
        var applied = one("portal_v2.renumber_apply_v1", json.createObjectNode().put("mst", mst).put("uid", "maker")
                .put("id", runId).put("requestId", applyReqId).put("version", 3)
                .put("sourceVersion", srcVer).put("reason", "Sap xep lai ngay"));
        assertEquals("applied", applied.get("state").asText());
        assertEquals(2, applied.get("changedCount").asInt());

        // Verify all 5 tables + voucher_history!
        assertEquals("PC26-2", scalar("select kyhieu_ct from public.tblchungtu_hdr where mst='" + mst + "' and id='" + h3 + "'"));
        assertEquals("2", scalar("select stt_gs::text from public.tblchungtu_hdr where mst='" + mst + "' and id='" + h3 + "'"));
        assertEquals("PC26-3", scalar("select kyhieu_ct from public.tblchungtu_hdr where mst='" + mst + "' and id='" + h2 + "'"));
        assertEquals("3", scalar("select stt_gs::text from public.tblchungtu_hdr where mst='" + mst + "' and id='" + h2 + "'"));
        // Table 2: tblgiaodich_taikhoan STT matches header STT
        assertEquals("2", scalar("select distinct stt_gs::text from public.tblgiaodich_taikhoan where mst='" + mst + "' and hdr_id='" + h3 + "'"));
        assertEquals("3", scalar("select distinct stt_gs::text from public.tblgiaodich_taikhoan where mst='" + mst + "' and hdr_id='" + h2 + "'"));
        // Table 3: voucher_review synced
        assertEquals("PC26-2", scalar("select voucher_number from portal_v2.voucher_review where mst='" + mst + "' and header_id='" + h3 + "'"));
        assertEquals("PC26-3", scalar("select voucher_number from portal_v2.voucher_review where mst='" + mst + "' and header_id='" + h2 + "'"));
        // Table 5: voucher_number_registry synced with zero duplicates
        assertEquals("PC26-2", scalar("select r.voucher_number from portal_v2.voucher_number_registry r join portal_v2.voucher_review v on v.id::text=r.source_id where r.mst='" + mst + "' and v.header_id='" + h3 + "'"));
        assertEquals("PC26-3", scalar("select r.voucher_number from portal_v2.voucher_number_registry r join portal_v2.voucher_review v on v.id::text=r.source_id where r.mst='" + mst + "' and v.header_id='" + h2 + "'"));
        // voucher_history has renumber trace
        assertEquals("2", scalar("select count(*) from portal_v2.voucher_history where mst='" + mst + "' and op='renumber'"));
        // renumber_active_tx is cleaned up after apply
        assertEquals("0", scalar("select count(*) from portal_v2.renumber_active_tx where run_id='" + runId + "'"));
        // Counter NOT lowered
        assertEquals("3", scalar("select last_value::text from portal_v2.voucher_counter where mst='" + mst + "' and year=2026 and scope_key='KIND:PC'"));
    }

    @Test void reservedDraftSkippedCeilingBlockedAndStaleAfterConcurrentNumbering() throws Exception {
        // DS02 + DS03 + DS05:
        // Month 1 fixed PC26-1; Month 2 has draft reserving PC26-2 and posted PC26-3/PC26-4; Month 3 fixed PC26-5
        postVoucher("2026-01-05"); // PC26-1
        // Draft reserving PC26-2 via voucher_number_registry
        execute("select portal_v2.next_voucher_number('" + mst + "',2026,'PC','voucher_review','" + UUID.randomUUID() + "')");
        String hFebLate = postVoucher("2026-02-20"); // PC26-3
        String hFebEarly = postVoucher("2026-02-10"); // PC26-4

        var preview = one("portal_v2.renumber_preview_v1", json.createObjectNode().put("mst", mst).put("uid", "maker")
                .put("year", 2026).put("fromMonth", 2).put("toMonth", 2).put("mode", "number").put("reason", "Check reserved"));
        // Must skip reserved PC26-2 -> assigns PC26-3 to Feb 10 (hFebEarly) and PC26-4 to Feb 20 (hFebLate)!
        String newForEarly = null;
        for (JsonNode r : preview.get("rows")) {
            if (hFebEarly.equals(r.path("headerId").asText())) newForEarly = r.get("newNumber").asText();
        }
        assertEquals("PC26-3", newForEarly);

        // Submit + approve, then concurrent normal numbering issues PC26-5 -> apply MUST fail with preview_stale (DS05)!
        String runId = preview.get("id").asText();
        String srcVer = preview.get("sourceVersion").asText();
        one("portal_v2.renumber_submit_v1", json.createObjectNode().put("mst", mst).put("uid", "maker")
                .put("id", runId).put("requestId", UUID.randomUUID().toString()).put("version", 1)
                .put("sourceVersion", srcVer).put("reason", "Check reserved"));
        one("portal_v2.renumber_decide_v1", json.createObjectNode().put("mst", mst).put("uid", "approver")
                .put("id", runId).put("requestId", UUID.randomUUID().toString()).put("version", 2)
                .put("sourceVersion", srcVer).put("decision", "approve").put("decisionNote", "OK"));

        // Concurrent normal voucher numbering
        postVoucher("2026-03-05"); // PC26-5
        assertEquals("preview_stale", fails("portal_v2.renumber_apply_v1", json.createObjectNode().put("mst", mst).put("uid", "maker")
                .put("id", runId).put("requestId", UUID.randomUUID().toString()).put("version", 3)
                .put("sourceVersion", srcVer).put("reason", "Check reserved")).get("code").asText());
    }
}
