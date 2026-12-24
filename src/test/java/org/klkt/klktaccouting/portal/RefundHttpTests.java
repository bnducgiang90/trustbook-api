package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.klkt.klktaccouting.service.commerce.ProviderService;
import org.klkt.klktaccouting.service.commerce.SettlementService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.bcrypt.BCrypt;
import org.springframework.util.LinkedMultiValueMap;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P2-01, refund of a paid order that could not be activated, through the real HTTP API (A1-1 to A1-7).
 * Fixtures are committed under random ids and removed after each test.
 */
@EnabledIfEnvironmentVariable(named = "TB_TEST_JDBC_URL", matches = ".+/(trustbook_test|trustbook_agent_test)")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "database.connections[0].name=businessdb", "database.connections[0].initializePool=true",
        "database.connections[0].url=${TB_TEST_JDBC_URL}", "database.connections[0].username=${TB_TEST_DB_USER}",
        "database.connections[0].password=${TB_TEST_DB_PASSWORD}", "trustbook.service-mail=false",
        "trustbook.staff.pass-hours=0", "trustbook.provisioning-initial-ms=3600000"})
class RefundHttpTests {
    private static final String PASSWORD = "Rf-" + UUID.randomUUID();
    private static final String ISSUED_ALREADY = "Đơn đã xuất hóa đơn. Tạm chưa hoàn được trên hệ thống, liên hệ kế toán.";
    private static final long TOTAL = 5_389_200L;

    private final ObjectMapper json = new ObjectMapper();

    @Autowired TestRestTemplate http;
    @Autowired ProviderService provider;
    @Autowired SettlementService settlements;

    private Connection db;
    private final List<String> users = new ArrayList<>();
    private final List<String> workspaces = new ArrayList<>();
    private final List<String> accounts = new ArrayList<>();
    private final List<String> offers = new ArrayList<>();
    private final List<String> sources = new ArrayList<>();
    private final String org = "93" + ThreadLocalRandom.current().nextLong(10_000_000L, 99_999_999L);

    private Actor owner, ops, approver, second, finance;

    private record Actor(String uid, String token) {}
    private record Reply(int status, JsonNode body) {
        String code() { return body.path("code").asText(); }
        String message() { return body.path("message").asText(); }
    }
    private record Order(String id, String wid, String code, List<String> receipts) {}

    @BeforeEach void open() throws Exception {
        String url = System.getenv("TB_TEST_JDBC_URL");
        assertEquals("jdbc:postgresql://localhost:5433/trustbook_agent_test", url);
        db = DriverManager.getConnection(url, System.getenv("TB_TEST_DB_USER"), System.getenv("TB_TEST_DB_PASSWORD"));
        execute("insert into public.k_orgs(u_id,tax_code,k_name,email) values ('" + UUID.randomUUID() + "','" + org
                + "','Đơn vị thử hoàn tiền','" + org + "@rf.test')");
        owner = user();
        ops = staff("ops");
        approver = staff("ops_approver");
        second = staff("ops_approver");
        finance = staff("finance");
    }

    @AfterEach void remove() throws SQLException {
        try (Connection c = db) {
            c.setAutoCommit(true);
            for (String wid : workspaces) {
                String orders = "(select id from commerce.orders where workspace='" + wid + "')";
                quietly("delete from commerce.payment_entry_file where entry_id in (select id from commerce.payment_entry where order_id in " + orders + ")");
                quietly("delete from commerce.payment_file where workspace='" + wid + "'");
                quietly("delete from commerce.payment_entry where order_id in " + orders);
                quietly("delete from commerce.refund where order_id in " + orders);
                quietly("delete from commerce.receipt_case where order_id in " + orders);
                quietly("delete from commerce.receipt where order_id in " + orders);
                for (String table : new String[]{"payment_event_log", "mail_outbox", "notice", "activation_queue"}) {
                    quietly("delete from commerce." + table + " where workspace='" + wid + "'");
                }
                quietly("delete from commerce.invoice_request where order_id in " + orders);
                quietly("delete from commerce.orders where workspace='" + wid + "'");
                quietly("delete from commerce.trial where workspace='" + wid + "'");
                quietly("delete from commerce.membership where workspace='" + wid + "'");
                quietly("delete from commerce.workspace where id='" + wid + "'");
            }
            for (String source : sources) {
                quietly("delete from commerce.refund where source='" + source + "'");
                quietly("delete from commerce.receipt_case where source='" + source + "'");
                quietly("delete from commerce.receipt where source='" + source + "'");
            }
            for (String id : accounts) quietly("delete from commerce.bank_account where id='" + id + "'");
            for (String version : offers) quietly("delete from commerce.offer where version='" + version + "'");
            for (String uid : users) {
                quietly("delete from commerce.staff where user_id='" + uid + "'");
                quietly("delete from public.k_users where u_id='" + uid + "'");
            }
            quietly("delete from public.k_orgs where tax_code='" + org + "'");
        }
    }

