package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.bcrypt.BCrypt;

import java.sql.*;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * FEAT-FISCAL-YEAR-01 through the real HTTP API. Years are relative to the current Vietnam year ({@code now});
 * fixtures are committed under random tax codes and removed after each test.
 */
@EnabledIfEnvironmentVariable(named = "TB_TEST_JDBC_URL", matches = ".+/(trustbook_test|trustbook_agent_test)")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "database.connections[0].name=businessdb", "database.connections[0].initializePool=true",
        "database.connections[0].url=${TB_TEST_JDBC_URL}", "database.connections[0].username=${TB_TEST_DB_USER}",
        "database.connections[0].password=${TB_TEST_DB_PASSWORD}", "trustbook.service-mail=false"})
class FiscalYearHttpTests {
    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final String PASSWORD = "Fy-" + UUID.randomUUID();

    private final ObjectMapper json = new ObjectMapper();
    private final LocalDate today = LocalDate.now(VIETNAM);
    private final int now = today.getYear();

    @Autowired TestRestTemplate http;

    private Connection db;
    private final List<String> units = new ArrayList<>();
    private final List<String> users = new ArrayList<>();
    private final List<String> workspaces = new ArrayList<>();
    private final List<String> metadata = new ArrayList<>();

    private record Actor(String uid, String name, String fullName, String token, JsonNode session) {}
    private record Reply(int status, JsonNode body) {
        String code() { return body.path("code").asText(); }
        String message() { return body.path("message").asText(); }
    }

    @BeforeEach void open() throws SQLException {
        String url = System.getenv("TB_TEST_JDBC_URL");
        assertEquals("jdbc:postgresql://localhost:5433/trustbook_agent_test", url);
        db = DriverManager.getConnection(url, System.getenv("TB_TEST_DB_USER"), System.getenv("TB_TEST_DB_PASSWORD"));
    }

    @AfterEach void remove() throws SQLException {
        try (Connection c = db) {
            var tables = new ArrayList<String>();
            try (var st = c.createStatement(); var rs = st.executeQuery("""
                    select format('%I.%I', c.table_schema, c.table_name) from information_schema.columns c
                    join information_schema.tables t using (table_schema, table_name)
                    where c.column_name = 'mst' and t.table_type = 'BASE TABLE'
                      and c.table_schema in ('public', 'portal_v2', 'purchase', 'commerce')""")) {
                while (rs.next()) tables.add(rs.getString(1));
            }
            // Locks first: they guard the other rows. Then a few passes for foreign keys.
            tables.sort(Comparator.comparing((String t) -> t.contains("lock") ? 0 : 1));
            String list = "'" + String.join("','", units) + "'";
            for (int pass = 0; pass < 4 && !units.isEmpty(); pass++) {
                for (String table : tables) quietly("delete from " + table + " where mst in (" + list + ")");
            }
            for (String uid : users) quietly("delete from public.k_users where u_id='" + uid + "'");
            for (String mst : units) quietly("delete from public.k_orgs where tax_code='" + mst + "'");
            for (String workspace : workspaces) {
                for (String table : new String[]{"sample_session", "sample_workspace", "membership"}) {
                    quietly("delete from commerce." + table + " where workspace='" + workspace + "'");
                }
                quietly("delete from commerce.workspace where id='" + workspace + "'");
            }
            for (String table : metadata) quietly("delete from public.k_metadata where table_name='" + table + "' and created_by='fy-test'");
        }
    }

    // FY01, FY06, FY21, FY22, FY30
    @Test void aManagerAddsTheNextYearOfTheirOwnUnit() throws Exception {
        String a = unit(now - 3, now - 2, now - 1);
        String b = unit(now);
        workflow(a);
        warehouse(a);
        var manager = user(a, "manager");
        var accountant = user(a, "accountant");
        var other = user(b, "manager");

        var refused = addYear(accountant, a, now);
        assertEquals(403, refused.status(), refused.body().toString());
        assertEquals("not_manager", refused.code());
        assertEquals(403, addYear(other, a, now).status());
        assertEquals(3, years(a).size());

        // A tax code in the body is ignored: the year goes to the unit of the request.
        var own = send(HttpMethod.POST, "/api/portal/access/years", other, b, null,
                json.createObjectNode().put("year", now + 1).put("mst", a));
        assertEquals(200, own.status(), own.body().toString());
        assertEquals(List.of(now + 1, now), years(b));
        assertEquals(3, years(a).size());

        // A stale year header does not stop this path.
        var added = send(HttpMethod.POST, "/api/portal/access/years", manager, a, 1999, json.createObjectNode().put("year", now));
        assertEquals(200, added.status(), added.body().toString());
        var body = added.body();
        assertTrue(body.path("created").asBoolean());
        assertEquals(now, body.path("year").asInt());
        assertEquals("[" + now + "," + (now - 1) + "," + (now - 2) + "," + (now - 3) + "]", body.path("years").toString());
        assertEquals(today.getMonthValue(), body.path("openedMonths").size());
        assertEquals(LocalDate.of(now, 1, 1).toString(), body.path("openedMonths").get(0).asText());
        assertTrue(body.path("hasStock").asBoolean());
        assertEquals("Năm " + now + "|1", scalar("select string_agg(ten_namtc||'|'||trang_thai, ',') from public.tbldmnamtaichinh where mst='"
                + a + "' and namtc=" + now));

        var again = addYear(manager, a, now);
        assertEquals(200, again.status());
        assertFalse(again.body().path("created").asBoolean());
        assertEquals(0, again.body().path("openedMonths").size());

        var log = send(HttpMethod.GET, "/api/portal/access/years", accountant, a, null, null);
        assertEquals(200, log.status(), log.body().toString());
        assertEquals(1, log.body().size(), log.body().toString());
        var row = log.body().get(0);
        assertEquals(now, row.path("year").asInt());
        assertEquals(manager.fullName(), row.path("actor").asText());
        assertEquals(today.getMonthValue(), row.path("months").size());
        var at = OffsetDateTime.parse(row.path("at").asText());
        assertEquals(today, at.atZoneSameInstant(VIETNAM).toLocalDate(), row.path("at").asText());
        assertEquals(403, send(HttpMethod.GET, "/api/portal/access/years", other, a, null, null).status());
        // Without a display name the log still shows no e-mail, sign-in name or user id.
        execute("update public.k_users set fullname='' where u_id='" + manager.uid() + "'");
        assertEquals("Quản trị đơn vị", send(HttpMethod.GET, "/api/portal/access/years", accountant, a, null, null)
                .body().get(0).path("actor").asText());
        String untouched = unit(now);
        var reader = user(untouched, "manager");
        assertEquals("[]", send(HttpMethod.GET, "/api/portal/access/years", reader, untouched, null, null).body().toString());

        var listed = unitRow(manager, a);
        assertEquals(now, listed.path("default_year").asInt(), listed.toString());
        assertEquals(now + 1, listed.path("next_year").asInt(), listed.toString());
        assertEquals(today.getMonthValue() == 12 ? String.valueOf(now + 1) : "null", listed.path("remind_year").asText());
    }

    // FY10, FY23
    @Test void onlyTheNextYearAsAJsonIntegerIsAccepted() throws Exception {
        String a = unit(now - 3, now - 2, now - 1);
        var manager = user(a, "manager");
        for (int year : new int[]{now - 4, now + 2}) {
            var reply = addYear(manager, a, year);
            assertEquals(409, reply.status(), reply.body().toString());
            assertEquals("year_not_next", reply.code());
        }
        for (Object body : new Object[]{"{\"year\":\"abc\"}", "{\"year\":\"" + now + "\"}", "{\"year\":" + now + ".5}", "{}", ""}) {
            var reply = send(HttpMethod.POST, "/api/portal/access/years", manager, a, null, body);
            assertEquals(400, reply.status(), body + " " + reply.body());
            assertEquals("validation_failed", reply.code(), body.toString());
        }
        execute("delete from portal_v2.unit_access where mst='" + a + "' and user_id='" + manager.uid() + "'");
        var revoked = addYear(manager, a, now);
        assertEquals(403, revoked.status(), revoked.body().toString());
        assertEquals("not_manager", revoked.code());
        assertEquals(3, years(a).size());
        assertEquals("0", scalar("select count(*) from portal_v2.year_log where mst='" + a + "'"));
    }

