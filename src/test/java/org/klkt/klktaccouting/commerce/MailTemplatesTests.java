package org.klkt.klktaccouting.commerce;

import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.commerce.mail.MailModels;
import org.klkt.klktaccouting.commerce.mail.MailTemplates;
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
        assertEquals(20, MailTemplates.CATALOG.size());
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

    @Test void moneyAndTimeUseVietnameseFormat() {
        assertEquals("2.844.300 đ", MailModels.money(2_844_300));
        assertEquals("0 đ", MailModels.money(0));
        assertEquals("(1.000 đ)", MailModels.money(-1000));
        assertEquals("10:30, 10/12/2026", MailModels.time(java.time.Instant.parse("2026-12-10T03:30:00Z")));
    }
}
