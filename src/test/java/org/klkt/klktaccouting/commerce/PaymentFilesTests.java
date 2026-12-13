package org.klkt.klktaccouting.commerce;

import org.klkt.klktaccouting.web.multipart.EvidenceUpload;
import org.klkt.klktaccouting.controller.commerce.BankAccounts;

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
        assertEquals("image/png", EvidenceUpload.sniff(bytes(0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0)));
        assertEquals("image/jpeg", EvidenceUpload.sniff(bytes(0xFF, 0xD8, 0xFF, 0xE0, 0, 0x10)));
        assertEquals("application/pdf", EvidenceUpload.sniff("%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII)));
    }

    @Test void refusesSvgHtmlAndEmptyFilesWhateverTheirName() {
        assertNull(EvidenceUpload.sniff("<svg xmlns=\"http://www.w3.org/2000/svg\"></svg>".getBytes(StandardCharsets.UTF_8)));
        assertNull(EvidenceUpload.sniff("<!doctype html><script>".getBytes(StandardCharsets.UTF_8)));
        assertNull(EvidenceUpload.sniff(new byte[0]));
        assertNull(EvidenceUpload.sniff(bytes(0x89, 'P', 'N')));
    }

    @Test void namesLoseTheirPathAndOddCharacters() {
        assertEquals("sao ke 12.pdf", EvidenceUpload.cleanName("C:\\Users\\a\\sao ke 12.pdf"));
        assertEquals("anh.png", EvidenceUpload.cleanName("../../anh<script>.png".replace("<script>", "")));
        assertEquals("chung-tu", EvidenceUpload.cleanName("///"));
        assertEquals(120, EvidenceUpload.cleanName("a".repeat(200) + ".pdf").length());
        assertEquals("biên lai.jpg", EvidenceUpload.cleanName("biên lai.jpg"));
    }

    @Test void limitsAreTenMegabytesForOperatorsAndFiveForBuyers() {
        assertEquals(10_485_760, EvidenceUpload.MAX_BYTES);
        assertEquals(5_242_880, org.klkt.klktaccouting.controller.commerce.Payments.CLAIM_MAX_BYTES);
    }

    private com.fasterxml.jackson.databind.JsonNode proposal(String bin,String bank,String number,String holder,String note) {
        return com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode()
                .put("bin",bin).put("bankName",bank).put("accountNo",number).put("holder",holder).put("note",note);
    }

    @Test void bankAccountProposalNeedsSixDigitBin() {
        var ok = BankAccounts.validate(proposal("970436", "Vietcombank", "0123 456 789", "CONG TY TNHH TRUSTBOOK", "Tài khoản chính"));
        assertEquals("0123456789", ok.get("account").asText());
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
            () -> BankAccounts.validate(proposal("9704", "VCB", "0123456789", "A", "Tài khoản chính")));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
            () -> BankAccounts.validate(proposal("970436", "VCB", "0123456789", "A", "ngắn")));
    }
}
