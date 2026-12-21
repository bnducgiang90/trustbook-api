package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.controller.portal.OpeningBalances;
import org.klkt.klktaccouting.controller.voucher.VoucherErrors;
import org.klkt.klktaccouting.exception.CommerceProblem;
import org.klkt.klktaccouting.exception.VoucherRuleErrors;
import org.klkt.klktaccouting.security.SampleContextInterceptor;
import org.klkt.klktaccouting.service.commerce.EnrollmentService;
import org.klkt.klktaccouting.service.commerce.OrderService;
import org.klkt.klktaccouting.service.commerce.SignupService;
import org.klkt.klktaccouting.service.commerce.TrialService;
import org.klkt.klktaccouting.service.portal.ItemService;
import org.klkt.klktaccouting.service.portal.OpeningService;
import org.klkt.klktaccouting.service.portal.RenumberService;
import org.klkt.klktaccouting.service.purchase.PurchaseService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.junit.jupiter.api.Assertions.*;

/**
 * FEAT-BA-1712 QA Review R1 regression suite covering QA-01 through QA-17 (BE contract & security).
 */
@ScratchDatabaseTest
@Transactional
class Ba1712QaR1RegressionTests {
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    @Autowired TrialService trialService;
    @Autowired SignupService signupService;
    @Autowired OrderService orderService;
    @Autowired EnrollmentService enrollmentService;
    @Autowired SampleContextInterceptor sampleInterceptor;
    @Autowired ItemService itemService;
    @Autowired OpeningService openingService;
    @Autowired RenumberService renumberService;
    @Autowired PurchaseService purchaseService;

    private String mst;
    private String ownerUid;
    private String reviewerUid;
    private String opsUid;

    @BeforeEach
    void fixture() {
        long rnd = ThreadLocalRandom.current().nextLong(10_000_000L, 99_999_999L);
        mst = "96" + rnd;
        ownerUid = "qa-owner-" + rnd;
        reviewerUid = "qa-rev-" + rnd;
        opsUid = "qa-ops-" + rnd;

        jdbc.update("""
                insert into public.k_users(u_id, username, email, hash_password, password, org_id, org_u_id, fullname)
                values (?, ?, ?, 'x', 'x', 1, 'org-qa', 'Owner QA'),
                       (?, ?, ?, 'x', 'x', 1, 'org-qa', 'Reviewer QA'),
                       (?, ?, ?, 'x', 'x', 1, 'org-qa', 'Ops QA')
                """,
                ownerUid, "owner_" + rnd, "owner_" + rnd + "@qa.test",
                reviewerUid, "rev_" + rnd, "rev_" + rnd + "@qa.test",
                opsUid, "ops_" + rnd, "ops_" + rnd + "@qa.test");

        jdbc.update("insert into public.k_orgs(tax_code, k_name, email, address) values (?, 'QA Org', 'org@qa.test', 'Ha Noi') on conflict do nothing", mst);
        jdbc.update("insert into purchase.unit(mst, name) values (?, 'QA Unit')", mst);
        jdbc.update("insert into purchase.member(mst, uid, reviewer) values (?, ?, false), (?, ?, true)",
                mst, ownerUid, mst, reviewerUid);
        jdbc.update("insert into purchase.period(mst, month, is_open) values (?, '2026-01-01', true)", mst);
        jdbc.update("insert into portal_v2.unit_access(mst, user_id, role) values (?, ?, 'manager'), (?, ?, 'manager')",
                mst, ownerUid, mst, reviewerUid);
        jdbc.update("""
                insert into portal_v2.unit_permission(mst, user_id, permission, granted_by)
                values (?, ?, 'voucher.reopen', ?),
                       (?, ?, 'item.write', ?),
                       (?, ?, 'voucher.renumber', ?),
                       (?, ?, 'voucher.renumber.approve', ?)
                """,
                mst, reviewerUid, ownerUid,
                mst, ownerUid, ownerUid,
                mst, ownerUid, ownerUid,
                mst, reviewerUid, ownerUid);
        jdbc.update("insert into public.tbldmnamtaichinh(mst, namtc, trang_thai) values (?, 2026, 1)", mst);
        jdbc.update("""
                insert into public.tbldmtaikhoan(mst,sohieutk,ten_tk,co_chitiet,su_dung,trang_thai,chitiet_doituong,du_no_dau_ky,du_co_dau_ky)
                select ?, code, code, 0, 1, 1, 0, 0, 0 from unnest(array['1111','1331','156','331','632']) code
                """, mst);
        jdbc.update("insert into portal_v2.item_group(mst, code, name, created_by) values (?, 'G1', 'Nhom Hang 1', ?)", mst, ownerUid);
        jdbc.update("insert into commerce.staff_permission(user_id, permission) values (?, 'trial.extend.approve')", opsUid);
    }

