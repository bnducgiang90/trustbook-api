package org.klkt.klktaccouting.commerce;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class PaymentFilesTests {
    static byte[] bytes(int... values) {
        byte[] out = new byte[values.length];
        for (int i = 0; i < values.length; i++) out[i] = (byte) values[i];
        return out;
    }

    @Test void acceptsPngJpegAndPdfByTheirFirstBytes() {
        assertEquals("image/png", PaymentFiles.sniff(bytes(0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0)));
        assertEquals("image/jpeg", PaymentFiles.sniff(bytes(0xFF, 0xD8, 0xFF, 0xE0, 0, 0x10)));
        assertEquals("application/pdf", PaymentFiles.sniff("%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII)));
    }

    @Test void refusesSvgHtmlAndEmptyFilesWhateverTheirName() {
        assertNull(PaymentFiles.sniff("<svg xmlns=\"http://www.w3.org/2000/svg\"></svg>".getBytes(StandardCharsets.UTF_8)));
        assertNull(PaymentFiles.sniff("<!doctype html><script>".getBytes(StandardCharsets.UTF_8)));
        assertNull(PaymentFiles.sniff(new byte[0]));
        assertNull(PaymentFiles.sniff(bytes(0x89, 'P', 'N')));
    }

    @Test void namesLoseTheirPathAndOddCharacters() {
        assertEquals("sao ke 12.pdf", PaymentFiles.cleanName("C:\\Users\\a\\sao ke 12.pdf"));
        assertEquals("anh.png", PaymentFiles.cleanName("../../anh<script>.png".replace("<script>", "")));
        assertEquals("chung-tu", PaymentFiles.cleanName("///"));
        assertEquals(120, PaymentFiles.cleanName("a".repeat(200) + ".pdf").length());
        assertEquals("biên lai.jpg", PaymentFiles.cleanName("biên lai.jpg"));
    }

    @Test void limitsAreTenMegabytesForOperatorsAndFiveForBuyers() {
        assertEquals(10_485_760, PaymentFiles.MAX_BYTES);
        assertEquals(5_242_880, Payments.CLAIM_MAX_BYTES);
    }

    @Test void bankAccountProposalNeedsSixDigitBin() {
        var ok = BankAccounts.validate(new BankAccounts.Proposal("970436", "Vietcombank", "0123 456 789", "CONG TY TNHH TRUSTBOOK", "Tài khoản chính"));
        assertEquals("0123456789", ok.get("account"));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
            () -> BankAccounts.validate(new BankAccounts.Proposal("9704", "VCB", "0123456789", "A", "Tài khoản chính")));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
            () -> BankAccounts.validate(new BankAccounts.Proposal("970436", "VCB", "0123456789", "A", "ngắn")));
    }
}
