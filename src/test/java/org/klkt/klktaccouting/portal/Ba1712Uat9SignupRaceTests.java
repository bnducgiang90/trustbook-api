package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.repository.commerce.SignupRepository;
import org.klkt.klktaccouting.service.commerce.OpeningService;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * UAT-9 BUG-05 (DT02): two buyers send the real trial signup at the same time; the loser gets the usual conflict.
 * Both pass the signup checks before either writes, so the database alone picks the winner, on whichever of its
 * unique indexes the loser meets first. The winner writes every row a real signup writes.
 */
@ScratchDatabaseTest
@AutoConfigureMockMvc(addFilters = false)
class Ba1712Uat9SignupRaceTests {
    private static final String MST_TRIED = "Mã số thuế này đã dùng thử. Đặt hàng để tiếp tục dùng TrustBook.";
    private static final String EMAIL_TRIED = "Email này đã dùng thử. Đặt hàng để tiếp tục dùng TrustBook.";
    private static final int ROUNDS = 10;

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @SpyBean SignupRepository repository;
    // Opening the winner's book happens after the signup is committed; it is not part of the race.
    @MockBean OpeningService opening;

    private final String run = String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 999_999));
    private final String terms = "race-" + run;
    private Connection db;

    private record Buyer(String uid, String email, String plan, String mst) {}
    private record Answer(int status, JsonNode body) {}

    @BeforeEach
    void offers() throws SQLException {
        String url = System.getenv("TB_TEST_JDBC_URL");
        assertTrue(url.matches("jdbc:postgresql://localhost:5433/trustbook_agent_test"));
        db = DriverManager.getConnection(url, System.getenv("TB_TEST_DB_USER"), System.getenv("TB_TEST_DB_PASSWORD"));
        for (String plan : List.of("Basic", "Pro"))
            execute("""
                insert into commerce.offer(plan,version,monthly,tax_label,tax_bps,units,seats,terms_version,terms,
                    bank_name,bank_account,beneficiary,enabled)
                values('%s','%s',499000,'VAT',1000,5,5,'%s','Terms','Bank','001','TB',true)""".formatted(plan, terms, terms));
    }

    /** The signups commit, so their rows are removed by hand. */
    @AfterEach
    void clean() throws SQLException {
        try (Connection closing = db) {
            String mine = "select workspace from commerce.membership where user_id like 'race-" + run + "-%'";
            execute("create temp table race_ws as " + mine);
            for (String table : List.of("trial_identity_claim", "trial_unit_relation", "trial", "unit_request", "notice",
                    "membership"))
                execute("delete from commerce." + table + " where workspace in (select workspace from race_ws)");
            execute("delete from commerce.workspace where id in (select workspace from race_ws)");
            execute("delete from commerce.offer where version = '" + terms + "'");
            execute("delete from public.k_users where u_id like 'race-" + run + "-%'");
        }
    }

    @Test
    void sameTaxCodeAtTheSameTimeOnTwoPlansIsAConflict() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            String mst = "94" + run + "%02d".formatted(round);
            race(round, buyer("m" + round + "a", "Basic", mst), buyer("m" + round + "b", "Pro", mst), MST_TRIED);
            assertEquals("1", scalar("select count(*) from commerce.trial where mst = '" + mst + "'"));
        }
    }

    @Test
    void sameEmailAtTheSameTimeForOnePlanIsAConflict() throws Exception {
        for (int round = 0; round < 3; round++) {
            String email = "race-" + run + "-" + round + "@example.test";
            var first = new Buyer("race-" + run + "-e" + round + "a", email, "Basic", "95" + run + "%02d".formatted(round));
            var second = new Buyer("race-" + run + "-e" + round + "b", email, "Basic", "96" + run + "%02d".formatted(round));
            account(first);
            account(second);
            race(round, first, second, EMAIL_TRIED);
            assertEquals("1", scalar("select count(*) from commerce.trial where email = '" + email + "'"));
        }
    }

    /** A unique violation nobody mapped stays a fault, even when its name only looks like a mapped one. */
    @Test
    void anUnknownConstraintStaysAServerError() throws Exception {
        var unknown = new PSQLException(new ServerErrorMessage(("SERROR\0C23505\0Mduplicate key value violates unique "
                + "constraint \"trial_primary_mst_uq_copy\"\0ntrial_primary_mst_uq_copy\0\0")));
        assertEquals("trial_primary_mst_uq_copy", unknown.getServerErrorMessage().getConstraint());
        doThrow(unknown).when(repository).trial(any());
        var answer = signUp(buyer("x", "Basic", "97" + run + "00"));
        assertEquals(500, answer.status(), answer.body().toString());
        assertEquals("Hệ thống gặp lỗi. Vui lòng thử lại sau.", answer.body().path("message").asText());
        assertEquals("0", scalar("select count(*) from commerce.membership where user_id = 'race-" + run + "-x'"));
    }

    private void race(int round, Buyer first, Buyer second, String message) throws Exception {
        var bothChecked = new CyclicBarrier(2);
        doAnswer(call -> {
            Object checked = call.callRealMethod();
            bothChecked.await(20, TimeUnit.SECONDS);
            return checked;
        }).when(repository).checks(any());

        var one = CompletableFuture.supplyAsync(() -> signUp(first));
        var two = CompletableFuture.supplyAsync(() -> signUp(second));
        var answers = List.of(one.get(60, TimeUnit.SECONDS), two.get(60, TimeUnit.SECONDS));

        var lost = answers.stream().filter(answer -> answer.status() != 200).toList();
        String seen = "round " + round + ": " + answers;
        assertEquals(1, lost.size(), seen);
        assertEquals(409, lost.get(0).status(), seen);
        assertEquals(message, lost.get(0).body().path("message").asText(), seen);
        // The loser is rolled back completely.
        assertEquals("1", scalar("select count(*) from commerce.membership where user_id in ('"
                + first.uid() + "','" + second.uid() + "')"), seen);
    }

    private Buyer buyer(String name, String plan, String mst) throws SQLException {
        var buyer = new Buyer("race-" + run + "-" + name, "race-" + run + "-" + name + "@example.test", plan, mst);
        account(buyer);
        return buyer;
    }

    private void account(Buyer buyer) throws SQLException {
        execute("""
            insert into public.k_users(u_id,username,email,hash_password,password,org_id,org_u_id,fullname)
            values('%1$s','%1$s','%2$s','x','x',1,'org-race','Race')""".formatted(buyer.uid(), buyer.email()));
    }

    private Answer signUp(Buyer buyer) {
        var body = json.createObjectNode().put("plan", buyer.plan()).put("consent", true).put("termsVersion", terms)
                .put("requestId", UUID.randomUUID().toString());
        body.putObject("unit").put("mst", buyer.mst()).put("name", "Don vi dang ky cung luc").put("address", "Ha Noi")
                .put("opened", LocalDate.now().withDayOfMonth(1).toString()).put("mode", "sme");
        try {
            var response = mvc.perform(post("/api/commerce/signup/trial")
                    .requestAttr("user", Map.of("uid", buyer.uid()))
                    .contentType("application/json").content(json.writeValueAsBytes(body))).andReturn().getResponse();
            return new Answer(response.getStatus(), json.readTree(response.getContentAsString(StandardCharsets.UTF_8)));
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }

    private void execute(String sql) throws SQLException {
        try (Statement statement = db.createStatement()) {
            statement.execute(sql);
        }
    }

    private String scalar(String sql) throws SQLException {
        try (Statement statement = db.createStatement(); var rows = statement.executeQuery(sql)) {
            assertTrue(rows.next());
            return rows.getString(1);
        }
    }
}