    @Test
    void qa01_qa04_qa07_qa11_qa12_qa13_qa15_trialAndCommerceContracts() throws Exception {
        // Seed Partner offer for QA-04
        jdbc.update("""
                insert into commerce.offer(plan,version,monthly,tax_label,tax_bps,units,seats,terms_version,terms,
                    bank_name,bank_account,beneficiary,enabled,effective_from)
                values('Partner','qa-v1',1490000,'VAT',1000,10,10,'v1','Terms','Bank','001','TB',true,now()-interval '1 day'),
                      ('Basic','qa-v1',499000,'VAT',1000,1,5,'v1','Terms','Bank','001','TB',true,now()-interval '1 day'),
                      ('Pro','qa-v1',1999000,'VAT',1000,5,20,'v1','Terms','Bank','001','TB',true,now()-interval '1 day')
                on conflict do nothing
                """);

        // QA-04: Partner trial accepts unit: { taxCode, name, address } without opening a client book
        String partnerReqId = UUID.randomUUID().toString();
        String partnerMst = "010" + ThreadLocalRandom.current().nextLong(1_000_000L, 9_999_999L);
        // Compute valid check digit for 10-digit MST
        int[] w = {31, 29, 23, 19, 17, 13, 7, 5, 3};
        int sum = 0;
        for (int i = 0; i < 9; i++) sum += w[i] * (partnerMst.charAt(i) - '0');
        int check = 10 - (sum % 11);
        if (check >= 10) {
            partnerMst = "0100100008"; // fallback valid MST? Let's adjust digit 8 so check is 0..9
        } else {
            partnerMst = partnerMst.substring(0, 9) + check;
        }
        // Build valid 10-digit MST deterministically with leading 0
        String base9 = "01" + String.format("%07d", ThreadLocalRandom.current().nextInt(1_000_000, 9_999_999));
        for (int d = 0; d < 10; d++) {
            String cand = base9.substring(0, 8) + d;
            int s = 0;
            for (int i = 0; i < 9; i++) s += w[i] * (cand.charAt(i) - '0');
            int c = 10 - (s % 11);
            if (c >= 0 && c <= 9) { partnerMst = cand + c; break; }
        }
        ObjectNode partnerInput = mapper.createObjectNode()
                .put("plan", "Partner").put("consent", true).put("termsVersion", "v1")
                .put("requestId", partnerReqId);
        partnerInput.putObject("unit").put("taxCode", partnerMst).put("name", "Dai Ly Thue QA").put("address", "Ha Noi");
        JsonNode partnerPrepared = signupService.prepare(mapper.createObjectNode().put("uid", ownerUid).put("trial", true), partnerInput);
        JsonNode partnerCreated = signupService.create(partnerPrepared);
        assertEquals(14, partnerCreated.required("days").asInt());
        assertEquals("Partner", partnerCreated.required("plan").asText());
        assertEquals(10, partnerCreated.required("clientLimit").asInt());
        assertFalse(partnerCreated.has("request")); // No fake client book created
        assertEquals("active", signupService.status(partnerCreated).required("status").asText());
        String wid = partnerCreated.required("workspace").asText();

        // QA-15: Trial signup idempotent replay with same requestId succeeds
        JsonNode partnerReplay = signupService.create(partnerPrepared);
        assertEquals(wid, partnerReplay.required("workspace").asText());

        // QA-11: trial_status & trial_progress_v2 return milestonesTotal=5, items[5], nextStep, vouchersPosted
        JsonNode st = trialService.status(mapper.createObjectNode().put("wid", wid));
        assertEquals(5, st.required("milestonesTotal").asInt());
        assertTrue(st.hasNonNull("daysRemaining"));
        JsonNode prog = trialService.progress(mapper.createObjectNode().put("wid", wid).put("uid", ownerUid));
        assertEquals(5, prog.required("milestonesTotal").asInt());
        assertEquals(5, prog.required("items").size());
        assertTrue(prog.hasNonNull("nextStep"));
        assertTrue(prog.hasNonNull("vouchersPosted"));

        // QA-01 & QA-11 & QA-15: Pending extension appears in GET /ops/trial-extensions & opsDecide is idempotent on requestId
        JsonNode ext = trialService.extend(mapper.createObjectNode().put("wid", wid).put("uid", ownerUid),
                mapper.createObjectNode().put("requestId", UUID.randomUUID().toString()).put("version", 1));
        assertEquals("pending", ext.required("state").asText());
        assertFalse(ext.required("extended").asBoolean());
        assertEquals(ext.required("id").asText(), ext.required("requestId").asText());

        JsonNode opsList = trialService.opsListExtensions(mapper.createObjectNode().put("uid", opsUid).put("state", "pending"));
        assertTrue(opsList.required("items").size() >= 1);
        boolean found = false;
        for (JsonNode row : opsList.required("items")) {
            if (ext.required("id").asText().equals(row.path("id").asText())) found = true;
        }
        assertTrue(found, "Pending extension must be listed by trial_extension_list_v1");

        String decideReqId = UUID.randomUUID().toString();
        ObjectNode decInput = mapper.createObjectNode()
                .put("requestId", decideReqId).put("version", 1).put("decision", "approve").put("reason", "OK QA");
        JsonNode d1 = trialService.opsDecideExtension(mapper.createObjectNode().put("id", ext.required("id").asText()).put("uid", opsUid), decInput);
        JsonNode d2 = trialService.opsDecideExtension(mapper.createObjectNode().put("id", ext.required("id").asText()).put("uid", opsUid), decInput);
        assertEquals("approved", d1.required("state").asText());
        assertEquals(d1.required("version").asInt(), d2.required("version").asInt());

        // QA-07: Sample mode strict isolation via SampleContextInterceptor
        JsonNode sample = trialService.sample(mapper.createObjectNode().put("wid", wid).put("uid", ownerUid), null);
        String sampleToken = sample.required("token").asText();

        // 1) Mixing X-Portal-Sample + X-Portal-Unit -> 400 sample_unit_conflict
        MockHttpServletRequest mixReq = new MockHttpServletRequest("GET", "/api/portal/dashboard");
        mixReq.addHeader("X-Portal-Sample", sampleToken);
        mixReq.addHeader("X-Portal-Unit", mst);
        mixReq.setAttribute("user", Map.of("uid", ownerUid, "tax_code", mst));
        MockHttpServletResponse mixRes = new MockHttpServletResponse();
        assertFalse(sampleInterceptor.preHandle(mixReq, mixRes, new Object()));
        assertEquals(400, mixRes.getStatus());
        assertEquals("sample_unit_conflict", mapper.readTree(mixRes.getContentAsString()).path("code").asText());

        // 2) Mutating POST with X-Portal-Sample -> 403 sample_read_only
        MockHttpServletRequest postReq = new MockHttpServletRequest("POST", "/api/portal/items");
        postReq.addHeader("X-Portal-Sample", sampleToken);
        postReq.setAttribute("user", Map.of("uid", ownerUid, "tax_code", mst));
        MockHttpServletResponse postRes = new MockHttpServletResponse();
        assertFalse(sampleInterceptor.preHandle(postReq, postRes, new Object()));
        assertEquals(403, postRes.getStatus());
        assertEquals("sample_read_only", mapper.readTree(postRes.getContentAsString()).path("code").asText());

        // 3) GET with X-Portal-Sample -> 200 synthetic dataset (isSample=true, NEVER real MST)
        MockHttpServletRequest getReq = new MockHttpServletRequest("GET", "/api/portal/dashboard");
        getReq.addHeader("X-Portal-Sample", sampleToken);
        getReq.setAttribute("user", Map.of("uid", ownerUid, "tax_code", mst));
        MockHttpServletResponse getRes = new MockHttpServletResponse();
        assertFalse(sampleInterceptor.preHandle(getReq, getRes, new Object()));
        assertEquals(200, getRes.getStatus());
        JsonNode getBody = mapper.readTree(getRes.getContentAsString());
        assertTrue(getBody.path("isSample").asBoolean());
        assertNotEquals(mst, getBody.path("mst").asText());

        // QA-13: Pro workspace accepts mode="sme" (Basic -> Pro keeping sme books)
        UUID proWid = UUID.randomUUID();
        jdbc.update("insert into commerce.workspace(id, name, plan, begins, ends, anchor, unit_limit, seat_limit) values (?, 'Pro WS', 'Pro', now(), now() + interval '30 days', 1, 5, 20)", proWid);
        jdbc.update("insert into commerce.membership(workspace, user_id, role) values (?, ?, 'owner')", proWid, ownerUid);
        ObjectNode linkInput = mapper.createObjectNode().put("mst", mst).put("mode", "sme").put("opened", "2026-01-01").put("name", "Unit SME");
        assertDoesNotThrow(() -> orderService.setup(mapper.createObjectNode().put("wid", proWid.toString()).put("uid", ownerUid), linkInput));

        // QA-12 & QA-15: After E (trial read-only), OrderService.setup throws CommerceProblem(code="trial_read_only")
        // and C114 enrollment_reply_v1 blocks with V0403 trial_read_only
        UUID reqId = UUID.randomUUID();
        jdbc.update("update commerce.trial set ends = now() - interval '1 hour', archive_at = now() + interval '29 days' where workspace = ?::uuid", wid);
        jdbc.update("update commerce.workspace set ends = now() - interval '1 hour' where id = ?::uuid", wid);
        CommerceProblem cp = assertThrows(CommerceProblem.class, () ->
                orderService.setup(mapper.createObjectNode().put("wid", wid).put("uid", ownerUid), linkInput));
        assertEquals("trial_read_only", cp.code());

        jdbc.update("""
                insert into commerce.unit_request(id, workspace, applicant, mst, name, mode, opened, email, address, status)
                values (?, ?::uuid, ?, ?, 'Req QA', 'sme', '2026-01-01', 'a@b.test', 'HN', 'need_info')
                """, reqId, wid, ownerUid, mst);
        SQLException replyErr = assertThrows(SQLException.class, () ->
                enrollmentService.reply(
                        mapper.createObjectNode().put("wid", wid).put("id", reqId.toString()).put("uid", ownerUid),
                        mapper.createObjectNode().put("message", "Bo sung giay to sau moc E")));
        assertEquals("V0403", replyErr.getSQLState());
    }

