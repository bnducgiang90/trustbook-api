package org.klkt.klktaccouting.commerce;

import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.commerce.mail.MailModels;
import org.klkt.klktaccouting.commerce.mail.MailTemplates;
import org.klkt.klktaccouting.commerce.mail.MailModelsAccess;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/** Every mail template renders with sample data and follows the copy rules of the public pages (spec R5.2.5, N4). */
class MailTemplatesTests {
    private static final String BANNED_CHARS = "\u2014\u2013\u2212\u2192\u00B7\u201C\u201D";
    private final MailTemplates templates = new MailTemplates();
    private final MailModels models = new MailModels(new DriverManagerDataSource(),
        new CompanyInfo("Công ty TNHH TrustBook", "0000000000", "Địa chỉ thử nghiệm", "0900 000 000", "hotro@example.test", null, null),
        "https://app.example.test");

    private static List<String> bannedWords() throws Exception {
        try (var in = new BufferedReader(new InputStreamReader(
            MailTemplatesTests.class.getResourceAsStream("/commerce/site-copy-banned.txt"), StandardCharsets.UTF_8))) {
            return in.lines().map(String::strip).filter(l -> !l.isEmpty() && !l.startsWith("#")).map(l -> l.toLowerCase(Locale.ROOT)).toList();
        }
    }
    static String visible(String html) {
        return html.replaceAll("(?s)<style.*?</style>", " ").replaceAll("(?s)<[^>]+>", " ").replace("&nbsp;", " ");
    }

    @Test void everyTemplateRendersWithinTheRules() throws Exception {
        var banned = bannedWords();
        assertEquals(27, MailTemplates.CATALOG.size());
        for (var info : MailTemplates.CATALOG) {
            var r = templates.render(info.code(), models.sample(info.code()));
            String code = info.code();
            assertFalse(r.subject().isBlank(), code);
            assertTrue(r.subject().length() < 70, code + " subject: " + r.subject());
            assertFalse(r.preheader().isBlank(), code);
            assertTrue(r.text().length() > 80, code + " has a plain text part");
            assertTrue(r.text().contains("Chào Nguyễn Văn A,"), code + " greets by name");
            assertTrue(r.text().contains("Bạn nhận thư này vì có tài khoản TrustBook với email khach@example.test."), code);
            assertTrue(r.html().contains("cid:logo"), code);
            assertTrue(r.html().contains("Công ty TNHH TrustBook"), code + " footer");
            assertFalse(r.html().contains("<script"), code);
            assertFalse(r.text().contains("[(") || r.text().contains("${"), code + " unresolved: " + r.text());
            for (String part : List.of(r.subject(), r.preheader(), r.text(), visible(r.html()))) {
                for (char c : BANNED_CHARS.toCharArray()) assertTrue(part.indexOf(c) < 0, code + " uses " + c + ": " + part);
                assertFalse(part.codePoints().anyMatch(cp -> cp >= 0x1F300), code + " uses an emoji");
                String lower = part.toLowerCase(Locale.ROOT);
                for (String word : banned) assertFalse(lower.contains(word), code + " uses banned copy: " + word);
            }
        }
    }

    @Test void orderMailCarriesTransferDetailsAndQr() {
        var r = templates.render("E05", models.sample("E05"));
        assertEquals("Đơn TB123456: thông tin chuyển khoản", r.subject());
        for (String s : List.of("Basic, 6 tháng", "300.000 đ", "Vietcombank", "0123456789", "CONG TY TNHH TRUSTBOOK", "TB123456", "10:30, 10/12/2026"))
            assertTrue(r.text().contains(s), s);
        assertTrue(r.html().contains("cid:qr"));
        assertTrue(r.html().contains("https://app.example.test/#/portal/service?workspace="));
    }

    @Test void codeMailShowsTheSixDigits() {
        var r = templates.render("E01", models.sample("E01"));
        assertEquals("Mã xác thực TrustBook của bạn: 482915", r.subject());
        assertTrue(r.text().contains("482915"));
        assertFalse(r.html().contains("cid:qr"));
    }

    /** Spec P7: a new grant opens the books; a change names what changed and who did it. */
    @Test void accessMailsNameTheUnitAndTheChange() {
        var granted = templates.render("E20", models.sample("E20"));
        assertEquals("Bạn được cấp quyền vào sổ của Công ty TNHH Minh An", granted.subject());
        assertTrue(granted.text().contains("Nguyễn Văn A đã cấp cho bạn quyền kế toán"));
        assertTrue(granted.text().contains("https://app.example.test/#/vao-so/0101234567"));
        var changed = templates.render("E21", models.sample("E21"));
        assertTrue(changed.text().contains("Thay đổi: Đổi từ quản trị đơn vị sang kế toán"));
        assertTrue(changed.text().contains("Người thực hiện: Nguyễn Văn A"));
        var code = templates.render("E22", models.sample("E22"));
        assertEquals("Mã xác nhận TrustBook: 482915", code.subject());
        assertTrue(code.text().contains("chuyển quyền quản trị đơn vị Công ty TNHH Minh An"));
    }