    // FY02, FY03, FY15
    @Test void theNewYearTakesVouchersFromNumberOneAndOpensFromTheLedger() throws Exception {
        String a = unit(now - 3, now - 2, now - 1);
        workflow(a);
        chart(a);
        openingDate(a, now - 3);
        balance(a, "111", 100_000_000);
        var manager = user(a, "manager");
        var accountant = user(a, "accountant");
        member(a, manager, true);
        member(a, accountant, false);
        ledger(a, (now - 1) + "-06-01", "111", 50_000_000, 0);
        ledger(a, (now - 1) + "-07-01", "111", 0, 30_000_000);
        execute("insert into public.tblchungtu_hdr(id,mst,kyhieu_ct,stt_gs,loai_chungtu,ngay_ct) values ('" + a + "-old','" + a
                + "','PT" + yy(now - 1) + "-4',9,'PT','" + (now - 1) + "-06-01')");

        assertEquals(200, addYear(manager, a, now).status());
        assertEquals("120000000", opening111(manager, a));
        ledger(a, (now - 1) + "-12-31", "111", 5_000_000, 0);
        assertEquals("125000000", opening111(manager, a));

        post(a, accountant, manager, 1_000_000);
        assertEquals("PT" + yy(now) + "-1|1", voucherNumber(a, now));
        assertEquals("PT" + yy(now - 1) + "-4|9", voucherNumber(a, now - 1));
    }

    // FY04
    @Test void oldVouchersOfTheNewYearAreContinued() throws Exception {
        String a = unit(now - 1);
        workflow(a);
        chart(a);
        var manager = user(a, "manager");
        var accountant = user(a, "accountant");
        member(a, manager, true);
        member(a, accountant, false);
        execute("insert into public.tblchungtu_hdr(id,mst,kyhieu_ct,stt_gs,loai_chungtu,ngay_ct) values ('" + a + "-old','" + a
                + "','PT" + yy(now) + "-7',7,'PT','" + now + "-01-02')");
        assertEquals(200, addYear(manager, a, now).status());
        post(a, accountant, manager, 1_000_000);
        assertEquals("PT" + yy(now) + "-7,PT" + yy(now) + "-8",
                scalar("select string_agg(kyhieu_ct, ',' order by kyhieu_ct) from public.tblchungtu_hdr where mst='" + a + "'"));
    }

    // FY16, FY34, FY38, FY40
    @Test void openingFiguresStayWithTheFirstYearOnEveryWritePath() throws Exception {
        int first = now - 3;
        String a = unit(first, now - 2, now - 1);
        chart(a);
        openingDate(a, first);
        balance(a, "111", 100_000_000);
        warehouse(a);
        execute("insert into public.tbldmtaikhoan_chitiet(mst,sohieutk,ma_chitiet,ten_chitiet,du_no_dau_ky,du_co_dau_ky,su_dung,trang_thai)"
                + " values ('" + a + "','131','KH1','Khách một',3000000,0,true,1)");
        execute("insert into public.tbldmtaisan(mst,sohieutk,ma_kho,ma_nhom,ma_taisan,ten_taisan,dvt,soluong_dauky,nguyengia,haomon_luyke,giatri_conlai,trang_thai)"
                + " values ('" + a + "','211','KTS','N1','TS1','Máy một','cái',1,10000000,2000000,8000000,1)");
        var manager = user(a, "manager");
        assertEquals(200, addYear(manager, a, now).status());

        // The opening screen: the three shared tabs.
        for (String[] tab : new String[][]{
                {"accounts", "{\"rows\":[{\"account\":\"111\",\"debit\":120000000,\"credit\":0}]}"},
                {"details", "{\"rows\":[{\"account\":\"131\",\"code\":\"KH1\",\"debit\":9,\"credit\":0}]}"},
                {"assets", "{\"rows\":[{\"code\":\"TS1\",\"cost\":20000000,\"depreciation\":5000000}]}"}}) {
            assertRefused(send(HttpMethod.POST, "/api/portal/opening/" + tab[0] + "/import", manager, a, now, tab[1]), tab[0]);
        }
        // Catalog import.
        assertRefused(importRows(manager, a, now, "accounts", "update", row("sohieutk", "111", "ten_tk", "Tiền mặt", "du_no_dau_ky", 120000000)), "import accounts");
        assertRefused(importRows(manager, a, now, "accounts", "add", row("sohieutk", "111X", "ten_tk", "Mới", "du_no_dau_ky", 5)), "import new account");
        assertRefused(importRows(manager, a, now, "account-details", "update", row("sohieutk", "131", "ma_chitiet", "KH1", "ten_chitiet", "Khách một", "du_no_dau_ky", 9)), "import details");
        for (String field : new String[]{"nguyengia", "haomon_luyke"}) {
            assertRefused(importRows(manager, a, now, "assets", "update", asset("TS1", "Máy một").put(field, 1)), "import asset " + field);
        }
        // /api/dm, with the table written the ways a client can write it.
        var change = row("sohieutk", "111", "ten_tk", "Tiền mặt", "du_no_dau_ky", 120000000, "du_co_dau_ky", 0);
        for (String table : new String[]{"tbldmtaikhoan", "TBLDMTAIKHOAN", " tbldmtaikhoan "}) {
            assertRefused(dm("upsert", manager, a, now, change.deepCopy().put("table_code", table)), "upsert " + table);
            assertRefused(dm("update", manager, a, now, change.deepCopy().put("table_code", table)), "update " + table);
        }
        assertRefused(dm("taikhoan/update-balance", manager, a, now, change.deepCopy()), "update-balance without table");
        assertRefused(dm("taikhoan/update-balance", manager, a, now, change.deepCopy().put("table_code", "")), "update-balance empty table");
        assertRefused(dm("taikhoan/update-balance", manager, a, now,
                row("id", "111", "du_no_dau_ky", 120000000)), "update-balance by id");
        assertRefused(dm("upsert", manager, a, now, row("table_code", "tbldmtaikhoan_chitiet", "sohieutk", "131",
                "ma_chitiet", "KH1", "du_no_dau_ky", 9, "du_co_dau_ky", 0)), "upsert detail");
        for (String field : new String[]{"nguyengia", "haomon_luyke", "soluong_dauky"}) {
            var changed = row("table_code", "tbldmtaisan", "sohieutk", "211", "ma_kho", "KTS", "ma_nhom", "N1", "ma_taisan", "TS1",
                    "nguyengia", 10000000, "haomon_luyke", 2000000, "soluong_dauky", 1).put(field, 7);
            // As an edit: sending an existing code as an addition is answered as a taken code.
            assertRefused(dm("upsert", manager, a, now, changed.deepCopy().put("is_new", false)), "upsert asset " + field);
            assertRefused(dm("update", manager, a, now, changed), "update asset " + field);
        }
        // A year the session carries without the header is checked the same way.
        assertRefused(dm("taikhoan/update-balance", manager, a, null, change.deepCopy()), "no year header");

        assertEquals("100000000|0", scalar("select du_no_dau_ky::bigint||'|'||du_co_dau_ky::bigint from public.tbldmtaikhoan where mst='" + a + "' and sohieutk='111'"));
        assertEquals("3000000", scalar("select du_no_dau_ky::bigint from public.tbldmtaikhoan_chitiet where mst='" + a + "' and ma_chitiet='KH1'"));
        assertEquals("1|10000000|2000000", scalar("select soluong_dauky::bigint||'|'||nguyengia::bigint||'|'||haomon_luyke::bigint from public.tbldmtaisan where mst='" + a + "' and ma_taisan='TS1'"));
        assertEquals("0", scalar("select count(*) from public.tbldmtaikhoan where mst='" + a + "' and sohieutk='111X'"));

        // The first year stays editable while it is not locked.
        assertOk(send(HttpMethod.POST, "/api/portal/opening/accounts/import", manager, a, first,
                "{\"rows\":[{\"account\":\"112\",\"debit\":120000000,\"credit\":0}]}"), "first year");
        assertEquals("120000000", scalar("select du_no_dau_ky::bigint from public.tbldmtaikhoan where mst='" + a + "' and sohieutk='112'"));

        // What stays allowed: a new name with the same figures, new zero accounts, a new name or a new asset.
        var renamed = dm("upsert", manager, a, now, row("table_code", "tbldmtaikhoan", "sohieutk", "111", "ten_tk", "Tiền tại quỹ",
                "du_no_dau_ky", 100000000, "du_co_dau_ky", 0));
        assertEquals(200, renamed.status(), renamed.body().toString());
        assertEquals("Tiền tại quỹ", scalar("select ten_tk from public.tbldmtaikhoan where mst='" + a + "' and sohieutk='111'"));
        assertOk(importRows(manager, a, now, "accounts", "add", row("sohieutk", "111Z", "ten_tk", "Con mới", "du_no_dau_ky", 0)), "zero account");
        assertOk(importRows(manager, a, now, "assets", "update", asset("TS1", "Máy đổi tên")), "asset rename");
        refusedAsNewCard(importRows(manager, a, now, "assets", "add", asset("TS2", "Máy mới").put("nguyengia", 7000000)), "new asset");
        assertOk(importRows(manager, a, now, "assets", "add", asset("TS2", "Máy mới")), "new asset without figures");
        assertEquals("Máy đổi tên", scalar("select ten_taisan from public.tbldmtaisan where mst='" + a + "' and ma_taisan='TS1'"));

        // The generic catalog never writes the three tables, in any year; other tables stay writable.
        metadata("tbldmtaikhoan", "sohieutk", "ten_tk", "du_no_dau_ky", "du_co_dau_ky");
        metadata("tbldmtaikhoan_chitiet", "sohieutk", "ten_chitiet", "du_no_dau_ky");
        metadata("tbldmtaisan", "ma_taisan", "ten_taisan", "nguyengia");
        metadata("tbldmngoaite", "ma_ngoaite", "ten_ngoaite");
        for (int year : new int[]{first, now}) {
            for (String table : new String[]{"tbldmtaikhoan", "tbldmtaikhoan_chitiet", "tbldmtaisan"}) {
                var data = row("sohieutk", "111", "ma_taisan", "TS1");
                assertEquals(403, send(HttpMethod.POST, "/api/cate/create/" + table, manager, a, year, data).status(), table);
                assertEquals(403, send(HttpMethod.PUT, "/api/cate/edit/" + table, manager, a, year, data).status(), table);
                assertEquals(403, send(HttpMethod.DELETE, "/api/cate/remove/" + table, manager, a, year, data).status(), table);
            }
        }
        var currency = send(HttpMethod.POST, "/api/cate/create/tbldmngoaite", manager, a, now,
                row("ma_ngoaite", "FYX", "ten_ngoaite", "Thử"));
        assertEquals(200, currency.status(), currency.body().toString());
        assertEquals("1", scalar("select count(*) from public.tbldmngoaite where mst='" + a + "' and ma_ngoaite='FYX'"));
    }