    @Test
    void qa02_qa06_qa08_qa10_qa16_qa17_portalContracts() throws Exception {
        // QA-08: OpeningBalances controller carries @VoucherRuleErrors
        assertTrue(OpeningBalances.class.isAnnotationPresent(VoucherRuleErrors.class));

        // QA-16: GET /portal/items returns groups[]
        ObjectNode itemCtx = mapper.createObjectNode().put("mst", mst).put("uid", ownerUid).put("year", 2026);
        JsonNode searchRes = itemService.search(itemCtx, mapper.createObjectNode().put("page", 1).put("size", 30));
        assertTrue(searchRes.required("groups").isArray());
        assertEquals(1, searchRes.required("groups").size());

        ObjectNode createReq = mapper.createObjectNode()
                .put("code", "VT-QA").put("name", "Vat Tu QA").put("groupId", "G1").put("uom", "Cai")
                .put("requestId", UUID.randomUUID().toString());
        createReq.putArray("accounts").add("156");
        JsonNode created = itemService.create(itemCtx, createReq);
        String itemId = created.required("id").asText();

        // QA-17: ItemService.saveOpening ignores client JSON year override & uses server session year (2026)
        ObjectNode opCtx = itemCtx.deepCopy().put("warehouse", "K1").put("itemId", itemId);
        ObjectNode opInput = mapper.createObjectNode().put("year", 2020);
        opInput.putArray("balances").addObject().put("account", "156").put("qty", 5).put("amount", 500000).put("confirmed", true);
        JsonNode opSaved = itemService.saveOpening(opCtx, opInput);
        assertEquals(2026, opSaved.required("year").asInt());
        assertTrue(opSaved.has("costDirty"));

        // QA-08: opening_rows_v1 (stock) exposes itemId
        JsonNode state = openingService.state(mapper.createObjectNode().put("mst", mst).put("uid", ownerUid).put("year", 2026));
        assertEquals(itemId, state.required("stock").get(0).required("itemId").asText());

        // QA-02 & QA-10: Renumber list & preview pagination + contract fields
        ObjectNode rnPreview = (ObjectNode) renumberService.preview(itemCtx, mapper.createObjectNode()
                .put("year", 2026).put("fromMonth", 1).put("toMonth", 1).put("mode", "both").put("reason", "QA list test")
                .put("page", 1).put("size", 10));
        assertEquals(1, rnPreview.required("page").asInt());
        assertEquals(10, rnPreview.required("size").asInt());
        assertEquals(ownerUid, rnPreview.required("createdBy").asText());
        assertEquals("Owner QA", rnPreview.required("createdByName").asText());
        assertEquals("QA list test", rnPreview.required("reason").asText());

        JsonNode rnList = renumberService.list(itemCtx, mapper.createObjectNode().put("year", 2026).put("page", 1).put("size", 20));
        assertEquals(1, rnList.required("total").asInt());
        assertEquals(rnPreview.required("id").asText(), rnList.required("items").get(0).required("id").asText());

        // QA-06: voucher_check rejects unknown allocation role 'deductible_tax' (must use canonical 'tax_deductible')
        String checkJson = jdbc.queryForObject(
                "select portal_v2.voucher_check(?, 'muahang', '2026-01-10'::date, ?::jsonb, 'submit', null)::text",
                String.class, mst,
                """
                {"schemaVersion":4,"supportsAllocations":true,"currency":"VND",
                 "entries":[{"lineId":"E1","debit":"1331","credit":"331","amount":10}],
                 "invoiceIn":[{"tienHang":"100","tienThue":"10","tongTien":"110",
                   "allocations":[{"entryId":"E1","role":"deductible_tax","amount":"999"}]}]}
                """);
        JsonNode checkRes = mapper.readTree(checkJson);
        assertFalse(checkRes.required("ok").asBoolean(), "Unknown role deductible_tax must be rejected!");
    }