    @Test void aFullRefundTakesTwoPeopleAndTheCustomerSeesEachStep() throws Exception {
        var order = stuckOrder();
        String offer = offer();
        var blocked = placeOrder(order, offer);
        assertEquals(409, blocked.status(), blocked.body().toString());

        var proposed = propose(ops, order, "Khách yêu cầu hoàn vì không kích hoạt được");
        assertEquals(200, proposed.status(), proposed.body().toString());
        assertEquals("proposed", proposed.body().path("state").asText());
        assertEquals(TOTAL, proposed.body().path("amount").asLong());
        assertEquals(2, proposed.body().path("receipts").asInt());
        assertEquals("2|2", scalar("select count(*)||'|'||count(distinct refund_code) from commerce.refund where order_id='" + order.id() + "'"));

        var listed = activation(ops, order);
        assertEquals("proposed", listed.path("refund_state").asText(), listed.toString());
        assertEquals(TOTAL, listed.path("refund_amount").asLong());
        assertEquals(ops.uid(), listed.path("refund_proposed_by").asText());
        assertEquals("Khách yêu cầu hoàn vì không kích hoạt được", listed.path("refund_reason").asText());
        assertFalse(listed.path("refund_proposed_at").asText().isEmpty());
        assertEquals("limit_exceeded_at_activation", listed.path("last_error").asText());
        assertEquals("pending", listed.path("invoice_state").asText());

        var again = propose(approver, order, "Đề nghị lần hai");
        assertEquals(409, again.status(), again.body().toString());
        assertEquals("refund_exists", again.code());

        var approved = decide(approver, order, true, null);
        assertEquals(200, approved.status(), approved.body().toString());
        assertEquals("refund_pending", approved.body().path("state").asText());
        assertEquals(409, decide(second, order, true, null).status());
        assertEquals("cancelled|refund_pending", scalar("select o.state||'|'||q.last_error from commerce.orders o "
                + "join commerce.activation_queue q on q.order_id=o.id where o.id='" + order.id() + "'"));
        assertEquals("cancelled", scalar("select state from commerce.invoice_request where order_id='" + order.id() + "'"));
        assertEquals("refund_pending", customerOrder(order).path("display_state").asText());

        var rows = refunds(ops, order);
        assertEquals(2, rows.size(), rows.toString());
        for (var row : rows) {
            assertEquals("order", row.path("kind").asText());
            assertEquals("refund_pending", row.path("state").asText());
        }
        var first = confirm(approver, rows.get(0).path("id").asText());
        assertEquals(200, first.status(), first.body().toString());
        assertEquals("refunded", first.body().path("state").asText());
        assertEquals("refund_pending", customerOrder(order).path("display_state").asText());
        assertEquals(409, confirm(second, rows.get(0).path("id").asText()).status());
        assertEquals("0", scalar("select count(*) from commerce.notice where event_key='refunded-" + order.id() + "'"));

        assertEquals(200, confirm(approver, rows.get(1).path("id").asText()).status());
        assertEquals("refunded", customerOrder(order).path("display_state").asText());
        assertEquals("refunded", scalar("select state from commerce.activation_queue where order_id='" + order.id() + "'"));
        assertEquals("Đã hoàn tiền", scalar("select title from commerce.notice where event_key='refunded-" + order.id() + "'"));
        assertEquals("0", scalar("select count(*) from commerce.mail_outbox where workspace='" + order.wid() + "' and event_key like 'refund%'"));
        assertEquals("1|1|2", scalar("select count(*) filter (where action='refund.propose')||'|'||count(*) filter (where action='refund.approve')"
                + "||'|'||count(*) filter (where action='refund.done') from commerce.ops_log where actor in ('" + ops.uid() + "','"
                + approver.uid() + "')"));

        var allowed = placeOrder(order, offer);
        assertEquals(200, allowed.status(), allowed.body().toString());
    }