    // FY20, FY36, FY37
    @Test void lockingALaterYearClosesOnlyItsStock() throws Exception {
        int first = now - 3;
        String a = unit(first, now - 2, now - 1);
        chart(a);
        openingDate(a, first);
        balance(a, "111", 100_000_000);
        balance(a, "152", 5_000_000);
        warehouse(a);
        var manager = user(a, "manager");

        var blocked = send(HttpMethod.POST, "/api/portal/opening/lock", manager, a, first, null);
        assertEquals(409, blocked.status(), "the first year still compares: " + blocked.body());

        assertEquals(200, addYear(manager, a, now).status());
        assertOk(importRows(manager, a, now, "accounts", "add",
                row("sohieutk", "1111Z", "ten_tk", "Con của 111", "sohieutk_cha", "111", "du_no_dau_ky", 0)), "child account");
        assertOk(importRows(manager, a, now, "assets", "add", asset("MOI", "Mua trong năm mới")), "new asset");
        var state = send(HttpMethod.GET, "/api/portal/opening", manager, a, now, null);
        assertEquals(0, state.body().path("issues").size(), state.body().path("issues").toString());
        assertEquals(first, state.body().path("firstYear").asInt());

        var locked = send(HttpMethod.POST, "/api/portal/opening/lock", manager, a, now, null);
        assertEquals(200, locked.status(), locked.body().toString());
        assertEquals("100000000", scalar("select du_no_dau_ky::bigint from public.tbldmtaikhoan where mst='" + a + "' and sohieutk='111'"));
        assertEquals(String.valueOf(now), scalar("select string_agg(year::text, ',') from portal_v2.opening_lock where mst='" + a + "'"));

        // FY36: after the lock of a later year a new card is still added, without opening figures.
        refusedAsNewCard(importRows(manager, a, now, "assets", "add", asset("SAU", "Sau khi chốt").put("nguyengia", 1000000)), "after lock");
        assertOk(importRows(manager, a, now, "assets", "add", asset("SAU", "Sau khi chốt")), "after lock");
    }

    // FY25
    @Test void concurrentRequestsAddOneYear() throws Exception {
        String a = unit(now - 1);
        workflow(a);
        var managers = List.of(user(a, "manager"), user(a, "manager"));
        var created = new AtomicInteger();
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(10);
        try {
            var replies = new ArrayList<Future<Reply>>();
            for (int i = 0; i < 10; i++) {
                var who = managers.get(i % 2);
                replies.add(pool.submit(() -> {
                    start.await();
                    return addYear(who, a, now);
                }));
            }
            start.countDown();
            for (var future : replies) {
                var reply = future.get(60, TimeUnit.SECONDS);
                assertEquals(200, reply.status(), reply.body().toString());
                if (reply.body().path("created").asBoolean()) created.incrementAndGet();
            }
        } finally {
            pool.shutdownNow();
        }
        assertFalse(addYear(managers.get(0), a, now).body().path("created").asBoolean());
        assertEquals(1, created.get());
        assertEquals(List.of(now, now - 1), years(a));
        assertEquals("1", scalar("select count(*) from portal_v2.year_log where mst='" + a + "'"));
        assertEquals(String.valueOf(today.getMonthValue()), scalar("select count(*) from purchase.period where mst='" + a + "'"));
    }

    // FY24
    @Test void anExpiredReadOnlyOrArchivedBookGetsNoYear() throws Exception {
        String a = unit(now - 1);
        var manager = user(a, "manager");
        String workspace = commerce(a, "sme", now - 1);
        String[] states = {
                "update commerce.workspace set ends=now() - interval '1 day' where id='" + workspace + "'",
                "update commerce.workspace set ends=now() - interval '400 days' where id='" + workspace + "'",
                "update commerce.workspace set ends='2099-12-31' where id='" + workspace + "';"
                        + "update commerce.unit set read_only=true where mst='" + a + "'"};
        for (String state : states) {
            execute(state);
            var reply = addYear(manager, a, now);
            assertEquals(403, reply.status(), state + " " + reply.body());
            assertFalse(reply.code().isBlank(), reply.body().toString());
            assertTrue(unitRow(manager, a).path("remind_year").isNull(), state);
            assertEquals(1, years(a).size());
        }
        execute("update commerce.unit set read_only=false where mst='" + a + "'");
        assertEquals(200, addYear(manager, a, now).status());
        assertEquals("2099-12-31", scalar("select ends::date::text from commerce.workspace where id='" + workspace + "'"));
    }

    // FY12, FY13
    @Test void theDefaultYearIsThisYearNotTheLatestOne() throws Exception {
        String a = unit(now - 3, now - 2, now - 1);
        var manager = user(a, "manager");
        assertEquals(now - 1, login(manager.name()).path("user").path("financialYear").asInt());
        assertEquals(now - 1, unitRow(manager, a).path("default_year").asInt());

        execute("insert into public.tbldmnamtaichinh(mst,namtc,trang_thai) values ('" + a + "'," + now + ",1),('" + a + "'," + (now + 1) + ",1)");
        assertEquals(now, login(manager.name()).path("user").path("financialYear").asInt());
        assertEquals(now, unitRow(manager, a).path("default_year").asInt());
        var signIn = send(HttpMethod.POST, "/api/auth/years", null, null, null, row("tax_code", a));
        assertEquals(200, signIn.status(), signIn.body().toString());
        assertEquals(now, signIn.body().path("data").path("default_year").asInt(), signIn.body().toString());
    }

    // FY42
    @Test void aUnitWithoutAnyYearSignsInAndAddsItsFirstOne() throws Exception {
        String a = unit();
        var manager = user(a, "manager");
        assertEquals(now, manager.session().path("user").path("financialYear").asInt());
        var listed = unitRow(manager, a);
        assertTrue(listed.path("default_year").isNull(), listed.toString());
        assertEquals(now, listed.path("next_year").asInt());
        assertEquals(now, listed.path("remind_year").asInt());
        var signIn = send(HttpMethod.POST, "/api/auth/years", null, null, null, row("tax_code", a));
        assertTrue(signIn.body().path("data").path("default_year").isNull(), signIn.body().toString());
        for (String path : new String[]{"/api/portal/dashboard", "/api/portal/voucher_counts", "/api/portal/opening",
                "/api/portal/access/years", "/api/portal/periods"}) {
            var reply = send(HttpMethod.GET, path, manager, a, null, null);
            assertNotEquals(400, reply.status(), path + " " + reply.body());
            assertNotEquals(500, reply.status(), path + " " + reply.body());
        }
        var refused = send(HttpMethod.POST, "/api/portal/opening/accounts/import", manager, a, null,
                "{\"rows\":[{\"account\":\"111\",\"debit\":1,\"credit\":0}]}");
        assertRefused(refused, "no year");
        assertEquals("Thêm năm làm việc trước khi nhập số dư.", refused.message());

        // FY39: stock openings too, and the missing year is answered before any lock.
        execute("insert into portal_v2.opening_lock(mst,year,locked_by,locked_at) values ('" + a + "',0,'fy',now())");
        String itemOpening = "/api/portal/item-openings/K1/" + UUID.randomUUID();
        String balances = "{\"balances\":[{\"account\":\"156\",\"qty\":1,\"amount\":1}]}";
        var stock = send(HttpMethod.PUT, itemOpening, manager, a, null, balances);
        assertRefused(stock, "item opening without a year");
        assertEquals("Thêm năm làm việc trước khi nhập số dư.", stock.message());
        execute("delete from portal_v2.opening_lock where mst='" + a + "'");

        assertEquals(200, addYear(manager, a, now).status());
        // With a year the same request goes on to look for the item.
        assertEquals(404, send(HttpMethod.PUT, itemOpening, manager, a, null, balances).status());
        assertEquals(now, unitRow(manager, a).path("default_year").asInt());
    }