    @Test
    void qa16_duplicateItemReturnsExistingObjectViaVoucherErrors() throws Exception {
        ObjectNode itemCtx = mapper.createObjectNode().put("mst", mst).put("uid", ownerUid).put("year", 2026);
        ObjectNode createReq = mapper.createObjectNode()
                .put("code", "VT-DUP").put("name", "Vat Tu Dup").put("groupId", "G1").put("uom", "Cai")
                .put("requestId", UUID.randomUUID().toString());
        createReq.putArray("accounts").add("156");
        JsonNode created = itemService.create(itemCtx, createReq);
        String itemId = created.required("id").asText();

        createReq.put("requestId", UUID.randomUUID().toString());
        SQLException dupEx = assertThrows(SQLException.class, () -> itemService.create(itemCtx, createReq));
        JsonNode dupBody = new VoucherErrors().database(dupEx).getBody();
        assertNotNull(dupBody);
        assertEquals("item_exists", dupBody.path("code").asText());
        assertEquals(itemId, dupBody.path("existing").path("id").asText());
        assertEquals("VT-DUP", dupBody.path("existing").path("code").asText());
    }

    @Test
    void qaR201_purchaseNonDeductibleTaxCannotBeForgedByClient() throws Exception {
        jdbc.update("""
                insert into public.tblkhachhang_nhacungcap(mst,id,mst_kh_ncc,ten_congty,khach_hang,nha_cungcap,trang_thai,updated_by)
                values (?, 'SUP1', '0109998887', 'NCC QA R201', true, true, 1, 'qa')
                """, mst);
        jdbc.update("""
                insert into public.tbldmvattu_hanghoa(mst,sohieutk,ma_kho,ma_nhom,ma_vattu,ten_vattu,dvt,luong_dau_ky,gia_tri_dau_ky,nam,trang_thai)
                values (?, '156', 'K1', 'G1', 'SKU-R201', 'Hang QA R201', 'cai', 0, 0, 2026, 1)
                """, mst);

        String docId = UUID.randomUUID().toString();
        ObjectNode makerCtx = mapper.createObjectNode()
                .put("uid", ownerUid).put("username", "owner_qa")
                .put("mst", mst).put("month", "2026-01-01").put("id", docId);
        ObjectNode revCtx = mapper.createObjectNode()
                .put("uid", reviewerUid).put("username", "rev_qa")
                .put("mst", mst).put("month", "2026-01-01").put("id", docId);

        ObjectNode saveCmd = mapper.createObjectNode().put("action", "SAVE").put("version", 0);
        ObjectNode draft = saveCmd.putObject("draft")
                .put("date", "2026-01-15").put("invoiceDate", "2026-01-15")
                .put("supplier", "SUP1").put("series", "1C26T").put("invoice", "R201-001")
                .put("note", "QA-R2-01 forged tax").put("nonDeductible", true);
        draft.putArray("lines").addObject()
                .put("lineId", "pl-forged")
                .put("sku", "SKU-R201").put("account", "156").put("warehouse", "K1").put("group", "G1")
                .put("qty", 1).put("price", 1000000).put("vat", 10)
                .put("nonDeductible", true).put("nonDeductibleTax", 999999);

        purchaseService.change(makerCtx, saveCmd);

        // 1) PurchaseService.draft() must NOT persist client-supplied nonDeductibleTax
        String storedBody = jdbc.queryForObject("select body::text from purchase.receipt where id = ?::uuid", String.class, docId);
        JsonNode storedLine = mapper.readTree(storedBody).path("lines").get(0);
        assertFalse(storedLine.has("nonDeductibleTax"), "PurchaseService.draft() must drop client nonDeductibleTax");

        // 2) Defense-in-depth: even if nonDeductibleTax=999999 existed in purchase.receipt.body, post_receipt must ignore it
        jdbc.update("""
                update purchase.receipt
                set body = jsonb_set(body, '{lines,0,nonDeductibleTax}', '"999999"'::jsonb, true)
                where id = ?::uuid
                """, docId);

        purchaseService.change(makerCtx, mapper.createObjectNode().put("action", "SUBMIT").put("version", 1));
        purchaseService.change(revCtx, mapper.createObjectNode().put("action", "APPROVE").put("version", 2));
        purchaseService.change(revCtx, mapper.createObjectNode().put("action", "POST").put("version", 3));

        String hdrId = jdbc.queryForObject("select header_id from purchase.receipt where id = ?::uuid", String.class, docId);
        assertNotNull(hdrId);
        assertEquals(1100000L, jdbc.queryForObject(
                "select so_tien::bigint from public.tblchungtu_dtl_hachtoan where mst = ? and hdr_id = ? and tk_no = '156' and tk_co = '331'",
                Long.class, mst, hdrId));
        assertEquals(0, jdbc.queryForObject(
                "select count(*) from public.tblchungtu_dtl_hachtoan where mst = ? and hdr_id = ? and tk_no = '1331'",
                Integer.class, mst, hdrId));
        assertEquals(1100000L, jdbc.queryForObject(
                "select thanh_tien::bigint from public.tblchungtu_dtl_nhapvattu where mst = ? and hdr_id = ?",
                Long.class, mst, hdrId));
        assertEquals(100000L, jdbc.queryForObject(
                "select thue::bigint from public.tblchungtu_dtl_hoadon where mst = ? and hdr_id = ?",
                Long.class, mst, hdrId));
        assertEquals(1100000L, jdbc.queryForObject(
                "select tongtien::bigint from public.tblchungtu_dtl_hoadon where mst = ? and hdr_id = ?",
                Long.class, mst, hdrId));
    }