    @Test void onlyTheRightPeopleMayProposeAndDecideAndTheyMustDiffer() throws Exception {
        var order = stuckOrder();
        for (Actor outsider : new Actor[]{owner, finance}) {
            assertEquals(403, propose(outsider, order, "Không có quyền đề nghị").status());
        }
        assertEquals(401, propose(null, order, "Chưa đăng nhập").status());
        var shortReason = propose(ops, order, "  abc ");
        assertEquals(400, shortReason.status(), shortReason.body().toString());
        assertEquals("0", scalar("select count(*) from commerce.refund where order_id='" + order.id() + "'"));

        assertEquals(200, propose(approver, order, "Người duyệt tự đề nghị").status());
        for (Actor outsider : new Actor[]{owner, finance, ops}) {
            assertEquals(403, decide(outsider, order, true, null).status());
        }
        assertEquals(401, decide(null, order, true, null).status());
        var self = decide(approver, order, true, null);
        assertEquals(403, self.status(), self.body().toString());
        assertEquals("same_person", self.code());
        assertEquals(403, decide(approver, order, false, "Tự từ chối đề nghị").status());
        var missing = send(HttpMethod.POST, decidePath(order), second, json.createObjectNode().put("note", "thiếu quyết định"));
        assertEquals(400, missing.status(), missing.body().toString());
        assertEquals(400, decide(second, order, false, "ngắn").status());
        assertEquals("proposed", scalar("select string_agg(distinct state, ',') from commerce.refund where order_id='" + order.id() + "'"));

        var rejected = decide(second, order, false, "Khách muốn giữ đơn");
        assertEquals(200, rejected.status(), rejected.body().toString());
        assertEquals("rejected", rejected.body().path("state").asText());
        assertEquals("paid", scalar("select state from commerce.orders where id='" + order.id() + "'"));
        assertEquals("pending", scalar("select state from commerce.invoice_request where order_id='" + order.id() + "'"));
        assertEquals(409, decide(second, order, true, null).status());
        assertEquals(200, propose(ops, order, "Đề nghị lại sau khi bị từ chối").status());

        // A rejected proposal does not stop activation either.
        assertEquals(200, decide(second, order, false, "Kích hoạt được rồi").status());
        allowActivation(order);
        assertTrue(retry(ops, order).body().path("done").asBoolean());
    }

    @Test void activationClosesAWaitingProposal() throws Exception {
        var order = stuckOrder();
        assertEquals(200, propose(ops, order, "Đề nghị trước khi kích hoạt được").status());
        allowActivation(order);
        var activated = retry(ops, order);
        assertTrue(activated.body().path("done").asBoolean(), activated.body().toString());
        assertEquals("rejected|Đơn đã kích hoạt", scalar("select string_agg(distinct state||'|'||decision_note, ',') from commerce.refund "
                + "where order_id='" + order.id() + "'"));
        var late = decide(approver, order, true, null);
        assertEquals(409, late.status(), late.body().toString());
        assertEquals("paid", scalar("select state from commerce.orders where id='" + order.id() + "'"));
        var tooLate = propose(ops, order, "Đơn đã kích hoạt rồi");
        assertEquals(409, tooLate.status(), tooLate.body().toString());
        assertEquals("not_refundable", tooLate.code());
    }

    @Test void anOrderPaidAfterTheTrialWasArchivedCanOnlyBeRefunded() throws Exception {
        var order = activatableOrder();
        execute("insert into commerce.trial(workspace,user_id,mst,email,plan,terms_version,started_at,ends,archive_at) values ('"
                + order.wid() + "','" + owner.uid() + "','" + org + "','rf@example.test','Basic','uat-v1',now()-interval '45 days',"
                + "now()-interval '31 days',now()-interval '1 day')");
        assertFalse(retry(ops, order).body().path("done").asBoolean());
        assertEquals(200, propose(ops, order, "Dùng thử đã quá hạn lưu trữ").status());
        assertEquals(200, decide(approver, order, true, null).status());
        for (var row : refunds(ops, order)) assertEquals(200, confirm(approver, row.path("id").asText()).status());
        assertEquals("refunded", customerOrder(order).path("display_state").asText());
        var again = placeOrder(order, offer());
        assertEquals(409, again.status(), again.body().toString());
        assertEquals("trial_expired", again.code());
    }

    @Test void anOrderScheduledForLaterCannotBeRefundedYet() throws Exception {
        var order = stuckOrder();
        execute("update commerce.orders set effective_at=now()+interval '10 days' where id='" + order.id() + "'");
        var early = propose(ops, order, "Chưa tới ngày hiệu lực");
        assertEquals(409, early.status(), early.body().toString());
        assertEquals("not_due", early.code());
    }

    @Test void refundingMoneyNeverAppliedDoesNotBlockActivation() throws Exception {
        var order = activatableOrder();
        String source = source();
        execute("insert into commerce.receipt(source,reference,amount,memo,source_at,order_id,allocated,state) values ('" + source
                + "','extra',1000,'" + order.code() + "',now(),'" + order.id() + "',0,'refund')");
        execute("insert into commerce.refund(id,source,reference,amount,order_id,state) values ('" + UUID.randomUUID() + "','"
                + source + "','extra',1000,'" + order.id() + "','done')");
        var activated = retry(ops, order);
        assertTrue(activated.body().path("done").asBoolean(), activated.body().toString());
    }

