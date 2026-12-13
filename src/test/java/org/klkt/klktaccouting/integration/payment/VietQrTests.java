package org.klkt.klktaccouting.integration.payment;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;

import static org.junit.jupiter.api.Assertions.*;

class VietQrTests {
    @Test void crcMatchesCcittFalseCheckValue() {
        assertEquals("29B1", VietQr.crc("123456789"));
    }

    @Test void payloadFieldsHaveTwoDigitLengths() {
        String p = VietQr.payload("970436", "0123456789", 2_844_300, "TB123456");
        assertTrue(p.startsWith("000201010212"));
        // Walk the top level: id(2) + length(2) + value, ending with the CRC field.
        int i = 0;
        var ids = new StringBuilder();
        while (i < p.length()) {
            String id = p.substring(i, i + 2);
            int len = Integer.parseInt(p.substring(i + 2, i + 4));
            ids.append(id).append(' ');
            if (id.equals("38")) assertEquals("0010A00000072701240006970436011001234567890208QRIBFTTA", p.substring(i + 4, i + 4 + len));
            if (id.equals("54")) assertEquals("2844300", p.substring(i + 4, i + 4 + len));
            if (id.equals("62")) assertEquals("0808TB123456", p.substring(i + 4, i + 4 + len));
            i += 4 + len;
        }
        assertEquals("00 01 38 53 54 58 62 63 ", ids.toString());
        assertEquals(VietQr.crc(p.substring(0, p.length() - 4)), p.substring(p.length() - 4));
    }

    @Test void memoKeepsUpperCaseLettersAndDigits() {
        assertEquals("TB123456", VietQr.memo(" tb-123 456 "));
    }

    @Test void rejectsBadBankData() {
        assertThrows(IllegalArgumentException.class, () -> VietQr.payload("97043", "0123456789", 1, "TB1"));
        assertThrows(IllegalArgumentException.class, () -> VietQr.payload("970436", "01 23", 1, "TB1"));
        assertThrows(IllegalArgumentException.class, () -> VietQr.payload("970436", "0123456789", 0, "TB1"));
    }

    @Test void imageScansBackToThePayload() throws Exception {
        String p = VietQr.payload("970436", "0123456789", 300_000, "TB123456");
        var image = ImageIO.read(new ByteArrayInputStream(VietQr.png(p, 440)));
        int w = image.getWidth(), h = image.getHeight();
        int[] pixels = image.getRGB(0, 0, w, h, null, 0, w);
        var bitmap = new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(w, h, pixels)));
        assertEquals(p, new QRCodeReader().decode(bitmap).getText());
    }
}