    @Test
    void qaR201_purchasePostReceiptUsesStableF06TieBreakForTenOrMoreLines() throws Exception {
        jdbc.update("""
                insert into public.tblkhachhang_nhacungcap(mst,id,mst_kh_ncc,ten_congty,khach_hang,nha_cungcap,trang_thai,updated_by)
                values (?, 'SUP2', '0109998888', 'NCC QA F06', true, true, 1, 'qa')
                """, mst);
        jdbc.update("""
                insert into public.tbldmvattu_hanghoa(mst,sohieutk,ma_kho,ma_nhom,ma_vattu,ten_vattu,dvt,luong_dau_ky,gia_tri_dau_ky,nam,trang_thai)
                values (?, '156', 'K1', 'G1', 'SKU-F06', 'Hang QA F06', 'cai', 0, 0, 2026, 1)
                """, mst);

        // Case A: 10 identical lines without lineId -> lpad(ord, 6, '0') yields '000001'..'000010';
        // F-06 binary DESC tie-break awards the 1 VND VAT (round(10 * 10%)) to line 10 ('000010'), NOT line 9 ('9').
        String docA = UUID.randomUUID().toString();
        ObjectNode makerA = mapper.createObjectNode()
                .put("uid", ownerUid).put("username", "owner_qa")
                .put("mst", mst).put("month", "2026-01-01").put("id", docA);
        ObjectNode revA = mapper.createObjectNode()
                .put("uid", reviewerUid).put("username", "rev_qa")
                .put("mst", mst).put("month", "2026-01-01").put("id", docA);
        ObjectNode saveA = mapper.createObjectNode().put("action", "SAVE").put("version", 0);
        ObjectNode draftA = saveA.putObject("draft")
                .put("date", "2026-01-16").put("invoiceDate", "2026-01-16")
                .put("supplier", "SUP2").put("series", "1C26T").put("invoice", "R201-F06A")
                .put("note", "F06 10 lines lpad").put("nonDeductible", true);
        var linesA = draftA.putArray("lines");
        for (int i = 1; i <= 10; i++) {
            linesA.addObject()
                    .put("sku", "SKU-F06").put("account", "156").put("warehouse", "K1").put("group", "G1")
                    .put("qty", 1).put("price", 1).put("vat", 10).put("nonDeductible", true);
        }
        purchaseService.change(makerA, saveA);
        purchaseService.change(makerA, mapper.createObjectNode().put("action", "SUBMIT").put("version", 1));
        purchaseService.change(revA, mapper.createObjectNode().put("action", "APPROVE").put("version", 2));
        purchaseService.change(revA, mapper.createObjectNode().put("action", "POST").put("version", 3));

        String hdrA = jdbc.queryForObject("select header_id from purchase.receipt where id = ?::uuid", String.class, docA);
        assertEquals(1L, jdbc.queryForObject(
                "select thue::bigint from public.tblchungtu_dtl_hoadon where mst = ? and hdr_id = ? and id = ?",
                Long.class, mst, hdrA, hdrA + "-10"));
        assertEquals(2L, jdbc.queryForObject(
                "select thanh_tien::bigint from public.tblchungtu_dtl_nhapvattu where mst = ? and hdr_id = ? and id = ?",
                Long.class, mst, hdrA, hdrA + "-10"));
        assertEquals(0L, jdbc.queryForObject(
                "select thue::bigint from public.tblchungtu_dtl_hoadon where mst = ? and hdr_id = ? and id = ?",
                Long.class, mst, hdrA, hdrA + "-9"));
        assertEquals(11L, jdbc.queryForObject(
                "select sum(so_tien)::bigint from public.tblchungtu_dtl_hachtoan where mst = ? and hdr_id = ? and tk_no = '156'",
                Long.class, mst, hdrA));

        // Case B: 10 identical lines WITH explicit lineId -> 'z-first' on line 1 outranks 'a-02'..'a-10' in binary DESC order.
        String docB = UUID.randomUUID().toString();
        ObjectNode makerB = mapper.createObjectNode()
                .put("uid", ownerUid).put("username", "owner_qa")
                .put("mst", mst).put("month", "2026-01-01").put("id", docB);
        ObjectNode revB = mapper.createObjectNode()
                .put("uid", reviewerUid).put("username", "rev_qa")
                .put("mst", mst).put("month", "2026-01-01").put("id", docB);
        ObjectNode saveB = mapper.createObjectNode().put("action", "SAVE").put("version", 0);
        ObjectNode draftB = saveB.putObject("draft")
                .put("date", "2026-01-17").put("invoiceDate", "2026-01-17")
                .put("supplier", "SUP2").put("series", "1C26T").put("invoice", "R201-F06B")
                .put("note", "F06 10 lines lineId").put("nonDeductible", true);
        var linesB = draftB.putArray("lines");
        for (int i = 1; i <= 10; i++) {
            String lid = (i == 1) ? "z-first" : String.format("a-%02d", i);
            linesB.addObject()
                    .put("lineId", lid)
                    .put("sku", "SKU-F06").put("account", "156").put("warehouse", "K1").put("group", "G1")
                    .put("qty", 1).put("price", 1).put("vat", 10).put("nonDeductible", true);
        }
        purchaseService.change(makerB, saveB);
        purchaseService.change(makerB, mapper.createObjectNode().put("action", "SUBMIT").put("version", 1));
        purchaseService.change(revB, mapper.createObjectNode().put("action", "APPROVE").put("version", 2));
        purchaseService.change(revB, mapper.createObjectNode().put("action", "POST").put("version", 3));

        String hdrB = jdbc.queryForObject("select header_id from purchase.receipt where id = ?::uuid", String.class, docB);
        assertEquals(1L, jdbc.queryForObject(
                "select thue::bigint from public.tblchungtu_dtl_hoadon where mst = ? and hdr_id = ? and id = ?",
                Long.class, mst, hdrB, hdrB + "-1"));
        assertEquals(2L, jdbc.queryForObject(
                "select thanh_tien::bigint from public.tblchungtu_dtl_nhapvattu where mst = ? and hdr_id = ? and id = ?",
                Long.class, mst, hdrB, hdrB + "-1"));
        assertEquals(0L, jdbc.queryForObject(
                "select thue::bigint from public.tblchungtu_dtl_hoadon where mst = ? and hdr_id = ? and id = ?",
                Long.class, mst, hdrB, hdrB + "-10"));
        assertEquals(11L, jdbc.queryForObject(
                "select sum(so_tien)::bigint from public.tblchungtu_dtl_hachtoan where mst = ? and hdr_id = ? and tk_no = '156'",
                Long.class, mst, hdrB));
    }

