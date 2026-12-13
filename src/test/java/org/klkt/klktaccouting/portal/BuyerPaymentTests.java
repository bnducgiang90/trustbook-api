package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.web.multipart.EvidenceUpload;
import org.klkt.klktaccouting.service.commerce.PaymentService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@ScratchDatabaseTest
@Transactional
class BuyerPaymentTests {
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired PaymentService payments;
    @Autowired org.klkt.klktaccouting.service.commerce.SettlementService settlements;
    private final UUID wid = UUID.randomUUID();
    private final UUID id = UUID.randomUUID();
    private ObjectNode request;

    @BeforeEach void setup() {
        jdbc.update("insert into commerce.workspace(id,name) values(?,?)",wid,"Lab");
        jdbc.update("insert into commerce.membership(workspace,user_id,role) values(?,'lab','owner'),(?,'reader','viewer')",wid,wid);
        jdbc.update("""
            insert into commerce.orders(id,workspace,created_by,buyer_name,buyer_tax,address,email,plan,months,offer_version,
            terms_version,terms,monthly,discount,tax_label,tax,total,units,seats,bank_name,bank_account,beneficiary,transfer_code,
            bank_bin,expires) values(?,?,'lab','Lab','','Lab','lab@example.test','lab',1,'v1','v1','Lab terms',100,0,'test',0,
            100,1,1,'Lab','000000','Lab','TB000971','000000',now()+interval '1 day')
            """,id,wid);
        request = mapper.createObjectNode().put("wid",wid.toString()).put("id",id.toString()).put("uid","lab")
                .put("amount",100).put("bank","Lab").put("paidAt",Instant.now().toString()).put("agent","test").put("ip","127.0.0.1");
    }

    @Test void claimDoesNotSettleAndFileRoundTrips() throws Exception {
        byte[] data = "%PDF-Lab".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        var file = EvidenceUpload.prepare(new MockMultipartFile("file","lab.pdf","text/plain",data),"lab","customer",wid,1024);
        request.set("file",file);
        var claim = payments.claim(request);
        assertEquals("confirming",claim.path("state").asText());
        assertEquals(0,jdbc.queryForObject("select allocated from commerce.orders where id=?",Long.class,id));
        assertEquals(1,jdbc.queryForObject("select count(*) from commerce.notice where order_id=?",Integer.class,id));
        var download = mapper.createObjectNode().put("uid","lab").put("verified",false);
        download.set("id",file.get("id"));
        assertArrayEquals(data,payments.download(download).required("content").binaryValue());
        assertEquals("TB404",assertThrows(SQLException.class,()->payments.download(download.put("uid","reader"))).getSQLState());
    }

    @Test void viewerCanPrintButCannotClaim() throws Exception {
        request.put("uid","reader").put("kind","contract");
        assertEquals("Lab terms",payments.print(request).at("/order/terms").asText());
        assertEquals(100,payments.qr(request).path("left").asInt());
        assertEquals("TB403",assertThrows(SQLException.class,()->payments.claim(request)).getSQLState());
    }

    @Test void rejectsOtherWorkspace() {
        request.put("wid",UUID.randomUUID().toString());
        assertEquals("TB404",assertThrows(SQLException.class,()->payments.qr(request)).getSQLState());
    }

    @Test void rejectsExcessAmount() {
        request.put("amount",201);
        assertEquals("TB400",assertThrows(SQLException.class,()->payments.claim(request)).getSQLState());
    }

    private ObjectNode receipt(int amount,String memo) {
        return mapper.createObjectNode().put("reference",UUID.randomUUID().toString()).put("source","lab")
                .put("memo",memo).put("amount",amount).put("sourceAt","2026-11-12T09:00:00.000Z");
    }

    @Test void partialThenFullPaymentAndActivationAreIdempotent() throws Exception {
        var partial=receipt(40,"pay tb000971");
        assertEquals("allocated",settlements.receive(partial).path("state").asText());
        assertEquals("allocated",settlements.receive(partial).path("state").asText());
        assertEquals(40,jdbc.queryForObject("select allocated from commerce.orders where id=?",Long.class,id));
        assertEquals("review",settlements.receive(receipt(70,"TB000971")).path("state").asText());
        assertEquals("allocated",settlements.receive(receipt(60,"TB000971")).path("state").asText());
        assertEquals(1,jdbc.queryForObject("select count(*) from commerce.invoice_request where order_id=?",Integer.class,id));
        assertEquals(1,settlements.allocated(partial).size());
        assertTrue(settlements.reminders(mapper.createObjectNode().put("days",30)).isArray());
        assertTrue(settlements.books(request).isArray());
        assertTrue(settlements.activate(request).required("activated").asBoolean());
        assertFalse(settlements.activate(request).required("activated").asBoolean());
        assertEquals(1,jdbc.queryForObject("select count(*) from commerce.notice where order_id=? and event_key like 'ready-%'",Integer.class,id));
    }

    @Test void ambiguousPaymentWaitsForManualAllocation() throws Exception {
        var payment=receipt(110,"TB000971 TB123456");
        assertEquals("review",settlements.receive(payment).path("state").asText());
        payment.put("id",id.toString()).put("applied",100);
        assertTrue(settlements.allocate(payment).required("complete").asBoolean());
        assertThrows(org.klkt.klktaccouting.exception.CommerceProblem.class,()->settlements.allocate(payment));
    }

    @Test void changedPaymentWithSameKeyIsRejected() throws Exception {
        var input=receipt(5,"unmatched");
        assertEquals("review",settlements.receive(input).path("state").asText());
        assertThrows(org.klkt.klktaccouting.exception.CommerceProblem.class,()->settlements.receive(input.put("amount",6)));
    }