    /** Spec P5 and P4: the request for more papers quotes what is missing; the staff mail names old and new roles. */
    @Test void bookInfoAndStaffMails() {
        var info = templates.render("E19", models.sample("E19"));
        assertEquals("Cần bổ sung hồ sơ mở sổ cho Công ty TNHH Minh An", info.subject());
        assertTrue(info.text().contains("Cần bổ sung: Gửi giấy ủy quyền"));
        assertTrue(info.text().contains("tab=units"));
        var staff = templates.render("I03", models.sample("I03"));
        assertTrue(staff.text().contains("Vai trò hiện tại: Vận hành thanh toán, Pháp chế"));
        assertTrue(staff.text().contains("https://app.example.test/#/noi-bo"));
        assertFalse(staff.text().contains("đã gỡ bạn"));
        var elsewhere = templates.render("I04", models.sample("I04"));
        assertEquals("Mã vào khu nội bộ TrustBook vừa gửi tới email khác", elsewhere.subject());
        assertTrue(elsewhere.text().contains("n***@example.com"));
        assertTrue(elsewhere.text().contains("https://app.example.test/#/ho-so"));
    }

    /** Spec P2: the approval mail leads straight into the books of the unit. */
    @Test void approvedBookMailOpensTheBooks() {
        var r = templates.render("E13", models.sample("E13"));
        assertTrue(r.html().contains("https://app.example.test/#/vao-so/0101234567"));
        assertTrue(r.text().contains("Vào sổ kế toán: https://app.example.test/#/vao-so/0101234567"));
        assertFalse(r.text().contains("Áp dụng"));
    }

    /** Spec P1: a manually recorded invoice shows its series, number and lookup code. */
    @Test void invoiceMailShowsSeriesNumberAndLookupCode() {
        var r = templates.render("E14", models.sample("E14"));
        for (String s : List.of("Ký hiệu: 1C26TTB", "Số hóa đơn: 123", "Mã tra cứu: A1B2C3D4", "Ngày phát hành: 11/12/2026"))
            assertTrue(r.text().contains(s), s);
        assertFalse(r.text().contains("tệp đính kèm"));
    }

    /** Spec P5: the operations inbox hears about a book request at once. */
    @Test void opsBookRequestMail() {
        var r = templates.render("I02", models.sample("I02"));
        assertEquals("Vận hành: yêu cầu mở sổ cho Công ty TNHH Minh An", r.subject());
        for (String s : List.of("Mã số thuế: 0101234567", "Loại sổ: Doanh nghiệp nhỏ và vừa", "https://app.example.test/#/noi-bo?tab=books"))
            assertTrue(r.text().contains(s), s);
        var digest = templates.render("I01", models.sample("I01"));
        assertTrue(digest.text().contains("0101234567, Yêu cầu mở sổ: chờ 5 giờ làm việc"), digest.text());
    }

    @Test void declineReasonUsesTheStandardTextOrTheNote() {
        assertEquals(BookEnrollment.DECLINE_REASONS.get("inactive"), MailModelsAccess.declineReason("inactive", "ghi chú nội bộ"));
        assertEquals("Thiếu giấy ủy quyền ký số.", MailModelsAccess.declineReason("other", "Thiếu giấy ủy quyền ký số."));
        assertEquals("Ghi chú cũ", MailModelsAccess.declineReason(null, "Ghi chú cũ"));
    }

    /** Spec P5: four working hours, Monday to Friday 08:00 to 17:30 in Vietnam. */
    @Test void workingMinutesSkipNightsAndWeekends() {
        // Friday 16:30 to Monday 09:30 (Vietnam time) is one hour on Friday and one and a half on Monday.
        var friday = java.time.Instant.parse("2026-12-11T09:30:00Z");
        var monday = java.time.Instant.parse("2026-12-14T02:30:00Z");
        assertEquals(150, OpsPayments.workingMinutes(friday, monday));
        assertEquals(0, OpsPayments.workingMinutes(monday, friday));
    }

    @Test void moneyAndTimeUseVietnameseFormat() {
        assertEquals("2.844.300 đ", MailModels.money(2_844_300));
        assertEquals("0 đ", MailModels.money(0));
        assertEquals("(1.000 đ)", MailModels.money(-1000));
        assertEquals("10:30, 10/12/2026", MailModels.time(java.time.Instant.parse("2026-12-10T03:30:00Z")));
    }
}