    @Test
    void qaUat7903_voucherCheckIgnoresPlaceholderRowsButBlocksRealDataInDisallowedTabs() throws Exception {
        // 1) phieuthutienmat (allowed: stockOut, invoiceOut; disallowed: stockIn, invoiceIn, assets)
        // FE blank placeholder rows containing only key/lineId or empty values must NOT trigger tab_not_allowed.
        String ptPlaceholderJson = jdbc.queryForObject(
                "select portal_v2.voucher_check(?, 'phieuthutienmat', '2026-01-10'::date, ?::jsonb, 'draft', null)::text",
                String.class, mst,
                """
                {"schemaVersion":4,"supportsAllocations":true,"currency":"VND",
                 "entries":[{"key":"e1","lineId":"E1","debit":"1111","credit":"511","amount":"250000"}],
                 "stockIn":[{"key":"k1","lineId":"l1"}],
                 "stockOut":[{"key":"k2","lineId":"l2"}],
                 "invoiceIn":[{"key":"k3","lineId":"l3","soHoaDon":"","tienHang":null,"allocations":[],"khongKhauTru":false}],
                 "invoiceOut":[{"key":"k4","lineId":"l4"}],
                 "assets":[{"key":"k5","lineId":"l5"}]}
                """);
        JsonNode ptPlaceholder = mapper.readTree(ptPlaceholderJson);
        assertTrue(ptPlaceholder.required("ok").asBoolean(), "Placeholder rows in disallowed tabs must be ignored: " + ptPlaceholderJson);
        assertEquals(0, ptPlaceholder.required("issues").size());

        // 2) phieuchitienmat (disallowed: stockOut, invoiceOut, assets) with placeholder rows also passes
        String pcPlaceholderJson = jdbc.queryForObject(
                "select portal_v2.voucher_check(?, 'phieuchitienmat', '2026-01-10'::date, ?::jsonb, 'submit', null)::text",
                String.class, mst,
                """
                {"schemaVersion":4,"supportsAllocations":true,"currency":"VND",
                 "entries":[{"key":"e1","lineId":"E1","debit":"331","credit":"1111","amount":"100000"}],
                 "stockIn":[{"key":"k1","lineId":"l1"}],
                 "stockOut":[{"key":"k2","lineId":"l2"}],
                 "invoiceIn":[{"key":"k3","lineId":"l3"}],
                 "invoiceOut":[{"key":"k4","lineId":"l4"}],
                 "assets":[{"key":"k5"}]}
                """);
        JsonNode pcPlaceholder = mapper.readTree(pcPlaceholderJson);
        assertTrue(pcPlaceholder.required("ok").asBoolean(), "Placeholder rows on phieuchitienmat must be ignored: " + pcPlaceholderJson);

        // 3) Real business data in disallowed tabs (stockIn, invoiceIn, assets on phieuthutienmat) MUST still be blocked
        String ptDisallowedJson = jdbc.queryForObject(
                "select portal_v2.voucher_check(?, 'phieuthutienmat', '2026-01-10'::date, ?::jsonb, 'draft', null)::text",
                String.class, mst,
                """
                {"schemaVersion":4,"supportsAllocations":true,"currency":"VND",
                 "entries":[{"key":"e1","lineId":"E1","debit":"1111","credit":"511","amount":"250000"}],
                 "stockIn":[{"key":"k1","lineId":"l1","maVatTu":"VT01","soLuong":1}],
                 "invoiceIn":[{"key":"k2","lineId":"l2","soHoaDon":"000123"}],
                 "assets":[{"key":"k3","lineId":"l3","code":"TS01","value":1000000}]}
                """);
        JsonNode ptDisallowed = mapper.readTree(ptDisallowedJson);
        assertFalse(ptDisallowed.required("ok").asBoolean(), "Real business data in disallowed tabs must be blocked");
        var blockedTabs = new java.util.HashSet<String>();
        for (JsonNode iss : ptDisallowed.required("issues")) {
            if ("tab_not_allowed".equals(iss.path("code").asText())) {
                blockedTabs.add(iss.path("tab").asText());
            }
        }
        assertEquals(java.util.Set.of("stockIn", "invoiceIn", "assets"), blockedTabs);

        // 4) Legacy draft preservation: existing 1 real row in disallowed tab stays warning when count does not grow,
        // while adding a 2nd real row is blocked with tab_not_allowed.
        String existingLegacy = """
                {"schemaVersion":3,"currency":"VND",
                 "invoiceIn":[{"key":"old1","soHoaDon":"OLD-01"}],
                 "assets":[{"key":"a1"}]}
                """;
        String updatedKeepLegacy = jdbc.queryForObject(
                "select portal_v2.voucher_check(?, 'phieuthutienmat', '2026-01-10'::date, ?::jsonb, 'draft', ?::jsonb)::text",
                String.class, mst,
                """
                {"schemaVersion":4,"supportsAllocations":true,"currency":"VND",
                 "stockIn":[{"key":"k1","lineId":"l1"}],
                 "invoiceIn":[{"key":"old1","lineId":"l2","soHoaDon":"OLD-01"}],
                 "assets":[{"key":"a1","lineId":"l3"}]}
                """, existingLegacy);
        JsonNode keepNode = mapper.readTree(updatedKeepLegacy);
        assertTrue(keepNode.required("ok").asBoolean(), "Keeping existing legacy row with placeholder in other tabs must warn only");
        assertTrue(keepNode.required("warnings").toString().contains("legacy_tab_data"));

        String updatedAddRow = jdbc.queryForObject(
                "select portal_v2.voucher_check(?, 'phieuthutienmat', '2026-01-10'::date, ?::jsonb, 'draft', ?::jsonb)::text",
                String.class, mst,
                """
                {"schemaVersion":4,"supportsAllocations":true,"currency":"VND",
                 "invoiceIn":[{"key":"old1","soHoaDon":"OLD-01"},{"key":"new2","soHoaDon":"NEW-02"}]}
                """, existingLegacy);
        JsonNode addNode = mapper.readTree(updatedAddRow);
        assertFalse(addNode.required("ok").asBoolean(), "Adding a new real row in disallowed tab must be blocked");
        assertTrue(addNode.required("issues").toString().contains("tab_not_allowed"));
    }