    // FY11
    @Test void aHouseholdRecordsCashOnlyOnceTheYearExists() throws Exception {
        String h = unit(now - 1);
        var manager = user(h, "manager");
        commerce(h, "household", now - 1);
        workflow(h);
        var entry = json.createObjectNode().put("id", UUID.randomUUID().toString()).put("day", today.toString())
                .put("amount", 500000).put("direction", "receipt").put("memo", "Thu " + h);

        var refused = send(HttpMethod.POST, "/api/commerce/cash/" + h, manager, h, null, entry);
        assertEquals(400, refused.status(), refused.body().toString());
        assertTrue(refused.body().toString().contains("Sổ chưa có năm " + now), refused.body().toString());
        assertEquals(0, cashEntries(manager, h));

        var added = addYear(manager, h, now);
        assertEquals(200, added.status(), added.body().toString());
        assertEquals(0, added.body().path("openedMonths").size());
        var saved = send(HttpMethod.POST, "/api/commerce/cash/" + h, manager, h, null, entry);
        assertEquals(200, saved.status(), saved.body().toString());
        assertEquals(1, cashEntries(manager, h));
        assertEquals("0", scalar("select count(*) from purchase.period where mst='" + h + "'"));
    }

    // FY28
    @Test void theSampleSpaceWritesNothing() throws Exception {
        String a = unit(now - 1);
        var manager = user(a, "manager");
        String workspace = workspace("2099-12-31");
        String sample = UUID.randomUUID().toString(), token = UUID.randomUUID().toString();
        execute("insert into commerce.membership(workspace,user_id,role) values ('" + workspace + "','" + manager.uid() + "','owner');"
                + "insert into commerce.sample_workspace(id,workspace,plan,synthetic_code,dataset) values ('" + sample + "','" + workspace
                + "','Pro','MAU','{}');"
                + "insert into commerce.sample_session(token,sample_id,workspace,user_id,plan,expires_at) values ('" + token + "','"
                + sample + "','" + workspace + "','" + manager.uid() + "','Pro', now() + interval '1 hour')");
        for (String header : new String[]{token, UUID.randomUUID().toString()}) {
            var reply = send(HttpMethod.POST, "/api/portal/access/years", manager, null, null,
                    json.createObjectNode().put("year", now), Map.of("X-Portal-Sample", header));
            assertEquals(403, reply.status(), reply.body().toString());
            assertTrue(reply.code().startsWith("sample_"), reply.body().toString());
        }
        assertEquals(List.of(now - 1), years(a));
    }

    // FY38: is_new tells an edit from an addition.
    @Test void anAssetIsAddedAndThenEditedWithIsNew() throws Exception {
        int first = now - 3;
        String a = unit(first, now - 2, now - 1);
        String b = unit(now);
        warehouse(a);
        var manager = user(a, "manager");
        var other = user(b, "manager");
        String stored = "select ten_taisan||'|'||nguyengia::bigint||'|'||haomon_luyke::bigint||'|'||coalesce(sothang_phanbo::text,'-')"
                + "||'|'||coalesce(chitiet_taikhoan_phanbo,'-') from public.tbldmtaisan where mst='" + a + "' and ma_taisan='TS1'";
        String dates = "select coalesce(ngaylap_the::date::text,'-')||'|'||coalesce(ngay_bienban_bangiao::date::text,'-')||'|'"
                + "||coalesce(ngay_dieuchinh::date::text,'-') from public.tbldmtaisan where mst='" + a + "' and ma_taisan='TS1'";

        // Added as a screen without is_new does, with its dates left empty.
        var added = assetBody("TS1", "Máy một").put("nguyengia", 10_000_000).put("haomon_luyke", 2_000_000)
                .put("soluong_dauky", 1).put("sothang_phanbo", 36).put("chitiet_taikhoan_phanbo", "CT1")
                .put("ngaylap_the", "").put("ngay_bienban_bangiao", "").put("ngay_dieuchinh", " ");
        assertOk(dm("upsert", manager, a, first, added), "add with empty dates");
        assertEquals("-|-|-", scalar(dates));
        // An id in the body does not turn an addition into an edit.
        var withId = added.deepCopy().put("id", "anything").put("ten_taisan", "Ghi đè");
        for (var again : new ObjectNode[]{added, added.deepCopy().put("is_new", true), withId,
                withId.deepCopy().put("is_new", true)}) {
            var reply = dm("upsert", manager, a, first, again);
            assertEquals(409, reply.status(), reply.body().toString());
            assertTrue(reply.body().path("errorMessage").asText().startsWith("Mã tài sản đã có"), reply.body().toString());
        }
        assertEquals("Máy một|10000000|2000000|36|CT1", scalar(stored));

        // An edit in the first year changes figures and keeps what the screen does not send.
        assertOk(dm("upsert", manager, a, first, assetBody("TS1", "Máy sửa").put("is_new", false)
                .put("nguyengia", 12_000_000).put("haomon_luyke", 2_000_000).put("soluong_dauky", 1)
                .put("ngaylap_the", first + "-02-03")), "edit in the first year");
        assertEquals("Máy sửa|12000000|2000000|36|CT1", scalar(stored));
        assertEquals(first + "-02-03|-|-", scalar(dates));
        assertOk(dm("upsert", manager, a, first, assetBody("TS1", "Máy sửa").put("is_new", false)), "date not sent");
        assertEquals(first + "-02-03|-|-", scalar(dates));
        // A form sends back the date as the search gave it, with a zone: the day must not move.
        var found = dm("search", manager, a, first, row("table_code", "tbldmtaisan", "mst", a, "sohieutk", "211",
                "ma_kho", "KTS", "ma_nhom", "N1"));
        String read = found.body().path("data").path("items").get(0).path("ngaylap_the").asText();
        assertOk(dm("upsert", manager, a, first, assetBody("TS1", "Máy sửa").put("is_new", false).put("ngaylap_the", read)), read);
        assertEquals(first + "-02-03|-|-", scalar(dates));
        assertOk(dm("upsert", manager, a, first, assetBody("TS1", "Máy sửa").put("is_new", false).put("ngaylap_the", "")), "date cleared");
        assertEquals("-|-|-", scalar(dates));

        // In a later year the name still changes and the opening figures stay.
        assertEquals(200, addYear(manager, a, now).status());
        assertOk(dm("upsert", manager, a, now, assetBody("TS1", "Máy đổi tên").put("is_new", false)
                .put("nguyengia", 12_000_000).put("haomon_luyke", 2_000_000).put("soluong_dauky", 1)), "rename with figures");
        assertOk(dm("upsert", manager, a, now, assetBody("TS1", "Máy đổi tiếp").put("is_new", false)), "rename without figures");
        assertEquals("Máy đổi tiếp|12000000|2000000|36|CT1", scalar(stored));
        assertRefused(dm("upsert", manager, a, now, assetBody("TS1", "Máy một").put("is_new", false).put("nguyengia", 1)), "edit cost");

        // An edit only finds the unit's own row under its whole natural key, and never creates one.
        for (ObjectNode missing : new ObjectNode[]{
                assetBody("TS9", "Không có").put("nguyengia", 5),
                assetBody("TS1", "Khác kho").put("ma_kho", "K1"),
                assetBody("TS1", "Thiếu nhóm").without(List.of("ma_nhom"))}) {
            var reply = dm("upsert", manager, a, now, missing.put("is_new", false));
            assertEquals(400, reply.status(), reply.body().toString());
            assertEquals("Không tìm thấy tài sản để sửa.", reply.message());
        }
        var foreign = dm("upsert", other, b, now, assetBody("TS1", "Của đơn vị khác").put("is_new", false).put("mst", a));
        assertEquals(400, foreign.status(), foreign.body().toString());
        for (Object wrong : new Object[]{"false", 0}) {
            var body = assetBody("TS1", "Sai kiểu");
            body.set("is_new", json.valueToTree(wrong));
            var reply = dm("upsert", manager, a, now, body);
            assertEquals(400, reply.status(), wrong + " " + reply.body());
        }
        assertEquals("1", scalar("select count(*) from public.tbldmtaisan where mst in ('" + a + "','" + b + "')"));
        assertEquals("Máy đổi tiếp|12000000|2000000|36|CT1", scalar(stored));
    }

