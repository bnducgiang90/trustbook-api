package org.klkt.klktaccouting.web.multipart;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import java.security.*;
import java.io.IOException;

public final class EvidenceUpload {
    private EvidenceUpload() {}
    public static final int MAX_BYTES = 10 * 1024 * 1024;
    /** image/png, image/jpeg or application/pdf from the magic bytes, otherwise null. */
    public static String sniff(byte[] data) {
        if (data == null || data.length < 5) return null;
        if (data.length >= 8 && (data[0] & 0xFF) == 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G'
            && data[4] == 0x0D && data[5] == 0x0A && data[6] == 0x1A && data[7] == 0x0A) return "image/png";
        if ((data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8 && (data[2] & 0xFF) == 0xFF) return "image/jpeg";
        if (data[0] == '%' && data[1] == 'P' && data[2] == 'D' && data[3] == 'F' && data[4] == '-') return "application/pdf";
        return null;
    }

    /** Keeps letters, digits, dot, dash, underscore and spaces of the original name, without any path. */
    public static String cleanName(String original) {
        String name = original == null ? "" : original;
        name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
        name = name.replaceAll("[^\\p{L}\\p{N}._\\- ]", "").strip();
        if (name.length() > 120) name = name.substring(name.length() - 120);
        return name.isEmpty() ? "chung-tu" : name;
    }

    public static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Read multipart bytes once and prepare the database payload. */
    public static JsonNode prepare(MultipartFile file, String uid, String kind, UUID workspace, int maxBytes) {
        if (file == null || file.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File chứng từ trống.");
        if (file.getSize() > maxBytes) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File chứng từ tối đa " + (maxBytes / 1024 / 1024) + " MB.");
        byte[] data;
        try {
            data = file.getBytes();
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Không đọc được file chứng từ.");
        }
        String type = sniff(data);
        if (type == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Chỉ nhận ảnh JPG, PNG hoặc file PDF.");
        UUID id = UUID.randomUUID();
        var payload = JsonNodeFactory.instance.objectNode().put("id",id.toString())
                .put("sha256",sha256(data)).put("name",cleanName(file.getOriginalFilename()))
                .put("type",type).put("size",data.length).put("data",data)
                .put("uid",uid).put("kind",kind);
        if (workspace != null) payload.put("wid",workspace.toString());
        return payload;
    }
}