    @Test
    void qaUat79_settlementNoticesSkipsTrialOutboxWithoutViolatingStateCheck() throws Exception {
        String eventKey = "trial-stale-check-" + UUID.randomUUID();
        jdbc.update("""
                insert into commerce.mail_outbox(event_key, template, recipient, data, priority, state)
                values (?, 'TRIAL_WARN', 'qa-trial@test.local', '{}'::jsonb, 5, 'queued')
                """, eventKey);

        // Invoke commerce.settlement_notices_v1 (the 30s background Provisioning job path when TRUSTBOOK_SERVICE_MAIL=false)
        assertDoesNotThrow(() -> jdbc.execute((java.sql.Connection con) -> {
            try (var cs = con.prepareCall("CALL commerce.settlement_notices_v1(?, ?)")) {
                cs.setString(1, "{}");
                cs.registerOutParameter(2, java.sql.Types.REF_CURSOR);
                cs.setNull(2, java.sql.Types.REF_CURSOR);
                cs.execute();
                try (var rs = (java.sql.ResultSet) cs.getObject(2)) {
                    assertNotNull(rs);
                    assertTrue(rs.next());
                    assertTrue(rs.getBoolean("checked"));
                }
            }
            return null;
        }));

        Map<String, Object> row = jdbc.queryForMap(
                "select state, last_error from commerce.mail_outbox where event_key = ?", eventKey);
        assertEquals("skipped", row.get("state"));
        assertNotNull(row.get("last_error"));
    }
}