    // An asset date is a day in Vietnam, whether the server runs on UTC or on +07.
    @Test void assetDatesDoNotDependOnTheServerZone() throws Exception {
        String a = unit(now);
        warehouse(a);
        var manager = user(a, "manager");
        String[] fields = {"ngaylap_the", "ngay_bienban_bangiao", "ngay_dieuchinh"};
        var server = TimeZone.getDefault();
        try {
            // Each row: server zone, asset code, and how a search then shows midnight of the 10th of May.
            for (String[] run : new String[][]{{"UTC", "TS1", "-05-10T00:00"}, {"Asia/Bangkok", "TS2", "-05-09T17:00"}}) {
                TimeZone.setDefault(TimeZone.getTimeZone(run[0]));
                String stored = "select coalesce(ngaylap_the::text,'-')||'|'||coalesce(ngay_bienban_bangiao::text,'-')||'|'"
                        + "||coalesce(ngay_dieuchinh::text,'-') from public.tbldmtaisan where mst='" + a + "' and ma_taisan='" + run[1] + "'";
                // The 10th of May picked in a browser in Vietnam, and two values without a zone.
                assertOk(dm("upsert", manager, a, now, assetBody(run[1], "Máy").put(fields[0], now + "-05-09T17:00:00.000Z")
                        .put(fields[1], now + "-05-11").put(fields[2], now + "-05-12T00:00:00")), run[0]);
                String expected = now + "-05-10 00:00:00|" + now + "-05-11 00:00:00|" + now + "-05-12 00:00:00";
                assertEquals(expected, scalar(stored), run[0]);

                // Opened and saved again three times, as a form does.
                for (int again = 0; again < 3; again++) {
                    var found = dm("search", manager, a, now, row("table_code", "tbldmtaisan", "mst", a,
                            "sohieutk", "211", "ma_kho", "KTS", "ma_nhom", "N1"));
                    var body = assetBody(run[1], "Máy").put("is_new", false);
                    for (var item : found.body().path("data").path("items")) {
                        if (!run[1].equals(item.path("ma_taisan").asText())) continue;
                        for (String field : fields) body.put(field, item.path(field).asText());
                    }
                    assertTrue(body.path(fields[0]).asText().startsWith(now + run[2]), run[0] + " " + body);
                    assertOk(dm("upsert", manager, a, now, body), run[0]);
                    assertEquals(expected, scalar(stored), run[0] + " save " + again);
                }

                var picked = assetBody(run[1], "Máy").put("is_new", false).put(fields[0], now + "-06-30T17:00:00.000Z")
                        .put(fields[1], now + "-07-02T00:00:00+07:00");
                assertOk(dm("upsert", manager, a, now, picked), run[0]);
                assertEquals(now + "-07-01 00:00:00|" + now + "-07-02 00:00:00|" + now + "-05-12 00:00:00", scalar(stored), run[0]);
                var cleared = assetBody(run[1], "Máy").put("is_new", false);
                for (String field : fields) cleared.put(field, "");
                assertOk(dm("upsert", manager, a, now, cleared), run[0]);
                assertEquals("-|-|-", scalar(stored), run[0]);
            }
        } finally {
            TimeZone.setDefault(server);
        }
    }

    // C-04: placeholder years never reach a screen.
    @Test void yearListsLeaveOutPlaceholderYears() throws Exception {
        String a = unit(0, 1899, now - 1);
        var manager = user(a, "manager");
        var signIn = send(HttpMethod.POST, "/api/auth/years", null, null, null, row("tax_code", a));
        assertEquals(200, signIn.status(), signIn.body().toString());
        var data = signIn.body().path("data");
        assertEquals(1, data.path("total").asInt(), data.toString());
        assertEquals(1, data.path("items").size(), data.toString());
        assertEquals(now - 1, data.path("items").get(0).path("namtc").asInt());
        assertEquals(String.valueOf(now - 1), unitRow(manager, a).path("years").asText());
        var added = addYear(manager, a, now);
        assertEquals(200, added.status(), added.body().toString());
        assertEquals("[" + now + "," + (now - 1) + "]", added.body().path("years").toString());

        String empty = unit(0);
        var none = send(HttpMethod.POST, "/api/auth/years", null, null, null, row("tax_code", empty)).body().path("data");
        assertEquals(0, none.path("total").asInt(), none.toString());
        assertEquals(0, none.path("items").size(), none.toString());
    }

    // FEAT-BA-1712 FIX-B: detail codes may hold letters.
    @Test void detailCodesWithLettersAreListedAfterTheNumbersInTheirOldOrder() throws Exception {
        String a = unit(now);
        var manager = user(a, "manager");
        for (String code : new String[]{"10", "KH01", "2", "100", "AB", "007"}) {
            execute("insert into public.tbldmtaikhoan_chitiet(mst,sohieutk,ma_chitiet,ten_chitiet,su_dung,trang_thai)"
                    + " values ('" + a + "','131','" + code + "','Chi tiết " + code + "',true,1)");
        }
        var all = dm("search", manager, a, now, row("table_code", "tbldmtaikhoan_chitiet", "sohieutk", "131"));
        assertEquals(200, all.status(), all.body().toString());
        assertEquals(List.of("2", "007", "10", "100", "AB", "KH01"), all.body().findValuesAsText("ma_chitiet"));
        var second = dm("search", manager, a, now,
                row("table_code", "tbldmtaikhoan_chitiet", "sohieutk", "131", "page", 2, "pageSize", 3));
        assertEquals(List.of("100", "AB", "KH01"), second.body().findValuesAsText("ma_chitiet"), second.body().toString());
        assertEquals(6, second.body().path("data").path("total").asInt());
    }

    // FEAT-BA-1712 FIX-B: a code that is taken is reported as taken, in any year.
    @Test void aTakenAssetCodeIsReportedAsTakenInALaterYear() throws Exception {
        String a = unit(now - 3, now - 2, now - 1);
        warehouse(a);
        execute("insert into public.tbldmtaisan(mst,sohieutk,ma_kho,ma_nhom,ma_taisan,ten_taisan,dvt,nguyengia,trang_thai)"
                + " values ('" + a + "','211','KTS','N1','TS1','Máy một','cái',10000000,1),"
                + "('" + a + "','211','KTS','N1','CU','Máy cũ','cái',4000000,0)");
        var manager = user(a, "manager");
        assertEquals(200, addYear(manager, a, now).status());

        for (ObjectNode again : new ObjectNode[]{assetBody("TS1", "Khác"), assetBody("TS1", "Khác").put("nguyengia", 5),
                assetBody("TS1", "Khác").put("is_new", true)}) {
            var reply = dm("upsert", manager, a, now, again);
            assertEquals(409, reply.status(), reply.body().toString());
            assertTrue(reply.body().path("errorMessage").asText().startsWith("Mã tài sản đã có"), reply.body().toString());
        }
        // A code no longer in use is not "taken", but its row is not overwritten.
        var retired = dm("upsert", manager, a, now, assetBody("CU", "Ghi đè").put("nguyengia", 5));
        assertEquals("asset_retired", retired.code(), retired.body().toString());
        assertOk(dm("upsert", manager, a, now, assetBody("MOI", "Mua mới")), "new code");
        assertEquals("CU:Máy cũ:4000000,MOI:Mua mới:0,TS1:Máy một:10000000",
                scalar("select string_agg(ma_taisan||':'||ten_taisan||':'||coalesce(nguyengia,0)::bigint, ',' order by ma_taisan)"
                        + " from public.tbldmtaisan where mst='" + a + "'"));
    }