    @Test void anIssuedInvoiceStopsBothTheProposalAndTheApproval() throws Exception {
        var order = stuckOrder();
        assertEquals(200, propose(ops, order, "Đề nghị trước khi có hóa đơn").status());
        var issued = issueInvoice(finance, order);
        assertEquals(200, issued.status(), issued.body().toString());
        assertFalse(issued.body().path("needsAdjustment").asBoolean());
        var approval = decide(approver, order, true, null);
        assertEquals(409, approval.status(), approval.body().toString());
        assertEquals("invoice_issued", approval.code());
        assertEquals(ISSUED_ALREADY, approval.message());
        assertEquals("paid", scalar("select state from commerce.orders where id='" + order.id() + "'"));

        var other = stuckOrder();
        assertEquals(200, issueInvoice(finance, other).status());
        var proposal = propose(ops, other, "Đơn đã có hóa đơn");
        assertEquals(409, proposal.status(), proposal.body().toString());
        assertEquals("invoice_issued", proposal.code());
        assertEquals(ISSUED_ALREADY, proposal.message());
    }

    @Test void anInvoiceThatArrivesAfterTheRefundIsKeptAndMarked() throws Exception {
        var byStaff = refundedOrder();
        var issued = issueInvoice(finance, byStaff);
        assertEquals(200, issued.status(), issued.body().toString());
        assertTrue(issued.body().path("needsAdjustment").asBoolean(), issued.body().toString());
        assertEquals("issued|true|1C26TRF 123", scalar("select state||'|'||needs_adjustment::text||'|'||reference "
                + "from commerce.invoice_request where order_id='" + byStaff.id() + "'"));
        var list = send(HttpMethod.GET, "/api/commerce/ops/invoices", finance, null).body();
        assertTrue(find(list, "order_id", byStaff.id()).path("needs_adjustment").asBoolean(), list.toString());

        var byProvider = refundedOrder();
        var scope = json.createObjectNode().put("id", byProvider.id());
        provider.confirm(scope, json.createObjectNode().put("state", "error"));
        assertEquals("cancelled", scalar("select state from commerce.invoice_request where order_id='" + byProvider.id() + "'"));
        provider.confirm(scope, json.createObjectNode().put("state", "issued").put("reference", "1C26TRF 9")
                .put("issuedAt", Instant.now().toString()).put("lookupUrl", "https://invoice.example.test/9"));
        assertEquals("issued|true|1C26TRF 9", scalar("select state||'|'||needs_adjustment::text||'|'||reference "
                + "from commerce.invoice_request where order_id='" + byProvider.id() + "'"));
    }

    @Test void moneyThatArrivesAfterARefundGoesBackAndTheOrderStaysClosed() throws Exception {
        // One transfer is noted while the order is still open and approved only after the refund.
        var order = stuckOrder();
        String account = account();
        execute("update commerce.orders set state='pending', paid_at=null, allocated=total-1000 where id='" + order.id() + "'");
        var earlier = record(ops, order, account, "early-1", 1000);
        assertEquals(200, earlier.status(), earlier.body().toString());
        execute("update commerce.orders set state='paid', paid_at=now(), allocated=total where id='" + order.id() + "'");
        assertEquals(200, propose(ops, order, "Không kích hoạt được").status());
        assertEquals(200, decide(approver, order, true, null).status());

        var desk = send(HttpMethod.GET, "/api/commerce/ops/payments/orders?code=" + order.code(), ops, null).body();
        assertTrue(desk.path("refunded").asBoolean(), desk.toString());
        assertFalse(desk.path("reopenable").asBoolean(), desk.toString());
        var later = record(ops, order, account, "late-1", 2000);
        assertEquals(200, later.status(), later.body().toString());
        assertEquals("split", later.body().path("action").asText());

        for (var entry : new Reply[]{earlier, later}) {
            var decided = send(HttpMethod.POST, "/api/commerce/ops/payments/" + entry.body().path("id").asText() + "/decide",
                    approver.equals(ops) ? second : approver, json.createObjectNode().put("approve", true));
            assertEquals(200, decided.status(), decided.body().toString());
            assertEquals(0, decided.body().path("applied").asLong());
        }
        // A new transfer read from the bank waits for reconciliation.
        var inbound = settlements.receive(json.createObjectNode().put("source", source()).put("reference", "auto-1")
                .put("memo", order.code()).put("amount", 3000).put("sourceAt", Instant.now().toString()));
        assertEquals("review", inbound.path("state").asText());
        assertEquals("cancelled|" + TOTAL, scalar("select state||'|'||allocated from commerce.orders where id='" + order.id() + "'"));
        var extra = new ArrayList<JsonNode>();
        for (var row : refunds(ops, order)) if ("unapplied".equals(row.path("kind").asText())) extra.add(row);
        assertEquals(2, extra.size());
        var sent = confirm(approver, extra.get(0).path("id").asText());
        assertEquals("done", sent.body().path("state").asText(), sent.body().toString());

        // A back end without the check is refused by the database (A1-6).
        var reopen = assertThrows(SQLException.class, () -> execute("begin; call commerce.cashdesk_reopen_v1('{\"order\":\""
                + order.id() + "\",\"hours\":24}', 'r'); commit;"));
        assertEquals("V0409", reopen.getSQLState());
        execute("rollback");
    }

