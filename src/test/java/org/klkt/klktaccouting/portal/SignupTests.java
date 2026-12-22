package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.service.commerce.BillingService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import java.sql.SQLException;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

import org.klkt.klktaccouting.service.commerce.SignupService;
import org.klkt.klktaccouting.service.commerce.InvitationService;
import org.klkt.klktaccouting.exception.CommerceProblem;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;

@ScratchDatabaseTest
@Transactional
class SignupTests {
    @Autowired SignupService signup;
    @Autowired InvitationService invitations;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    private ObjectNode scope;
    private ObjectNode input;

    @BeforeEach void fixture() {
        jdbc.update("""
                insert into commerce.offer(plan,version,monthly,tax_label,tax_bps,units,seats,terms_version,terms,
                    bank_name,bank_account,beneficiary,enabled,effective_from)
                values('Basic','lab-order',499000,'Lab',1000,2,3,'v1','Sample','Lab','LAB001','Lab',true,now()-interval '1 day')
                """);
        String user=jdbc.queryForObject("select u_id from public.k_users order by id limit 1",String.class);
        jdbc.update("update public.k_users set email='trial@example.test' where u_id=?",user);
        scope=mapper.createObjectNode().put("uid",user).put("trial",true);
        input=mapper.createObjectNode().put("requestId",UUID.randomUUID().toString()).put("consent",true)
                .put("buyer","Lab").put("buyerKind","person").put("address","Lab").put("email","lab@example.test")
                .put("plan","Basic").put("version","lab-order").put("termsVersion","v1").put("months",12)
                .put("total",5928120).put("phone","0900000000");
        input.putObject("unit").put("mst","9900000012").put("name","Trial").put("mode","sme")
                .put("opened","2026-01-01").put("address","Lab");
    }

    @Test void paidRetryKeepsRequestAndOrder() throws Exception {
        scope.put("trial",false);
        var original=signup.create(signup.prepare(scope,input));
        assertEquals(original,signup.create(signup.prepare(scope,input)));
        assertEquals("awaiting_payment",signup.status(original).get("status").asText());
    }

    @Test void trialRejectsReusedEmail() throws Exception {
        var trial=signup.create(signup.prepare(scope,input));
        assertEquals(14,trial.required("days").asInt());
        input.put("requestId",UUID.randomUUID().toString());
        input.withObject("/unit").put("mst","9900000022");
        var next=signup.prepare(scope,input);
        assertTrue(assertThrows(CommerceProblem.class,()->signup.create(next)).getMessage().contains("Email"));
    }

    @Test void trialRejectsReusedTaxCode() throws Exception {
        var prepared=signup.prepare(scope,input);
        signup.create(prepared);
        input.put("requestId",UUID.randomUUID().toString());
        var second=signup.prepare(scope,input);
        assertTrue(assertThrows(CommerceProblem.class,()->signup.create(second)).getMessage().contains("thuế"));
    }

    @Test void invitationCountsOnceAndCanBeAcceptedTwice() throws Exception {
        var trial=signup.create(signup.prepare(scope,input));
        scope.set("wid",trial.required("workspace"));
        var recipient=jdbc.queryForObject("select u_id from public.k_users where u_id<>? limit 1",String.class,scope.get("uid").asText());
        jdbc.update("update public.k_users set email='reader@example.test' where u_id=?",recipient);
        var invite=mapper.createObjectNode().put("email","Reader@example.test").put("role","viewer");
        var first=invitations.invite(scope,invite);
        assertTrue(first.has("mailed"));
        var retry=invitations.invite(scope,invite);
        assertFalse(retry.has("mailed"));
        assertEquals(first.required("id"),retry.required("id"));
        var accept=mapper.createObjectNode().put("uid",recipient);
        accept.set("id",first.get("id"));
        assertEquals(invitations.accept(accept),invitations.accept(accept));
        assertEquals("viewer",jdbc.queryForObject("select role from commerce.membership where workspace=?::uuid and user_id=?",
                String.class,scope.get("wid").asText(),recipient));
        // DT01: Basic trial has 5 seats (owner + reader + 3 more invites = 5; 6th seat blocked with TB409)
        for (int i = 3; i <= 5; i++) {
            invite.put("email", "seat" + i + "@example.test");
            invitations.invite(scope, invite);
        }
        invite.put("email","another@example.test");
        assertEquals("TB409",assertThrows(SQLException.class,()->invitations.invite(scope,invite)).getSQLState());
    }