    // FEAT-BA-1712 FIX-B: bad dates and numbers are answered with 400, empty means no value.
    @Test void assetDatesAndNumbersAreCheckedBeforeSaving() throws Exception {
        int first = now - 1;
        String a = unit(first);
        warehouse(a);
        var manager = user(a, "manager");
        String count = "select count(*) from public.tbldmtaisan where mst='" + a + "'";

        String[][] dates = {{"ngaylap_the", "Ngày lập thẻ"}, {"ngay_bienban_bangiao", "Ngày biên bản bàn giao"},
                {"ngay_dieuchinh", "Ngày điều chỉnh"}};
        for (String[] date : dates) {
            for (Object wrong : new Object[]{"10/05/2026", "2026-02-30", "2026-13-01", "abc", "2026-05-10T99:00",
                    "0000-01-01", "2026-05-10 xyz", 20260510, true}) {
                refusedAsBad(manager, a, date[0], wrong, date[1] + " không hợp lệ.");
            }
        }
        String[][] numbers = {{"soluong_dauky", "Số lượng đầu kỳ phải là số."}, {"nguyengia", "Nguyên giá phải là số."},
                {"haomon_luyke", "Hao mòn lũy kế phải là số."}, {"giatri_conlai", "Giá trị còn lại phải là số."},
                {"so_nam_phanbo", "Số năm phân bổ phải là số."}, {"nam_sanxuat", "Năm sản xuất phải là số nguyên."},
                {"sothang_phanbo", "Số tháng phân bổ phải là số nguyên."}, {"trang_thai", "Trạng thái phải là số nguyên."}};
        for (String[] number : numbers) {
            for (Object wrong : new Object[]{"abc", "1,000", "NaN", "1e999999", true, Map.of()}) {
                refusedAsBad(manager, a, number[0], wrong, number[1]);
            }
        }
        for (Object wrong : new Object[]{1.5, "2020.5", 3_000_000_000L}) {
            refusedAsBad(manager, a, "nam_sanxuat", wrong, "Năm sản xuất phải là số nguyên.");
        }
        refusedAsBad(manager, a, "trang_thai", 40_000, "Trạng thái phải là số nguyên.");
        assertEquals("0", scalar(count));

        String stored = "select concat_ws('|', coalesce(soluong_dauky::bigint::text,'-'), coalesce(nguyengia::bigint::text,'-'),"
                + " coalesce(haomon_luyke::bigint::text,'-'), coalesce(giatri_conlai::bigint::text,'-'),"
                + " coalesce(so_nam_phanbo::bigint::text,'-'), coalesce(nam_sanxuat::text,'-'),"
                + " coalesce(sothang_phanbo::text,'-'), trang_thai) from public.tbldmtaisan where mst='" + a + "' and ma_taisan='";
        var blank = assetBody("TRONG", "Để trống");
        for (String[] number : numbers) blank.put(number[0], " ");
        assertOk(dm("upsert", manager, a, first, blank), "blank numbers");
        assertEquals("-|-|-|-|-|-|-|1", scalar(stored + "TRONG'"));

        var text = assetBody("TS1", "Máy một").put("soluong_dauky", "1").put("nguyengia", " 10000000 ")
                .put("haomon_luyke", 2000000).put("giatri_conlai", "8000000").put("so_nam_phanbo", "3")
                .put("nam_sanxuat", "2020").put("sothang_phanbo", 36.0).put("trang_thai", 1);
        assertOk(dm("upsert", manager, a, first, text), "numbers as text");
        assertEquals("1|10000000|2000000|8000000|3|2020|36|1", scalar(stored + "TS1'"));

        // What the screen sends after the user empties a box: null removes the old value, a field not sent stays.
        var cleared = assetBody("TS1", "Máy một").put("is_new", false);
        for (String field : new String[]{"nguyengia", "giatri_conlai", "nam_sanxuat"}) cleared.putNull(field);
        cleared.put("sothang_phanbo", "");
        assertOk(dm("upsert", manager, a, first, cleared), "cleared");
        assertEquals("1|-|2000000|-|3|-|-|1", scalar(stored + "TS1'"));

        // In a later year emptying an opening figure is a change of that figure.
        assertEquals(200, addYear(manager, a, now).status());
        assertRefused(dm("upsert", manager, a, now, assetBody("TS1", "Máy một").put("is_new", false).putNull("haomon_luyke")),
                "clearing an opening figure");
        assertEquals("1|-|2000000|-|3|-|-|1", scalar(stored + "TS1'"));
    }

    private void refusedAsBad(Actor manager, String mst, String field, Object value, String message) throws Exception {
        var body = assetBody("SAI", "Sai");
        body.set(field, json.valueToTree(value));
        var reply = dm("upsert", manager, mst, now - 1, body);
        assertEquals(400, reply.status(), field + " " + value + " " + reply.body());
        assertEquals(message, reply.message(), field + " " + value);
    }

    // ---- fixtures

    private static final String[] ASSET_FIGURES = {"nguyengia", "haomon_luyke", "soluong_dauky", "giatri_conlai"};

    /** TS1 carries opening figures, CU0 is an old card without any. */
    private void storedAssets(String mst) throws SQLException {
        execute("insert into public.tbldmtaisan(mst,sohieutk,ma_kho,ma_nhom,ma_taisan,ten_taisan,dvt,soluong_dauky,nguyengia,haomon_luyke,giatri_conlai,trang_thai)"
                + " values ('" + mst + "','211','KTS','N1','TS1','Máy một','cái',1,10000000,2000000,8000000,1),"
                + "('" + mst + "','211','KTS','N1','CU0','Thẻ cũ','cái',null,null,null,null,1)");
    }

    /** The edit form of TS1: it sends the stored figures back. */
    private ObjectNode storedEdit(String name) {
        return assetBody("TS1", name).put("is_new", false).put("soluong_dauky", 1).put("nguyengia", 10_000_000)
                .put("haomon_luyke", 2_000_000).put("giatri_conlai", 8_000_000);
    }

    private String figures(String mst, String code) throws SQLException {
        return scalar("select concat_ws('|',ten_taisan,coalesce(soluong_dauky,0)::bigint,coalesce(nguyengia,0)::bigint,"
                + "coalesce(haomon_luyke,0)::bigint,coalesce(giatri_conlai,0)::bigint)"
                + " from public.tbldmtaisan where mst='" + mst + "' and ma_taisan='" + code + "'");
    }

    private void lock(String mst, int year) throws SQLException {
        execute("insert into portal_v2.opening_lock(mst,year,locked_by,locked_at) values ('" + mst + "'," + year + ",'fy',now())");
    }

    private void refusedAsNewCard(Reply reply, String what) {
        assertEquals(409, reply.status(), what + ": " + reply.body());
        assertEquals("asset_new_card_figures", reply.code(), what + ": " + reply.body());
        assertTrue(reply.message().startsWith("Thẻ tài sản mới để trống"), what + ": " + reply.body());
    }

    private ObjectNode assetQuery() {
        return row("table_code", "tbldmtaisan", "sohieutk", "211", "ma_kho", "", "ma_nhom", "", "ten_taisan", "");
    }

    private void assertOpeningFigures(Actor actor, String mst, int year, boolean editable, int first, String start) throws Exception {
        var reply = dm("search", actor, mst, year, assetQuery());
        assertOk(reply, "search " + year);
        var state = reply.body().path("data").path("openingFigures");
        assertEquals(json.createObjectNode().put("editable", editable).put("firstYear", first).put("startDate", start),
                state, year + " " + reply.body());
    }

    private ObjectNode assetBody(String code, String name) {
        return asset(code, name).put("table_code", "tbldmtaisan");
    }

    private String unit(int... years) throws SQLException {
        String mst = "93" + ThreadLocalRandom.current().nextLong(10_000_000L, 99_999_999L);
        units.add(mst);
        execute("insert into public.k_orgs(u_id,tax_code,k_name,email) values ('" + UUID.randomUUID() + "','" + mst
                + "','Đơn vị thử " + mst + "','" + mst + "@fy.test')");
        for (int year : years) {
            execute("insert into public.tbldmnamtaichinh(mst,namtc,ten_namtc,trang_thai) values ('" + mst + "'," + year
                    + ",'Năm " + year + "',1)");
        }
        return mst;
    }

    private Actor user(String home, String role) throws Exception {
        String uid = UUID.randomUUID().toString(), name = "fy-" + uid.substring(0, 13) + "@fy.test";
        String fullName = "Người thử " + uid.substring(0, 6);
        users.add(uid);
        try (var st = db.prepareStatement("""
                insert into public.k_users(u_id,username,email,hash_password,password,fullname,org_id,org_u_id)
                select ?,?,?,?,'',?,o.id,o.u_id from public.k_orgs o where o.tax_code=?""")) {
            st.setString(1, uid);
            st.setString(2, name);
            st.setString(3, name);
            st.setString(4, BCrypt.hashpw(PASSWORD, BCrypt.gensalt(4)));
            st.setString(5, fullName);
            st.setString(6, home);
            assertEquals(1, st.executeUpdate());
        }
        execute("insert into portal_v2.unit_access(mst,user_id,role) values ('" + home + "','" + uid + "','" + role + "')");
        var session = login(name);
        return new Actor(uid, name, fullName, session.path("accessToken").asText(), session);
    }