    @Test void aRefundFromTheReconciliationQueueJoinsTheTransfersToMake() throws Exception {
        var order = activatableOrder();
        String source = source();
        execute("insert into commerce.receipt(source,reference,amount,memo,source_at,order_id,state) values ('" + source
                + "','stray',7000,'" + order.code() + "',now(),'" + order.id() + "','review')");
        var proposed = send(HttpMethod.POST, "/api/commerce/ops/receipts/propose", ops, json.createObjectNode()
                .put("source", source).put("reference", "stray").put("action", "refund").put("evidence", "Khách chuyển thừa"));
        assertEquals(200, proposed.status(), proposed.body().toString());
        var decided = send(HttpMethod.POST, "/api/commerce/ops/receipts/cases/" + proposed.body().path("id").asText(),
                approver, json.createObjectNode().put("approve", true));
        assertEquals(200, decided.status(), decided.body().toString());
        var rows = refunds(ops, order);
        assertEquals(1, rows.size(), rows.toString());
        assertEquals(7000, rows.get(0).path("amount").asLong());
        assertEquals("unapplied", rows.get(0).path("kind").asText());
    }

    @Test void aFailureWhileApprovingLeavesEverythingAsItWas() throws Exception {
        var order = stuckOrder();
        assertEquals(200, propose(ops, order, "Đề nghị để thử lỗi giữa chừng").status());
        execute("create or replace function commerce.zz_refund_test_fail() returns trigger language plpgsql as "
                + "$$ begin raise exception 'test failure'; end $$");
        execute("create trigger zz_refund_test_fail before insert on commerce.notice for each row "
                + "when (new.event_key='refund-" + order.id() + "') execute function commerce.zz_refund_test_fail()");
        try {
            var failed = decide(approver, order, true, null);
            assertTrue(failed.status() >= 400, failed.body().toString());
        } finally {
            execute("drop trigger zz_refund_test_fail on commerce.notice");
            execute("drop function commerce.zz_refund_test_fail()");
        }
        assertEquals("paid|pending|proposed", scalar("select o.state||'|'||i.state||'|'||(select string_agg(distinct state, ',') "
                + "from commerce.refund where order_id=o.id) from commerce.orders o join commerce.invoice_request i on i.order_id=o.id "
                + "where o.id='" + order.id() + "'"));
        assertEquals(200, decide(approver, order, true, null).status());
    }

    @Test void approvalAndActivationRacingHaveExactlyOneWinner() throws Exception {
        for (boolean approvalFirst : new boolean[]{true, false}) {
            var order = stuckOrder();
            assertEquals(200, propose(ops, order, "Đua giữa duyệt và kích hoạt").status());
            allowActivation(order);
            Supplier<Reply> approve = () -> call(() -> decide(approver, order, true, null));
            Supplier<Reply> activate = () -> call(() -> retry(ops, order));
            var replies = race(order, approvalFirst ? approve : activate, approvalFirst ? activate : approve);
            var approval = replies.get(approvalFirst ? 0 : 1);
            var activation = replies.get(approvalFirst ? 1 : 0);
            boolean activated = activation.body().path("done").asBoolean();
            String state = scalar("select o.state||'|'||(o.period_start is not null)::text||'|'||(select string_agg(distinct state, ',') "
                    + "from commerce.refund where order_id=o.id) from commerce.orders o where o.id='" + order.id() + "'");
            if (activated) {
                assertEquals(409, approval.status(), approval.body().toString());
                assertEquals("paid|true|rejected", state);
            } else {
                assertEquals(200, approval.status(), approval.body().toString());
                assertEquals("cancelled|false|refund_pending", state);
            }
        }
    }

