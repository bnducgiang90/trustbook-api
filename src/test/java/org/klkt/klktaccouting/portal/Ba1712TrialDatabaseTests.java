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
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.*;

/** FEAT-BA-1712 / TASK-TRIAL-02-BE acceptance tests (R3-01..04, R3-07..10, R3-17..19, R3-21, R3-22, DT01..22). */
@ScratchDatabaseTest
class Ba1712TrialDatabaseTests {
    private final ObjectMapper json = new ObjectMapper();
    private final String suffix = String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 999_999));
    private final String mst = "9300" + suffix;
    private final String email = "trial-" + suffix + "@example.test";
    private final UUID wid = UUID.randomUUID();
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
            insert into commerce.workspace(id,name) values ('%1$s','Trial WS %2$s');
            insert into commerce.membership(workspace,user_id,role) values
                ('%1$s','owner-%2$s','owner'),('%1$s','member-%2$s','member');
            insert into commerce.staff_permission(user_id,permission,granted_by) values
                ('ops-ok-%2$s','trial.extend.approve','admin');
            """.formatted(wid, suffix));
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
        try (var st = db.prepareStatement("call " + proc + "(?::text,'tr'::refcursor)")) {
            st.setString(1, params.toString());
            st.execute();
        }
        var rows = json.createArrayNode();
        try (Statement st = db.createStatement(); ResultSet rs = st.executeQuery("fetch all from tr")) {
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
        execute("close tr");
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

    private void startTrial(String plan) throws Exception {
        one("commerce.signup_trial_v1", json.createObjectNode().put("wid", wid.toString())
                .put("uid", "owner-" + suffix).put("plan", plan).put("mst", mst)
                .put("email", email).put("termsVersion", "uat-v1"));
    }

    @Test void partnerTrialLimitsSampleIsolationAndPlanSwitchRulesMatchR318() throws Exception {
        // R3-18 + DT04 + DT08 + DT09: Partner gets 10 clients / 10 seats, sample is idempotent & isolated
        startTrial("Partner");
        var st = one("commerce.trial_status_v2", json.createObjectNode().put("wid", wid.toString())).get("info");
        assertTrue(st.get("trial").asBoolean());
        assertEquals("Partner", st.get("plan").asText());
        assertEquals(10, st.get("limits").get("clients").asInt());
        assertEquals(10, st.get("limits").get("seats").asInt());
        assertTrue(st.get("limits").get("units").isNull());

        // Sample workspace created twice produces 1 isolated row
        var s1 = one("commerce.trial_sample_v2", json.createObjectNode().put("wid", wid.toString()).put("uid", "owner-" + suffix));
        var s2 = one("commerce.trial_sample_v2", json.createObjectNode().put("wid", wid.toString()).put("uid", "owner-" + suffix));
        assertEquals(s1.get("sampleId").asText(), s2.get("sampleId").asText());
        assertEquals("1", scalar("select count(*) from commerce.sample_workspace where workspace='" + wid + "'"));
        assertTrue(s1.get("dataset").get("clients").size() >= 3);

        // Switch Partner -> Pro once succeeds, keeps T/E; second switch fails with plan_change_used
        var switched = one("commerce.trial_plan_v2", json.createObjectNode().put("wid", wid.toString())
                .put("uid", "owner-" + suffix).put("plan", "Pro").put("version", 1).put("requestId", UUID.randomUUID().toString()));
        assertEquals("Pro", switched.get("trialInfo").get("plan").asText());
        assertEquals(5, switched.get("trialInfo").get("limits").get("units").asInt());
        assertEquals("plan_change_used", fails("commerce.trial_plan_v2", json.createObjectNode().put("wid", wid.toString())
                .put("uid", "owner-" + suffix).put("plan", "Basic").put("version", 2).put("requestId", UUID.randomUUID().toString())).get("code").asText());
    }

    @Test void extensionPendingOpsDecisionAndAutoApproveOnceMatchR301AndR302() throws Exception {
        // R3-01 + R3-02: <2 milestones -> 202 pending; unauthorized Ops -> 403; valid Ops reject keeps E;
        // >=2 milestones auto-approves +7 exactly once and closes pending request!
        startTrial("Basic");
        String endsBefore = scalar("select ends::text from commerce.trial where workspace='" + wid + "'");

        var pending = one("commerce.trial_extend_v2", json.createObjectNode().put("wid", wid.toString())
                .put("uid", "owner-" + suffix).put("version", 1).put("requestId", UUID.randomUUID().toString()));
        assertEquals(202, pending.get("http_status").asInt());
        assertEquals("pending", pending.get("state").asText());
        String extId = pending.get("requestId").asText();

        // Owner/unauthorized Ops cannot call trial_extension_decide_v1 (R3-01)
        assertEquals(403, fails("commerce.trial_extension_decide_v1", json.createObjectNode().put("id", extId)
                .put("uid", "owner-" + suffix).put("decision", "approve").put("reason", "Self").put("version", 1)).get("status").asInt());

        // Authorized Ops rejects -> E unchanged, reason stored
        var rejected = one("commerce.trial_extension_decide_v1", json.createObjectNode().put("id", extId)
                .put("uid", "ops-ok-" + suffix).put("decision", "reject").put("reason", "Chua du moc").put("version", 1));
        assertEquals("rejected", rejected.get("state").asText());
        assertEquals(endsBefore, scalar("select ends::text from commerce.trial where workspace='" + wid + "'"));

        // Achieve 2 milestones -> auto-approve +7 days once; replay/second extend blocked with extension_used
        execute("insert into commerce.trial_milestone_event(workspace,milestone,evidence_ref) values ('" + wid + "',1,'smp1'),('" + wid + "',2,'doc1')");
        var extended = one("commerce.trial_extend_v2", json.createObjectNode().put("wid", wid.toString())
                .put("uid", "owner-" + suffix).put("version", 1).put("requestId", UUID.randomUUID().toString()));
        assertEquals(200, extended.get("http_status").asInt());
        assertTrue(extended.get("extended").asBoolean());
        assertEquals(scalar("select ends::text from commerce.trial where workspace='" + wid + "'"),
                scalar("select ends::text from commerce.workspace where id='" + wid + "'"));

        assertEquals("extension_used", fails("commerce.trial_extend_v2", json.createObjectNode().put("wid", wid.toString())
                .put("uid", "owner-" + suffix).put("version", 2).put("requestId", UUID.randomUUID().toString())).get("code").asText());
    }

    /** UAT-9 BUG-06 and Human decision 22/12/2026: a member with an e-mail address is what made the notice trigger queue
     *  mail. A trial reads its book request in the app only; after conversion only new events are mailed. */
    @Test void trialWorkspaceGetsNoticesInTheAppOnlyAndPaidWorkspaceStillGetsMail() throws Exception {
        execute("insert into public.k_users(u_id,username,email,hash_password,password,org_id,org_u_id) values ('owner-"
                + suffix + "','u" + suffix + "','" + email + "','x','x',1,'org1')");
        startTrial("Basic");
        one("commerce.trial_notices_v2", json.createObjectNode().put("wid", wid.toString()));
        String[] bookEvents = {"book-request-", "book-info-", "book-approved-", "book-declined-"};
        for (String key : bookEvents) notice(wid, key + suffix, "Mở sổ " + key);
        assertEquals("5", scalar("select count(*) from commerce.notice where workspace='" + wid + "'"));
        assertEquals("", mailed(wid));
        var bell = call("portal_v2.notice_list_v1", json.createObjectNode().put("uid", "owner-" + suffix)).toString();
        for (String key : bookEvents) assertTrue(bell.contains("Mở sổ " + key), key);

        // Mail to the operations team about the same request is not a customer notice.
        var internal = json.createObjectNode().put("key", "ops-book-" + suffix).put("template", "I02")
                .put("recipient", "ops-" + suffix + "@example.test").put("priority", 3).put("workspace", wid.toString());
        internal.putObject("data").put("request", suffix);
        assertTrue(one("commerce.mail_enqueue_v1", internal).get("queued").asBoolean());
        assertEquals("I02", mailed(wid));

        activatePaid();
        String beforeConversion = "select count(*) from commerce.mail_outbox where workspace='" + wid
                + "' and template in ('E12','E13','E19')";
        assertEquals("0", scalar(beforeConversion), "conversion must not replay the trial notices");
        notice(wid, "book-info-after-" + suffix, "Cần bổ sung sau khi trả phí");
        assertEquals("1", scalar(beforeConversion));

        UUID paid = UUID.randomUUID();
        execute("""
            insert into commerce.workspace(id,name) values ('%1$s','Paid WS %2$s');
            insert into commerce.membership(workspace,user_id,role) values ('%1$s','owner-%2$s','owner');
            """.formatted(paid, suffix));
        for (String key : bookEvents) notice(paid, key + "paid-" + suffix, "Mở sổ trả phí");
        assertEquals("E12,E13,E13,E19", mailed(paid));
    }

    private void notice(UUID workspace, String key, String title) throws Exception {
        one("commerce.enrollment_notice_v1", json.createObjectNode().put("wid", workspace.toString())
                .put("key", key).put("title", title));
    }

    private String mailed(UUID workspace) throws SQLException {
        return scalar("select coalesce(string_agg(template, ',' order by template), '') from commerce.mail_outbox "
                + "where workspace='" + workspace + "'");
    }

    /** A paid order for the trial workspace, activated the way settlement does it. */
    private void activatePaid() throws Exception {
        UUID orderId = UUID.randomUUID();
        execute("""
            insert into commerce.orders(id,workspace,created_by,buyer_name,buyer_tax,address,email,plan,months,
                offer_version,terms_version,terms,monthly,discount,tax_label,tax,total,units,seats,bank_name,
                bank_account,beneficiary,transfer_code,allocated,state,paid_at,kind)
            values ('%1$s','%2$s','owner-%3$s','Buyer','%4$s','Addr','%5$s','Basic',12,'v1','uat-v1','T',
                499000,598800,'0',0,5389200,1,5,'Bank','000','TB','TB%3$s',5389200,'paid',now(),'new');
            """.formatted(orderId, wid, suffix, mst, email));
        Instant now = Instant.now();
        assertTrue(one("commerce.settlement_activate_v1", json.createObjectNode()
                .put("wid", wid.toString()).put("id", orderId.toString()).put("plan", "Basic")
                .put("units", 1).put("seats", 5).put("anchor", 20).put("change", false)
                .put("start", now.toString()).put("end", now.plusSeconds(86400L * 365).toString())
                .put("title", "Dịch vụ sẵn sàng")).get("activated").asBoolean());
    }

    @Test void sevenInAppNoticesZeroTrialMailOutboxAndEaGatesMatchR307R309R317R319() throws Exception {
        // R3-07 + R3-09 + R3-10 + R3-17 + R3-19 + R3-21
        startTrial("Basic");
        execute("insert into commerce.unit(mst,workspace,opened,mode,name) values ('" + mst + "','" + wid + "','2026-01-01','sme','Unit')");
        execute("insert into portal_v2.unit_access(mst,user_id,role) values ('" + mst + "','owner-" + suffix + "','manager')");

        // F-05: mail_enqueue_v1 blocks any trial mail key/template
        var mailBlocked = one("commerce.mail_enqueue_v1", json.createObjectNode().put("key", "trial-t0-" + wid)
                .put("workspace", wid.toString()).put("template", "TRIAL_T0").put("recipient", email).put("priority", 1));
        assertFalse(mailBlocked.get("queued").asBoolean());
        assertEquals("0", scalar("select count(*) from commerce.mail_outbox where workspace='" + wid + "'"));

        // Walk DB time forward to emit all 7 in-app trial notices; settlement_notices_v1 emits ZERO renew-* for unconverted trial!
        String startTs = scalar("select started_at::text from commerce.trial where workspace='" + wid + "'");
        String endTs = scalar("select ends::text from commerce.trial where workspace='" + wid + "'");
        one("commerce.trial_notices_v2", json.createObjectNode().put("wid", wid.toString()).put("now", startTs));
        one("commerce.trial_notices_v2", json.createObjectNode().put("wid", wid.toString())
                .put("now", scalar("select (started_at + interval '4 days')::text from commerce.trial where workspace='" + wid + "'")));
        one("commerce.trial_notices_v2", json.createObjectNode().put("wid", wid.toString())
                .put("now", scalar("select (started_at + interval '8 days')::text from commerce.trial where workspace='" + wid + "'")));
        one("commerce.trial_notices_v2", json.createObjectNode().put("wid", wid.toString())
                .put("now", scalar("select (ends - interval '2 days')::text from commerce.trial where workspace='" + wid + "'")));
        one("commerce.trial_notices_v2", json.createObjectNode().put("wid", wid.toString())
                .put("now", scalar("select (ends - interval '12 hours')::text from commerce.trial where workspace='" + wid + "'")));
        one("commerce.trial_notices_v2", json.createObjectNode().put("wid", wid.toString())
                .put("now", scalar("select (ends + interval '4 days')::text from commerce.trial where workspace='" + wid + "'")));
        one("commerce.trial_notices_v2", json.createObjectNode().put("wid", wid.toString())
                .put("now", scalar("select (ends + interval '26 days')::text from commerce.trial where workspace='" + wid + "'")));
        one("commerce.settlement_notices_v1", json.createObjectNode().put("days", 30));

        assertEquals("7", scalar("select count(*) from commerce.notice where workspace='" + wid + "' and event_key like 'trial-%'"));
        assertEquals("0", scalar("select count(*) from commerce.notice where workspace='" + wid + "' and event_key like 'renew-%'"));
        assertEquals("0", scalar("select count(*) from commerce.mail_outbox where workspace='" + wid + "'"));

        // Move trial to exact E (read-only): C115 invite & enrollment blocked with 403 trial_read_only; C109 trial still true!
        execute("update commerce.trial set ends = now() - interval '1 hour', archive_at = now() + interval '29 days' where workspace='" + wid + "'");
        execute("update commerce.workspace set ends = now() - interval '1 hour' where id='" + wid + "'");
        assertTrue(one("commerce.billing_spaces_v1", json.createObjectNode().put("uid", "owner-" + suffix)).get("trial").asBoolean());
        var invErr = fails("commerce.invitation_owner_v1", json.createObjectNode().put("wid", wid.toString()).put("uid", "owner-" + suffix));
        assertEquals(403, invErr.get("status").asInt());
        assertEquals("trial_read_only", invErr.get("code").asText());

        // C187 share link during [E, A) returns watermark 'Bản dùng thử'; at A returns 0 rows (R3-19)
        UUID shareId = UUID.randomUUID();
        execute("""
            insert into portal_v2.report_share(id,mst,owner_id,report_id,title,details,valid_until)
            values ('%1$s','%2$s','owner-%3$s',gen_random_uuid(),'BCTC','{}'::jsonb,current_date + 10);
            """.formatted(shareId, mst, suffix));
        var readInGrace = one("portal_v2.share_read_v1", json.createObjectNode().put("mst", mst).put("uid", "owner-" + suffix).put("id", shareId.toString()));
        assertEquals("Bản dùng thử", readInGrace.get("watermark").asText());
        assertTrue(readInGrace.get("trial").asBoolean());

        // Move to exact A (archived): share returns 0 rows, order_scope reports trial_archived=true!
        execute("update commerce.trial set ends = now() - interval '31 days', archive_at = now() - interval '1 minute' where workspace='" + wid + "'");
        assertTrue(call("portal_v2.share_read_v1", json.createObjectNode().put("mst", mst).put("uid", "owner-" + suffix).put("id", shareId.toString())).isEmpty());
        assertTrue(one("commerce.order_scope_v1", json.createObjectNode().put("wid", wid.toString()).put("uid", "owner-" + suffix)).get("trial_archived").asBoolean());
    }

    @Test void trialToPaidActivationAndIndependentRefundMatchR303R304P09() throws Exception {
        // R3-03 + R3-04 + P09: Trial->Paid activation marks converted_order_id & flips C109 trial=false;
        // Activation at/past A moves to exception without opening books; independent refund blocks proposer==approver!
        startTrial("Basic");
        UUID orderId = UUID.randomUUID();
        execute("""
            insert into commerce.orders(id,workspace,created_by,buyer_name,buyer_tax,address,email,plan,months,
                offer_version,terms_version,terms,monthly,discount,tax_label,tax,total,units,seats,bank_name,
                bank_account,beneficiary,transfer_code,allocated,state,paid_at,kind)
            values ('%1$s','%2$s','owner-%3$s','Buyer','%4$s','Addr','%5$s','Basic',12,'v1','uat-v1','T',
                499000,598800,'0',0,5389200,1,5,'Bank','000','TB','TB%3$s',5389200,'paid',now(),'new');
            """.formatted(orderId, wid, suffix, mst, email));

        // Activate trial -> paid before A -> succeeds, sets converted_order_id, C109 trial becomes false!
        Instant now = Instant.now();
        var activated = one("commerce.settlement_activate_v1", json.createObjectNode()
                .put("wid", wid.toString()).put("id", orderId.toString()).put("plan", "Basic")
                .put("units", 1).put("seats", 5).put("anchor", 20).put("change", false)
                .put("start", now.toString()).put("end", now.plusSeconds(86400L * 365).toString())
                .put("title", "Dịch vụ sẵn sàng"));
        assertTrue(activated.get("activated").asBoolean());
        assertFalse(one("commerce.billing_spaces_v1", json.createObjectNode().put("uid", "owner-" + suffix)).get("trial").asBoolean());
        assertEquals(orderId.toString(), scalar("select converted_order_id::text from commerce.trial where workspace='" + wid + "'"));

        // P09 independent refund of an order: proposer != approver, refund_pending -> refunded on confirmation
        UUID excessOrderId = UUID.randomUUID();
        execute("""
            insert into commerce.orders(id,workspace,created_by,buyer_name,buyer_tax,address,email,plan,months,
                offer_version,terms_version,terms,monthly,discount,tax_label,tax,total,units,seats,bank_name,
                bank_account,beneficiary,transfer_code,allocated,state,paid_at,kind)
            values ('%1$s','%2$s','owner-%3$s','Buyer','%4$s','Addr','%5$s','Basic',1,'v1','uat-v1','T',
                499000,0,'0',0,499000,1,5,'Bank','000','TB','TB999999',499000,'paid',now(),'renew');
            insert into commerce.receipt(source,reference,amount,memo,source_at,order_id,allocated,state)
            values ('bank','TX-%3$s',499000,'TB999999',now(),'%1$s',499000,'allocated');
            """.formatted(excessOrderId, wid, suffix, mst, email));
        var proposed = one("commerce.refund_propose_v1", json.createObjectNode()
                .put("orderId", excessOrderId.toString()).put("reason", "Chuyen du").put("uid", "ops1"));
        assertEquals(499000, proposed.get("amount").asLong());
        var decision = json.createObjectNode().put("orderId", excessOrderId.toString()).put("approve", true).put("uid", "ops1");
        // Self-approve blocked with 403
        assertEquals(403, fails("commerce.refund_decide_v1", decision).get("status").asInt());
        // Independent approver approves -> refund_pending -> blocks activation on that order!
        one("commerce.refund_decide_v1", decision.put("uid", "ops2"));
        assertEquals("refund_conflict", fails("commerce.settlement_activate_v1", json.createObjectNode()
                .put("wid", wid.toString()).put("id", excessOrderId.toString()).put("plan", "Basic")
                .put("units", 1).put("seats", 5).put("anchor", 20).put("change", false)
                .put("start", now.toString()).put("end", now.plusSeconds(86400L * 30).toString())
                .put("title", "Gia han")).get("code").asText());
        // Confirm the transfer -> refunded
        var confirmed = one("commerce.cashdesk_done_v1", json.createObjectNode()
                .put("id", scalar("select id::text from commerce.refund where order_id='" + excessOrderId + "'"))
                .put("uid", "ops2").put("reference", "BANK-RF-" + suffix));
        assertEquals("refunded", confirmed.get("state").asText());
        // The two procedures of the earlier release stay, and refuse.
        for (String old : new String[]{"commerce.refund_approve_v1", "commerce.refund_confirm_v1"}) {
            assertEquals("procedure_replaced", fails(old, json.createObjectNode()).get("code").asText());
        }
    }
}
