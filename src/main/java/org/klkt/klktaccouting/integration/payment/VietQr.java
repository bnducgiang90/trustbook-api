package org.klkt.klktaccouting.integration.payment;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;

/**
 * VietQR transfer codes (spec R2.4, R2.5): EMVCo merchant-presented payload of NAPAS 247, drawn on the server
 * so the amount and order code never reach a third party.
 */
public final class VietQr {
    private VietQr() {}

    static String field(String id, String value) {
        if (value.length() > 99) throw new IllegalArgumentException("QR field too long: " + id);
        return id + String.format(Locale.ROOT, "%02d", value.length()) + value;
    }

    /** CRC-16/CCITT-FALSE: polynomial 0x1021, initial value 0xFFFF, no reflection, no final xor. */
    static String crc(String data) {
        int crc = 0xFFFF;
        for (byte b : data.getBytes(StandardCharsets.UTF_8)) {
            crc ^= (b & 0xFF) << 8;
            for (int i = 0; i < 8; i++) crc = (crc & 0x8000) != 0 ? (crc << 1) ^ 0x1021 : crc << 1;
            crc &= 0xFFFF;
        }
        return String.format(Locale.ROOT, "%04X", crc);
    }

    /** Memo keeps upper-case letters and digits only, the form every Vietnamese banking app accepts. */
    static String memo(String value) {
        String clean = value == null ? "" : value.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        return clean.length() > 25 ? clean.substring(0, 25) : clean;
    }

    public static String payload(String bin, String account, long amount, String memo) {
        if (bin == null || !bin.matches("[0-9]{6}")) throw new IllegalArgumentException("BIN must have 6 digits");
        if (account == null || !account.matches("[0-9A-Za-z]{4,19}")) throw new IllegalArgumentException("Invalid account number");
        if (amount <= 0 || amount > 9_999_999_999_999L) throw new IllegalArgumentException("Invalid amount");
        String beneficiary = field("00", bin) + field("01", account);
        String merchant = field("00", "A000000727") + field("01", beneficiary) + field("02", "QRIBFTTA");
        String body = field("00", "01") + field("01", "12") + field("38", merchant) + field("53", "704")
            + field("54", Long.toString(amount)) + field("58", "VN") + field("62", field("08", memo(memo))) + "6304";
        return body + crc(body);
    }

    public static byte[] png(String payload, int size) {
        try {
            var matrix = new QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, size, size,
                // The payload is ASCII; a character set hint would add an ECI segment some banking apps read badly.
                Map.of(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M, EncodeHintType.MARGIN, 2));
            var image = new BufferedImage(matrix.getWidth(), matrix.getHeight(), BufferedImage.TYPE_BYTE_BINARY);
            for (int y = 0; y < matrix.getHeight(); y++)
                for (int x = 0; x < matrix.getWidth(); x++)
                    image.setRGB(x, y, matrix.get(x, y) ? 0xFF000000 : 0xFFFFFFFF);
            var out = new ByteArrayOutputStream();
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (WriterException | IOException e) {
            throw new IllegalStateException("QR image failed", e);
        }
    }
}