    @Test void repeatedClicksAtTheSameTimeDoEachStepOnce() throws Exception {
        var order = stuckOrder();
        var proposals = race(order, () -> call(() -> propose(ops, order, "Bấm đề nghị hai lần")),
                () -> call(() -> propose(approver, order, "Bấm đề nghị hai lần")));
        assertEquals(List.of(200, 409), statuses(proposals), proposals.toString());
        String proposer = scalar("select min(proposed_by) from commerce.refund where order_id='" + order.id() + "'");
        Actor first = proposer.equals(approver.uid()) ? second : approver;
        Actor other = first == second ? staff("ops_approver") : second;
        var approvals = race(order, () -> call(() -> decide(first, order, true, null)),
                () -> call(() -> decide(other, order, true, null)));
        assertEquals(List.of(200, 409), statuses(approvals), approvals.toString());

        var rows = refunds(ops, order);
        String id = rows.get(0).path("id").asText();
        var same = race(order, () -> call(() -> confirm(first, id)), () -> call(() -> confirm(other, id)));
        assertEquals(List.of(200, 409), statuses(same), same.toString());
    }

    @Test void confirmingTheLastTwoTransfersTogetherStillFinishesTheRefund() throws Exception {
        var order = refundedOrder();
        var rows = refunds(ops, order);
        var both = race(order, () -> call(() -> confirm(approver, rows.get(0).path("id").asText())),
                () -> call(() -> confirm(second, rows.get(1).path("id").asText())));
        assertEquals(List.of(200, 200), statuses(both), both.toString());
        assertEquals("refunded", scalar("select state from commerce.activation_queue where order_id='" + order.id() + "'"));
        assertEquals("1", scalar("select count(*) from commerce.notice where event_key='refunded-" + order.id() + "'"));
    }

    // Fixtures

    private Actor user() throws Exception {
        String uid = UUID.randomUUID().toString(), name = "rf-" + uid.substring(0, 13) + "@rf.test";
        users.add(uid);
        try (var st = db.prepareStatement("""
                insert into public.k_users(u_id,username,email,hash_password,password,fullname,org_id,org_u_id)
                select ?,?,?,?,'','Người thử',o.id,o.u_id from public.k_orgs o where o.tax_code=?""")) {
            st.setString(1, uid);
            st.setString(2, name);
            st.setString(3, name);
            st.setString(4, BCrypt.hashpw(PASSWORD, BCrypt.gensalt(4)));
            st.setString(5, org);
            assertEquals(1, st.executeUpdate());
        }
        var reply = send(HttpMethod.POST, "/api/auth/login", null,
                json.createObjectNode().put("username", name).put("password", PASSWORD));
        assertEquals(200, reply.status(), reply.body().toString());
        return new Actor(uid, reply.body().path("accessToken").asText());
    }

    private Actor staff(String role) throws Exception {
        var actor = user();
        execute("insert into commerce.staff(user_id,name,roles,added_by) values ('" + actor.uid() + "','Nhân viên thử',array['"
                + role + "'],'rf-test')");
        return actor;
    }

    /** A paid order, two transfers, that activation refuses because the workspace holds more users than it allows. */
    private Order stuckOrder() throws SQLException {
        return paidOrder(1);
    }

    private Order activatableOrder() throws SQLException {
        String wid = UUID.randomUUID().toString();
        workspaces.add(wid);
        execute("insert into commerce.workspace(id,name) values ('" + wid + "','Không gian thử hoàn tiền')");
        execute("insert into commerce.membership(workspace,user_id,role) values ('" + wid + "','" + owner.uid() + "','owner')");
        return order(wid, 5);
    }

    private Order paidOrder(int seats) throws SQLException {
        String wid = UUID.randomUUID().toString();
        workspaces.add(wid);
        execute("insert into commerce.workspace(id,name,plan,begins,ends,unit_limit,seat_limit) values ('" + wid
                + "','Không gian thử hoàn tiền','Basic',now()-interval '20 days',now()+interval '10 days',1,5)");
        execute("insert into commerce.membership(workspace,user_id,role) values ('" + wid + "','" + owner.uid() + "','owner'),('"
                + wid + "','rf-member-" + wid + "','member')");
        var order = order(wid, seats);
        execute("insert into commerce.activation_queue(order_id,workspace,state,last_error,lookup_code) values ('" + order.id()
                + "','" + wid + "','exception','limit_exceeded_at_activation','ACT-RF')");
        return order;
    }

    private Order order(String wid, int seats) throws SQLException {
        String id = UUID.randomUUID().toString();
        String code = "TB" + String.format("%06d", ThreadLocalRandom.current().nextInt(1_000_000));
        String source = source();
        execute("""
            insert into commerce.orders(id,workspace,created_by,buyer_name,buyer_tax,address,email,plan,months,
                offer_version,terms_version,terms,monthly,discount,tax_label,tax,total,units,seats,bank_name,
                bank_account,beneficiary,transfer_code,allocated,state,paid_at,kind)
            values ('%s','%s','%s','Người mua thử','','Địa chỉ thử','rf@example.test','Basic',12,'rf','v1','T',
                499000,598800,'0',0,%d,1,%d,'Ngân hàng thử','000','TB','%s',%d,'paid',now(),'renew')
            """.formatted(id, wid, owner.uid(), TOTAL, seats, code, TOTAL));
        execute("insert into commerce.receipt(source,reference,amount,memo,source_at,order_id,allocated,state) values "
                + "('" + source + "','" + id + "-1',5000000,'" + code + "',now(),'" + id + "',5000000,'allocated'),"
                + "('" + source + "','" + id + "-2'," + (TOTAL - 5_000_000) + ",'" + code + "',now(),'" + id + "',"
                + (TOTAL - 5_000_000) + ",'allocated')");
        execute("insert into commerce.invoice_request(order_id) values ('" + id + "')");
        return new Order(id, wid, code, List.of(id + "-1", id + "-2"));
    }