    private JsonNode login(String name) throws Exception {
        var reply = send(HttpMethod.POST, "/api/auth/login", null, null, null,
                json.createObjectNode().put("username", name).put("password", PASSWORD));
        assertEquals(200, reply.status(), reply.body().toString());
        return reply.body();
    }

    private void workflow(String mst) throws SQLException {
        execute("insert into purchase.unit(mst,name) values ('" + mst + "','FY') on conflict do nothing");
    }

    private void member(String mst, Actor actor, boolean reviewer) throws SQLException {
        execute("insert into purchase.member(uid,mst,reviewer) values ('" + actor.uid() + "','" + mst + "'," + reviewer + ")");
    }

    private void chart(String mst) throws SQLException {
        execute("select public.sp_seed_unit_catalog('" + mst + "','TT99-2026','fy-test')");
        execute("update public.tbldmtaikhoan set du_no_dau_ky=0, du_co_dau_ky=0 where mst='" + mst + "'");
    }

    private void balance(String mst, String account, long debit) throws SQLException {
        execute("update public.tbldmtaikhoan set du_no_dau_ky=" + debit + " where mst='" + mst + "' and sohieutk='" + account + "'");
    }

    private void openingDate(String mst, int year) throws SQLException {
        execute("insert into public.tblthongtindoanhnghiep(mst,ngay_nhap_so_du) values ('" + mst + "','" + year + "-01-01')");
    }

    private void warehouse(String mst) throws SQLException {
        execute("insert into public.tbldmkhohang(mst,sohieutk,ma_kho,ten_kho) values ('" + mst + "','156','K1','Kho một'),('" + mst + "','211','KTS','Kho tài sản')");
    }

    private void ledger(String mst, String day, String account, long debit, long credit) throws SQLException {
        String id = "fy" + UUID.randomUUID().toString().substring(0, 20);
        execute("insert into public.tblgiaodich_taikhoan(mst,hdr_id,htoan_id,stt_gs,ngay_ct,noi_dung,sohieutk,so_tien_no,so_tien_co,sohieutk_doiung)"
                + " values ('" + mst + "','" + id + "','" + id + "',1,'" + day + "','Thử','" + account + "'," + debit + "," + credit + ",'331')");
    }

    private String workspace(String ends) throws SQLException {
        String id = UUID.randomUUID().toString();
        workspaces.add(id);
        execute("insert into commerce.workspace(id,name,ends) values ('" + id + "','FY','" + ends + "')");
        return id;
    }

    private String commerce(String mst, String mode, int opened) throws SQLException {
        String workspace = workspace("2099-12-31");
        execute("insert into commerce.unit(mst,workspace,opened,mode,name) values ('" + mst + "','" + workspace + "','" + opened
                + "-01-01','" + mode + "','FY')");
        return workspace;
    }

    private void metadata(String table, String... columns) throws SQLException {
        metadata.add(table);
        var names = json.createArrayNode();
        var map = json.createObjectNode().put("mst", "text");
        for (String column : columns) map.put(column, "text");
        names.add(columns[0]);
        execute("insert into public.k_metadata(table_name,columns,column_types,column_primarys,created_by,status) values ('" + table
                + "','" + map + "','{}','" + names + "','fy-test',1)");
    }

    // FEAT-BA-1712: a new card carries no opening figure once the first year of the books is locked.
    @Test void newCardsCarryNoFiguresOnceTheFirstYearIsLocked() throws Exception {
        String a = unit(now);
        chart(a);
        warehouse(a);
        storedAssets(a);
        var manager = user(a, "manager");
        lock(a, now);

        for (String field : ASSET_FIGURES) {
            refusedAsNewCard(dm("upsert", manager, a, now, assetBody("MOI", "Máy mới").put(field, 1)), "upsert " + field);
        }
        refusedAsNewCard(importRows(manager, a, now, "assets", "add", asset("MOI", "Máy mới").put("nguyengia", 5)), "import");
        var blank = assetBody("MOI", "Máy mới").put("nguyengia", 0).put("haomon_luyke", 0).put("soluong_dauky", 0).put("giatri_conlai", "");
        assertOk(dm("upsert", manager, a, now, blank), "a new card without figures");

        // The stored card: a new name passes, its figures do not move.
        assertOk(dm("upsert", manager, a, now, storedEdit("Máy đổi tên")), "rename with the stored figures");
        assertOk(importRows(manager, a, now, "assets", "update", asset("TS1", "Máy đổi tiếp")), "import rename");
        for (String field : ASSET_FIGURES) {
            var reply = dm("upsert", manager, a, now, storedEdit("Máy đổi tiếp").put(field, 7));
            assertEquals(409, reply.status(), field + " " + reply.body());
            assertEquals("opening_locked", reply.code(), field + " " + reply.body());
        }
        var imported = importRows(manager, a, now, "assets", "update", asset("TS1", "Máy đổi tiếp").put("nguyengia", 7));
        assertEquals(409, imported.status(), imported.body().toString());
        assertEquals("Máy đổi tiếp|1|10000000|2000000|8000000", figures(a, "TS1"));
        // An old card still gets the quantity it never had.
        assertOk(dm("upsert", manager, a, now, assetBody("CU0", "Thẻ cũ").put("is_new", false).put("soluong_dauky", 3)), "fill quantity");
        assertEquals("Thẻ cũ|3|0|0|0", figures(a, "CU0"));

        // Reopened, the first year takes figures again.
        execute("delete from portal_v2.opening_lock where mst='" + a + "'");
        assertOk(dm("upsert", manager, a, now, assetBody("SAU", "Mở lại").put("nguyengia", 5).put("soluong_dauky", 1)), "reopened");
    }

    @Test void onlyTheLockOfTheFirstYearClosesAssetCards() throws Exception {
        String a = unit(now - 1, now);
        openingDate(a, now - 1);
        warehouse(a);
        storedAssets(a);
        var manager = user(a, "manager");
        lock(a, now);

        assertOk(dm("upsert", manager, a, now - 1, assetBody("MOI", "Máy mới").put("nguyengia", 5)), "new card");
        assertOk(dm("upsert", manager, a, now - 1, storedEdit("Máy một").put("nguyengia", 11_000_000)), "edit cost");
        assertEquals("Máy một|1|11000000|2000000|8000000", figures(a, "TS1"));
    }

    @Test void aLaterYearTakesNewCardsOnlyWithoutFigures() throws Exception {
        String a = unit(now - 1, now);
        chart(a);
        openingDate(a, now - 1);
        warehouse(a);
        storedAssets(a);
        var manager = user(a, "manager");

        for (String field : ASSET_FIGURES) {
            refusedAsNewCard(dm("upsert", manager, a, now, assetBody("MOI", "Máy mới").put(field, 1)), "upsert " + field);
            refusedAsNewCard(dm("update", manager, a, now, assetBody("MOI", "Máy mới").put(field, 1)), "update " + field);
        }
        refusedAsNewCard(importRows(manager, a, now, "assets", "add", asset("MOI", "Máy mới").put("haomon_luyke", 5)), "import");
        assertOk(importRows(manager, a, now, "assets", "add", asset("MOI", "Máy mới")), "a new card without figures");
        assertRefused(dm("upsert", manager, a, now, storedEdit("Máy một").put("giatri_conlai", 7)), "remaining value");
        assertOk(dm("upsert", manager, a, now, assetBody("CU0", "Thẻ cũ").put("is_new", false).put("soluong_dauky", 3)), "fill quantity");
        assertRefused(dm("upsert", manager, a, now, assetBody("CU0", "Thẻ cũ").put("is_new", false).put("soluong_dauky", 4)), "change quantity");
        assertEquals("Thẻ cũ|3|0|0|0", figures(a, "CU0"));
        assertEquals("Máy một|1|10000000|2000000|8000000", figures(a, "TS1"));
    }

    // L1: adding under the key of a retired asset used to overwrite that row.
    @Test void theKeyOfARetiredAssetIsNotOverwritten() throws Exception {
        String a = unit(now);
        warehouse(a);
        storedAssets(a);
        execute("update public.tbldmtaisan set trang_thai=0 where mst='" + a + "' and ma_taisan='TS1'");
        var manager = user(a, "manager");

        for (ObjectNode again : new ObjectNode[]{assetBody("TS1", "Ghi đè"), assetBody("TS1", "Ghi đè").put("is_new", true)}) {
            var reply = dm("upsert", manager, a, now, again);
            assertEquals(409, reply.status(), reply.body().toString());
            assertEquals("asset_retired", reply.code());
            assertEquals("Mã này thuộc tài sản đã ngừng dùng. Chọn mã khác hoặc mở lại tài sản cũ.", reply.message());
            assertEquals(reply.message(), reply.body().path("errorMessage").asText());
        }
        assertEquals("Máy một|1|10000000|2000000|8000000", figures(a, "TS1"));
        assertEquals("0", scalar("select trang_thai from public.tbldmtaisan where mst='" + a + "' and ma_taisan='TS1'"));
        // Another key with the same code writes another row, as before.
        assertOk(dm("upsert", manager, a, now, assetBody("TS1", "Nhóm khác").put("ma_nhom", "N2")), "another group");
    }

