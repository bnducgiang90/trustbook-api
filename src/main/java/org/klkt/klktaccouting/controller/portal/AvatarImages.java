package org.klkt.klktaccouting.controller.portal;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.Set;

/**
 * Spec R8.3: a profile picture is decoded for real with ImageIO, whatever the file name says, then cropped to the
 * centre square and stored as a 256x256 PNG. The browser converts WebP to PNG first, since the JDK reads PNG and JPEG.
 */
public final class AvatarImages {
    public static final int SIDE = 256;
    public static final int MAX_BYTES = 2 * 1024 * 1024;
    static final long MAX_PIXELS = 40_000_000L;
    private static final Set<String> FORMATS = Set.of("png", "jpeg", "jpg");
    private AvatarImages() {}

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    public static byte[] normalize(byte[] input) {
        if (input == null || input.length == 0) throw bad("Chọn một ảnh.");
        if (input.length > MAX_BYTES) throw bad("Ảnh tối đa 2 MB.");
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(input))) {
            var readers = in == null ? null : ImageIO.getImageReaders(in);
            if (readers == null || !readers.hasNext()) throw bad("Tệp không phải ảnh PNG, JPG hoặc WebP.");
            ImageReader reader = readers.next();
            try {
                if (!FORMATS.contains(reader.getFormatName().toLowerCase(Locale.ROOT))) throw bad("Tệp không phải ảnh PNG, JPG hoặc WebP.");
                reader.setInput(in, true, true);
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if (width < 32 || height < 32) throw bad("Ảnh quá nhỏ. Chọn ảnh từ 32x32 điểm ảnh trở lên.");
                // The size is read from the header, before any pixel is decoded.
                if ((long) width * height > MAX_PIXELS) throw bad("Ảnh có kích thước quá lớn.");
                int side = Math.min(width, height);
                ImageReadParam param = reader.getDefaultReadParam();
                param.setSourceRegion(new Rectangle((width - side) / 2, (height - side) / 2, side, side));
                int step = Math.max(1, side / (SIDE * 4));
                param.setSourceSubsampling(step, step, 0, 0);
                BufferedImage source = reader.read(0, param);
                BufferedImage out = new BufferedImage(SIDE, SIDE, BufferedImage.TYPE_INT_ARGB);
                Graphics2D g = out.createGraphics();
                try {
                    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                    g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
                    g.drawImage(source, 0, 0, SIDE, SIDE, null);
                } finally {
                    g.dispose();
                }
                var bytes = new ByteArrayOutputStream();
                ImageIO.write(out, "png", bytes);
                return bytes.toByteArray();
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof ResponseStatusException known) throw known;
            throw bad("Không đọc được ảnh. Chọn ảnh PNG, JPG hoặc WebP khác.");
        }
    }
}