    private Order refundedOrder() throws Exception {
        var order = stuckOrder();
        assertEquals(200, propose(ops, order, "Không kích hoạt được").status());
        assertEquals(200, decide(approver, order, true, null).status());
        return order;
    }

    private void allowActivation(Order order) throws SQLException {
        execute("update commerce.orders set seats=5 where id='" + order.id() + "'");
    }

    private String source() {
        String source = "rf-" + UUID.randomUUID();
        sources.add(source);
        return source;
    }

    private String account() throws SQLException {
        String id = UUID.randomUUID().toString();
        accounts.add(id);
        sources.add("bank:" + id);
        execute("insert into commerce.bank_account(id,bank_name,account_no,holder,state,proposed_by) values ('" + id
                + "','Ngân hàng thử','0000111122','Tài khoản thử','retired','rf-test')");
        return id;
    }

    private String offer() throws SQLException {
        String version = "rf-" + UUID.randomUUID().toString().substring(0, 8);
        offers.add(version);
        execute("insert into commerce.offer(plan,version,monthly,tax_label,tax_bps,units,seats,terms_version,terms,"
                + "bank_name,bank_account,beneficiary,enabled,effective_from) values ('Basic','" + version
                + "',499000,'Lab',1000,2,3,'v1','Sample','Lab','LAB001','Lab',true,now()-interval '1 day')");
        return version;
    }

    // Requests

    private Reply placeOrder(Order order, String offer) throws Exception {
        return send(HttpMethod.POST, "/api/commerce/workspaces/" + order.wid() + "/orders", owner, json.createObjectNode()
                .put("requestId", UUID.randomUUID().toString()).put("consent", true).put("buyer", "Người mua thử")
                .put("buyerKind", "person").put("address", "Địa chỉ thử").put("email", "rf@example.test")
                .put("plan", "Basic").put("version", offer).put("termsVersion", "v1").put("months", 12)
                .put("total", 5928120).put("phone", "0900000000"));
    }

    private Reply propose(Actor actor, Order order, String reason) throws Exception {
        return send(HttpMethod.POST, "/api/commerce/ops/activations/" + order.id() + "/refund", actor,
                json.createObjectNode().put("reason", reason));
    }

    private static String decidePath(Order order) {
        return "/api/commerce/ops/activations/" + order.id() + "/refund/decide";
    }

    private Reply decide(Actor actor, Order order, boolean approve, String note) throws Exception {
        var body = json.createObjectNode().put("approve", approve);
        if (note != null) body.put("note", note);
        return send(HttpMethod.POST, decidePath(order), actor, body);
    }

    private Reply retry(Actor actor, Order order) throws Exception {
        return send(HttpMethod.POST, "/api/commerce/ops/activations/" + order.id() + "/retry", actor, null);
    }

    private Reply confirm(Actor actor, String refund) throws Exception {
        return send(HttpMethod.POST, "/api/commerce/ops/payments/refunds/" + refund + "/done", actor,
                json.createObjectNode().put("reference", "OUT-" + refund.substring(0, 8)));
    }