    @Test void theAssetSearchSaysWhetherFiguresAreOpen() throws Exception {
        String a = unit(now - 1, now);
        openingDate(a, now - 1);
        var manager = user(a, "manager");
        String start = (now - 1) + "-01-01";

        assertOpeningFigures(manager, a, now - 1, true, now - 1, start);
        assertOpeningFigures(manager, a, now, false, now - 1, start);
        lock(a, now);
        assertOpeningFigures(manager, a, now - 1, true, now - 1, start);
        lock(a, now - 1);
        assertOpeningFigures(manager, a, now - 1, false, now - 1, start);
    }

    // B-3: every page of the asset list follows one order.
    @Test void theAssetListPagesInOneStableOrder() throws Exception {
        String a = unit(now);
        var expected = new ArrayList<String>();
        for (int i = 29; i >= 0; i--) {
            String code = String.format("P%02d", i);
            expected.add(0, code);
            execute("insert into public.tbldmtaisan(mst,sohieutk,ma_kho,ma_nhom,ma_taisan,ten_taisan,dvt,trang_thai)"
                    + " values ('" + a + "','211','KTS','N1','" + code + "','Máy','cái',1)");
        }
        var manager = user(a, "manager");
        for (String path : new String[]{"search", "get-list"}) {
            var seen = new ArrayList<String>();
            for (int page = 1; page <= 5; page++) {
                var reply = dm(path, manager, a, now, assetQuery().put("page", page).put("pageSize", 7));
                assertOk(reply, path);
                seen.addAll(reply.body().path("data").path("items").findValuesAsText("ma_taisan"));
            }
            assertEquals(expected, seen, path);
        }
    }

    // ---- requests

    private Reply addYear(Actor actor, String mst, int year) throws Exception {
        return send(HttpMethod.POST, "/api/portal/access/years", actor, mst, null, json.createObjectNode().put("year", year));
    }

    private JsonNode unitRow(Actor actor, String mst) throws Exception {
        var reply = send(HttpMethod.GET, "/api/portal/access/units", actor, null, null, null);
        assertEquals(200, reply.status(), reply.body().toString());
        for (var node : reply.body().findParents("default_year")) {
            if (mst.equals(node.path("mst").asText())) return node;
        }
        return fail("unit not listed: " + reply.body());
    }

    private String opening111(Actor actor, String mst) throws Exception {
        var reply = send(HttpMethod.GET, "/api/portal/trial?ref=111", actor, mst, now, null);
        assertEquals(200, reply.status(), reply.body().toString());
        for (var node : reply.body().findParents("opening")) {
            if ("111".equals(node.path("account").asText())) return new java.math.BigDecimal(node.path("opening").asText())
                    .stripTrailingZeros().toPlainString();
        }
        return fail("no row for 111: " + reply.body());
    }

    /** A cash receipt dated today: the accountant sends it, the manager approves and posts it. */
    private void post(String mst, Actor accountant, Actor manager, long amount) throws Exception {
        String id = UUID.randomUUID().toString();
        var body = json.createObjectNode().put("id", id).put("day", today.toString()).put("kind", "phieuthutienmat")
                .put("title", "Phiếu thu thử");
        var payload = body.putObject("payload").put("currency", "VND");
        payload.putObject("header").put("tenDonVi", "Người nộp thử");
        payload.putArray("entries").addObject().put("debit", "111").put("credit", "711").put("amount", amount);
        var sent = send(HttpMethod.POST, "/api/portal/voucher-reviews", accountant, mst, now, body);
        assertEquals(200, sent.status(), sent.body().toString());
        var approved = decide(mst, manager, id, "approve", sent.body().path("version").asInt());
        var posted = decide(mst, manager, id, "post", approved.path("version").asInt());
        assertEquals("posted", posted.path("state").asText(), posted.toString());
    }

    private JsonNode decide(String mst, Actor manager, String id, String action, int version) throws Exception {
        var reply = send(HttpMethod.POST, "/api/portal/voucher-reviews/" + id, manager, mst, now,
                json.createObjectNode().put("action", action).put("version", version).put("reason", "Thử"));
        assertEquals(200, reply.status(), action + " " + reply.body());
        return reply.body();
    }

    private String voucherNumber(String mst, int year) throws SQLException {
        return scalar("select string_agg(kyhieu_ct||'|'||stt_gs, ',') from public.tblchungtu_hdr where mst='" + mst
                + "' and extract(year from ngay_ct)=" + year);
    }

    private int cashEntries(Actor actor, String mst) throws Exception {
        var reply = send(HttpMethod.GET, "/api/commerce/cash/" + mst + "?month=" + today.toString().substring(0, 7),
                actor, mst, null, null);
        assertEquals(200, reply.status(), reply.body().toString());
        return reply.body().findValuesAsText("memo").size();
    }

    private ObjectNode row(Object... pairs) {
        var node = json.createObjectNode();
        for (int i = 0; i < pairs.length; i += 2) node.set((String) pairs[i], json.valueToTree(pairs[i + 1]));
        return node;
    }

    private ObjectNode asset(String code, String name) {
        return row("sohieutk", "211", "ma_kho", "KTS", "ma_nhom", "N1", "ma_taisan", code, "ten_taisan", name, "dvt", "cái");
    }

    private Reply importRows(Actor actor, String mst, int year, String catalog, String mode, ObjectNode row) throws Exception {
        var body = json.createObjectNode().put("mode", mode);
        body.putArray("rows").add(row);
        return send(HttpMethod.POST, "/api/dm/" + catalog + "/import", actor, mst, year, body);
    }

    private Reply dm(String path, Actor actor, String mst, Integer year, ObjectNode body) throws Exception {
        return send(HttpMethod.POST, "/api/dm/" + path, actor, mst, year, body);
    }

    private void assertRefused(Reply reply, String what) {
        assertEquals(409, reply.status(), what + ": " + reply.body());
        assertEquals("opening_first_year_only", reply.code(), what + ": " + reply.body());
    }

    private void assertOk(Reply reply, String what) {
        assertEquals(200, reply.status(), what + ": " + reply.body());
    }

    private Reply send(HttpMethod method, String path, Actor actor, String unit, Integer year, Object body) throws Exception {
        return send(method, path, actor, unit, year, body, Map.of());
    }

    private Reply send(HttpMethod method, String path, Actor actor, String unit, Integer year, Object body,
                       Map<String, String> extra) throws Exception {
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (actor != null) headers.setBearerAuth(actor.token());
        if (unit != null) headers.set("X-Portal-Unit", unit);
        if (year != null) headers.set("X-Portal-Year", String.valueOf(year));
        extra.forEach(headers::set);
        String text = body == null ? null : body instanceof String raw ? raw : json.writeValueAsString(body);
        var response = http.exchange(path, method, new HttpEntity<>(text, headers), String.class);
        JsonNode parsed = json.createObjectNode();
        if (response.getBody() != null) {
            try {
                parsed = json.readTree(response.getBody());
            } catch (com.fasterxml.jackson.core.JsonProcessingException notJson) {
                parsed = json.getNodeFactory().textNode(response.getBody());
            }
        }
        return new Reply(response.getStatusCode().value(), parsed);
    }

    // ---- database

    private List<Integer> years(String mst) throws SQLException {
        var out = new ArrayList<Integer>();
        try (var st = db.createStatement(); var rs = st.executeQuery(
                "select namtc from public.tbldmnamtaichinh where mst='" + mst + "' order by namtc desc")) {
            while (rs.next()) out.add(rs.getInt(1));
        }
        return out;
    }

    private void execute(String sql) throws SQLException {
        try (var st = db.createStatement()) { st.execute(sql); }
    }

    private void quietly(String sql) {
        try {
            execute(sql);
        } catch (SQLException ignored) {
            // Best effort cleanup of synthetic rows; a later pass retries foreign keys.
        }
    }

    private String scalar(String sql) throws SQLException {
        try (var st = db.createStatement(); var rs = st.executeQuery(sql)) {
            assertTrue(rs.next());
            return rs.getString(1);
        }
    }

    private static String yy(int year) {
        return String.format("%02d", year % 100);
    }
}
