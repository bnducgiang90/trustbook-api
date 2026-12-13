package org.klkt.klktaccouting.portal;

import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.controller.portal.AvatarImages;
import org.klkt.klktaccouting.core.text.AccountRules;
import org.klkt.klktaccouting.core.text.MembershipText;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/** Spec P7, P8: rules of the profile screen and of access changes that need no database. */
class AccountRulesTests {
    private static byte[] image(int width, int height, String format) throws Exception {
        var picture = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = picture.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, width, height);
        g.setColor(new Color(0x1B2E6E));
        g.fillRect(width / 2 - 10, height / 2 - 10, 20, 20);
        g.dispose();
        var out = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(picture, format, out));
        return out.toByteArray();
    }

    @Test void avatarIsCroppedToASquarePng() throws Exception {
        for (String format : new String[]{"png", "jpg"}) {
            byte[] stored = AvatarImages.normalize(image(600, 300, format));
            var back = ImageIO.read(new ByteArrayInputStream(stored));
            assertEquals(AvatarImages.SIDE, back.getWidth(), format);
            assertEquals(AvatarImages.SIDE, back.getHeight(), format);
            // The PNG signature, whatever came in.
            assertEquals((byte) 0x89, stored[0]);
            assertEquals('P', stored[1]);
            // The centre square kept the mark in the middle.
            assertNotEquals(Color.WHITE.getRGB(), back.getRGB(128, 128) | 0xFF000000, format);
        }
    }

    @Test void textNamedPngIsRefused() {
        byte[] text = "this is not a picture, only text saved as avatar.png".getBytes(StandardCharsets.UTF_8);
        var refused = assertThrows(ResponseStatusException.class, () -> AvatarImages.normalize(text));
        assertEquals(400, refused.getStatusCode().value());
        assertThrows(ResponseStatusException.class, () -> AvatarImages.normalize(new byte[0]));
        assertThrows(ResponseStatusException.class, () -> AvatarImages.normalize(new byte[AvatarImages.MAX_BYTES + 1]));
    }

    @Test void tinyPictureIsRefused() throws Exception {
        byte[] tiny = image(10, 10, "png");
        assertThrows(ResponseStatusException.class, () -> AvatarImages.normalize(tiny));
    }

    @Test void profileFieldsAreChecked() {
        assertEquals("Nguyễn Văn A", AccountRules.text("  Nguyễn   Văn A ", 2, 100, "Họ tên"));
        assertThrows(IllegalArgumentException.class, () -> AccountRules.text("A", 2, 100, "Họ tên"));
        assertEquals("", AccountRules.text(null, 0, 100, "Chức danh"));
        assertThrows(IllegalArgumentException.class, () -> AccountRules.text("x".repeat(101), 0, 100, "Chức danh"));
        assertNull(AccountRules.phone(" "));
        assertEquals("0900000000", AccountRules.phone("0900 000.000"));
        assertThrows(IllegalArgumentException.class, () -> AccountRules.phone("+84900000000"));
    }

    @Test void newPasswordRules() {
        assertThrows(IllegalArgumentException.class, () -> AccountRules.checkPassword("short", "old", "a@b.vn", "a"));
        assertThrows(IllegalArgumentException.class, () -> AccountRules.checkPassword("ketoan@donvi.vn", "old", "ketoan@donvi.vn", "kt"));
        assertThrows(IllegalArgumentException.class, () -> AccountRules.checkPassword("ketoan.truong1", "old", "a@b.vn", "ketoan.truong1"));
        assertThrows(IllegalArgumentException.class, () -> AccountRules.checkPassword("same-password-12", "same-password-12", "a@b.vn", "a"));
        assertThrows(IllegalArgumentException.class, () -> AccountRules.checkPassword("é".repeat(40), "old", "a@b.vn", "a"));
        assertDoesNotThrow(() -> AccountRules.checkPassword("Mat khau moi 2026", "old", "a@b.vn", "a"));
    }

    @Test void accessChangeTextAndMaskedMailbox() {
        assertEquals("Đổi từ quản trị đơn vị sang kế toán", MembershipText.change("change", "manager", "accountant"));
        assertEquals("Thu hồi quyền kế toán", MembershipText.change("revoke", "accountant", null));
        assertEquals("Được chuyển quyền quản trị đơn vị", MembershipText.change("transfer", "accountant", "manager"));
        assertEquals("k***@donvi.vn", MembershipText.mask("ketoan@donvi.vn"));
    }
}