    @Autowired org.klkt.klktaccouting.service.commerce.EnrollmentService enrollment;
    @Autowired org.klkt.klktaccouting.service.commerce.OpeningService opening;

    private ObjectNode trialScope() throws Exception {
        var result=signup.create(signup.prepare(scope,input));
        scope.set("id",result.required("request"));
        scope.set("wid",result.required("workspace"));
        scope.set("actor",scope.required("uid"));
        return scope;
    }

    @Test void opensOnceWithManagerAndFinancialYear() throws Exception {
        var request=trialScope();
        opening.settle(request);
        opening.settle(request);
        assertEquals("approved",jdbc.queryForObject("select status from commerce.unit_request where id=?::uuid",
                String.class,scope.get("id").asText()));
        assertEquals(1,jdbc.queryForObject("select count(*) from public.tbldmnamtaichinh where mst='9900000012' and namtc=2026",Integer.class));
        assertEquals("manager",jdbc.queryForObject("select role from portal_v2.unit_access where mst='9900000012' and user_id=?",
                String.class,scope.get("uid").asText()));
    }

    @Test void draftSubmissionAndLegalReviewPreserveHistory() throws Exception {
        trialScope();
        assertEquals(0,enrollment.draft(scope).required("version").asInt());
        var unit=(ObjectNode)input.required("unit");
        unit.put("authorized",true).put("email","trial@example.test").put("mst","9900000022");
        assertEquals(1,enrollment.save(scope,unit).required("version").asInt());
        assertEquals("9900000022",enrollment.draft(scope).required("mst").asText());
        var applied=enrollment.apply(scope,unit.put("draftVersion",1));
        scope.set("id",applied.required("id"));
        assertEquals(0,enrollment.draft(scope).required("version").asInt());
        enrollment.take(scope);
        enrollment.needInfo(scope,mapper.createObjectNode().put("message","Please supply evidence"));
        assertEquals("in_review",enrollment.reply(scope,mapper.createObjectNode().put("message","Evidence attached")).get("status").asText());
        enrollment.decide(scope,mapper.createObjectNode().put("approve",false).put("evidence","Reviewed").put("declineCode","other"));
        assertEquals(5,jdbc.queryForObject("select jsonb_array_length(history) from commerce.unit_request where id=?::uuid and status='declined'",
                Integer.class,scope.get("id").asText()));
    }

    @Test void failedLinkRollsBackOrganizationYearAndAccess() throws Exception {
        trialScope();
        jdbc.update("update commerce.workspace set plan='Mini' where id=?::uuid",scope.get("wid").asText());
        scope.put("automatic",true);
        var review=mapper.createObjectNode().put("approve",true).put("evidence","Lab");
        var failure=assertThrows(CommerceProblem.class,()->enrollment.decide(scope,review));
        assertTrue(failure.getMessage().contains("loại đơn vị"));
        assertEquals(1,jdbc.queryForObject("select count(*) from public.k_orgs where tax_code='9900000012'",Integer.class));
        org.springframework.test.context.transaction.TestTransaction.end();
        assertEquals(0,jdbc.queryForObject("select count(*) from public.k_orgs where tax_code='9900000012'",Integer.class));
        assertEquals(0,jdbc.queryForObject("select count(*) from public.tbldmnamtaichinh where mst='9900000012'",Integer.class));
        assertEquals(0,jdbc.queryForObject("select count(*) from portal_v2.unit_access where mst='9900000012'",Integer.class));
    }

    @Test void manualReviewIsQueuedOnlyOnce() throws Exception {
        trialScope();
        jdbc.update("update commerce.unit_request set open_now=false where id=?::uuid",scope.get("id").asText());
        opening.settle(scope);
        opening.settle(scope);
        assertEquals(2,jdbc.queryForObject("select jsonb_array_length(history) from commerce.unit_request where id=?::uuid and status='pending'",
                Integer.class,scope.get("id").asText()));
    }
}