    @Autowired org.klkt.klktaccouting.service.commerce.ProposalService proposals;

    private ObjectNode proposal() throws Exception {
        jdbc.update("update commerce.workspace set plan='Mini', ends=now()+interval '1 month' where id=?",wid);
        jdbc.update("update commerce.orders set state='expired' where id=?",id);
        jdbc.update("""
            insert into commerce.offer(plan,version,monthly,tax_label,tax_bps,units,seats,terms_version,terms,
                bank_name,bank_account,beneficiary,enabled,effective_from)
            values('Basic','sample',100,'Lab',1000,2,3,'v1','Sample','Lab','LAB001','Lab',true,now()-interval '1 day')
            """);
        var input=mapper.createObjectNode().put("workspace",wid.toString()).put("toPlan","Basic")
                .put("months",1).put("effectiveAt",Instant.now().plusSeconds(300).toString());
        var lines=input.putArray("lines");
        lines.addObject().put("label","Plan").put("amount",105).put("taxBps",1000);
        lines.addObject().put("label","Credit").put("amount",-5).put("taxBps",1000);
        var scope=mapper.createObjectNode().put("uid","sales-lab");
        var result=proposals.prepare(scope,input);
        assertEquals(11,result.required("tax").asInt());
        assertEquals(111,result.required("total").asInt());
        scope.set("id",result.required("id"));
        return scope;
    }

    @Test void separateApprovalAndAcceptance() throws Exception {
        var scope=proposal();
        assertEquals("sent",proposals.approve(scope.put("uid","approver-lab")).required("state").asText());
        assertTrue(proposals.list(scope).get(0).required("lines").isTextual());
        scope.put("wid",wid.toString()).put("uid","lab");
        var consent=mapper.createObjectNode().put("consent",true);
        var order=proposals.accept(scope,consent);
        assertEquals(111,order.required("total").asInt());
        assertEquals(scope.required("id"),order.required("quote_id"));
        assertThrows(org.klkt.klktaccouting.exception.CommerceProblem.class,()->proposals.accept(scope,consent));
    }

    @Test void preparerCannotApproveOwnProposal() throws Exception {
        var scope=proposal();
        assertThrows(org.klkt.klktaccouting.exception.CommerceProblem.class,()->proposals.approve(scope));
    }

    @Autowired org.klkt.klktaccouting.service.commerce.ConsoleService console;

    @Test void staffQueuesAndNoticesUseTheCurrentSchema() throws Exception {
        var scope=mapper.createObjectNode().put("uid","ops-lab");
        scope.putArray("roles").add("ops").add("legal");
        var overview=console.overview(scope);
        assertEquals(6,overview.size());
        assertEquals("payments",overview.get(0).required("key").asText());
        assertTrue(overview.get(0).required("targetMinutes").asInt()>0);
        assertTrue(console.invoices(scope).isArray());
        assertTrue(console.requests(scope).isArray());
        assertTrue(console.activations(scope).isArray());
        assertTrue(console.receipts(scope).isArray());
        assertTrue(console.bookReviews(scope).isArray());
        assertTrue(console.checkLater(scope).isArray());
        assertTrue(console.log(scope).isArray());
        assertEquals(5,console.declineReasons(scope).size());
        assertTrue(console.notices(scope).required("items").isArray());
        console.readNotices(scope);
        assertEquals(0,console.notices(scope).required("unread").asInt());
    }

    @Test void receiptRequiresAnotherReviewer() throws Exception {
        var payment=receipt(110,"TB000971 TB123456");
        settlements.receive(payment);
        var operator=mapper.createObjectNode().put("uid","ops-lab");
        payment.put("action","refund").put("evidence","Lab review");
        operator.set("id",console.propose(operator,payment).required("id"));
        var decision=mapper.createObjectNode().put("approve",true);
        assertThrows(org.klkt.klktaccouting.exception.CommerceProblem.class,()->console.decideReceipt(operator,decision));
    }

    @Autowired org.klkt.klktaccouting.service.commerce.CashDeskService cash;

    @Test void operatorRecordsExcessAndReviewerApprovesOnlyTheBalance() throws Exception {
        UUID account=UUID.randomUUID();
        jdbc.update("""
            insert into commerce.bank_account(id,bin,bank_name,account_no,holder,state,proposed_by)
            values(?,'970436','Lab','LAB123','Lab','retired','lab')
            """,account);
        var operator=mapper.createObjectNode().put("uid","lab-staff");
        var input=mapper.createObjectNode().put("account",account.toString()).put("reference","LAB-"+id)
                .put("code","TB000971").put("memo","TB000971").put("action","split").put("amount",110)
                .put("paidAt",Instant.now().minusSeconds(120).toString());
        var file=new MockMultipartFile("files","lab.pdf","application/pdf","%PDF-Split".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        input.putArray("files").add(EvidenceUpload.prepare(file,"lab-staff","operator",null,1024));
        var entry=cash.record(operator,input);
        assertEquals("split",entry.required("action").asText());
        assertEquals(1,cash.queues(operator).required("entries").size());
        var reviewer=mapper.createObjectNode().put("uid","lab-reviewer");
        reviewer.set("id",entry.required("id"));
        var approved=cash.decide(reviewer,mapper.createObjectNode().put("approve",true));
        assertTrue(approved.required("paid").asBoolean());
        assertEquals(100,approved.required("applied").asInt());
        assertEquals(10,approved.required("refund").asInt());
        assertEquals(10,jdbc.queryForObject("select amount from commerce.refund where order_id=?",Integer.class,id));
        assertEquals(1,cash.queues(operator).required("done").size());
        var today=java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh")).toString();
        assertEquals(1,cash.export(operator.put("from",today).put("to",today)).size());
    }
}