    private Reply issueInvoice(Actor actor, Order order) {
        var form = new LinkedMultiValueMap<String, Object>();
        form.add("series", "1C26TRF");
        form.add("number", "123");
        form.add("issuedOn", LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).toString());
        form.add("lookupUrl", "https://invoice.example.test/123");
        return multipart("/api/commerce/ops/invoices/" + order.id() + "/issue", actor, form);
    }

    private Reply record(Actor actor, Order order, String account, String reference, long amount) {
        var form = new LinkedMultiValueMap<String, Object>();
        form.add("orderCode", order.code());
        form.add("bankAccountId", account);
        form.add("reference", reference);
        form.add("amount", String.valueOf(amount));
        form.add("paidAt", Instant.now().minusSeconds(60).toString());
        form.add("memo", order.code());
        form.add("files", new ByteArrayResource(("%PDF-1.4 " + UUID.randomUUID()).getBytes()) {
            @Override public String getFilename() { return "proof.pdf"; }
        });
        return multipart("/api/commerce/ops/payments", actor, form);
    }

    private JsonNode activation(Actor actor, Order order) throws Exception {
        var reply = send(HttpMethod.GET, "/api/commerce/ops/activations", actor, null);
        assertEquals(200, reply.status(), reply.body().toString());
        return find(reply.body(), "id", order.id());
    }

    private List<JsonNode> refunds(Actor actor, Order order) throws Exception {
        var reply = send(HttpMethod.GET, "/api/commerce/ops/payments", actor, null);
        assertEquals(200, reply.status(), reply.body().toString());
        var mine = new ArrayList<JsonNode>();
        for (var row : reply.body().path("refunds")) {
            if (order.code().equals(row.path("transfer_code").asText())) mine.add(row);
        }
        return mine;
    }

    private JsonNode customerOrder(Order order) throws Exception {
        var reply = send(HttpMethod.GET, "/api/commerce/workspaces/" + order.wid(), owner, null);
        assertEquals(200, reply.status(), reply.body().toString());
        return find(reply.body().path("orders"), "id", order.id());
    }

    private static JsonNode find(JsonNode rows, String key, String value) {
        for (var row : rows) if (value.equals(row.path(key).asText())) return row;
        return fail("Missing " + value + " in " + rows);
    }

    private Reply send(HttpMethod method, String path, Actor actor, Object body) throws Exception {
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (actor != null) headers.setBearerAuth(actor.token());
        String text = body == null ? null : json.writeValueAsString(body);
        if (actor == null) {
            // HttpURLConnection cannot read a 401 answer to a streamed body.
            var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create(http.getRootUri() + path))
                    .header("Content-Type", "application/json")
                    .method(method.name(), java.net.http.HttpRequest.BodyPublishers.ofString(text == null ? "" : text)).build();
            var answer = java.net.http.HttpClient.newHttpClient().send(request, java.net.http.HttpResponse.BodyHandlers.ofString());
            return reply(answer.statusCode(), answer.body());
        }
        var response = http.exchange(path, method, new HttpEntity<>(text, headers), String.class);
        return reply(response.getStatusCode().value(), response.getBody());
    }

    private Reply multipart(String path, Actor actor, LinkedMultiValueMap<String, Object> form) {
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        headers.setBearerAuth(actor.token());
        var response = http.exchange(path, HttpMethod.POST, new HttpEntity<>(form, headers), String.class);
        return reply(response.getStatusCode().value(), response.getBody());
    }

    private Reply reply(int status, String text) {
        JsonNode parsed = json.createObjectNode();
        if (text != null) {
            try {
                parsed = json.readTree(text);
            } catch (com.fasterxml.jackson.core.JsonProcessingException notJson) {
                parsed = json.getNodeFactory().textNode(text);
            }
        }
        return new Reply(status, parsed);
    }

    // Races: hold the workspace so that both requests queue behind it, in the given order, then let go.

    private interface Request { Reply run() throws Exception; }

    private static Reply call(Request request) {
        try {
            return request.run();
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }

    private List<Reply> race(Order order, Supplier<Reply> first, Supplier<Reply> second) throws Exception {
        db.setAutoCommit(false);
        CompletableFuture<Reply> one, two;
        try {
            scalar("select id from commerce.workspace where id='" + order.wid() + "' for update");
            one = CompletableFuture.supplyAsync(first);
            waitForBlocked(1);
            two = CompletableFuture.supplyAsync(second);
            waitForBlocked(2);
        } finally {
            db.rollback();
            db.setAutoCommit(true);
        }
        return List.of(one.get(30, TimeUnit.SECONDS), two.get(30, TimeUnit.SECONDS));
    }

    private void waitForBlocked(int count) throws Exception {
        for (int attempt = 0; attempt < 200; attempt++) {
            scalar("select pg_stat_clear_snapshot()");
            if (Integer.parseInt(scalar("select count(*) from pg_stat_activity where datname=current_database() "
                    + "and wait_event_type='Lock'")) >= count) return;
            Thread.sleep(50);
        }
        fail("Requests did not queue behind the workspace lock");
    }

    private static List<Integer> statuses(List<Reply> replies) {
        return replies.stream().map(Reply::status).sorted().toList();
    }

    private void execute(String sql) throws SQLException {
        try (var st = db.createStatement()) { st.execute(sql); }
    }

    private void quietly(String sql) {
        try { execute(sql); } catch (SQLException ignored) { /* nothing of this kind was created */ }
    }

    private String scalar(String sql) throws SQLException {
        try (var st = db.createStatement(); var rs = st.executeQuery(sql)) {
            assertTrue(rs.next(), sql);
            return rs.getString(1);
        }
    }
}
