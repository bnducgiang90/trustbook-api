package org.klkt.klktaccouting.commerce;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/**
 * Payment evidence files (spec R8.1, N1): receipts uploaded by buyers and bank statements uploaded by operators.
 * The type is read from the first bytes, never from the file name or the browser's content type.
 * Files are served only to operators and to owners or billing managers of the file's workspace.
 */
@RestController
@RequestMapping("/api/commerce/files")
public class PaymentFiles {
    public static final int MAX_BYTES = 10 * 1024 * 1024;
    private final JdbcTemplate db;
    private final OpsAccess ops;
    private final ObjectMapper json;

    public PaymentFiles(DataSource source, OpsAccess ops, ObjectMapper json) {
        db = new JdbcTemplate(source);
        this.ops = ops;
        this.json = json;
    }

    /** image/png, image/jpeg or application/pdf from the magic bytes, otherwise null. */
    static String sniff(byte[] data) {
        if (data == null || data.length < 5) return null;
        if (data.length >= 8 && (data[0] & 0xFF) == 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G'
            && data[4] == 0x0D && data[5] == 0x0A && data[6] == 0x1A && data[7] == 0x0A) return "image/png";
        if ((data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8 && (data[2] & 0xFF) == 0xFF) return "image/jpeg";
        if (data[0] == '%' && data[1] == 'P' && data[2] == 'D' && data[3] == 'F' && data[4] == '-') return "application/pdf";
        return null;
    }

    /** Keeps letters, digits, dot, dash, underscore and spaces of the original name, without any path. */
    static String cleanName(String original) {
        String name = original == null ? "" : original;
        name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
        name = name.replaceAll("[^\\p{L}\\p{N}._\\- ]", "").strip();
        if (name.length() > 120) name = name.substring(name.length() - 120);
        return name.isEmpty() ? "chung-tu" : name;
    }

    static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Checks the bytes and stores the file. Call inside the business transaction. */
    public static UUID store(JdbcTemplate db, MultipartFile file, String uid, String kind, UUID workspace, int maxBytes) {
        if (file == null || file.isEmpty()) throw CommerceService.bad("File chứng từ trống.");
        if (file.getSize() > maxBytes) throw CommerceService.bad("File chứng từ tối đa " + (maxBytes / 1024 / 1024) + " MB.");
        byte[] data;
        try {
            data = file.getBytes();
        } catch (IOException e) {
            throw CommerceService.bad("Không đọc được file chứng từ.");
        }
        String type = sniff(data);
        if (type == null) throw CommerceService.bad("Chỉ nhận ảnh JPG, PNG hoặc file PDF.");
        UUID id = UUID.randomUUID();
        db.update("""
            insert into commerce.payment_file(id,sha256,name,content_type,size,content,uploaded_by,uploader_kind,workspace)
            values(?,?,?,?,?,?,?,?,?)
            """, id, sha256(data), cleanName(file.getOriginalFilename()), type, data.length, data, uid, kind, workspace);
        return id;
    }

    @GetMapping("/{id}")
    public ResponseEntity<byte[]> download(@RequestAttribute("user") Map<String, Object> user, @PathVariable UUID id,
                                           @RequestParam(defaultValue = "0") int view) {
        String uid = OpsAccess.uid(user);
        var rows = db.queryForList("select name,content_type,content,workspace,uploader_kind from commerce.payment_file where id=?", id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var f = rows.get(0);
        // Spec P4: staff with a valid pass of the staff area; a staff member without one is treated as a customer.
        boolean operator = !db.queryForList("select 1 from commerce.staff where user_id=?", uid).isEmpty() && ops.verified(uid);
        if (!operator) {
            // Buyers see only their own receipts, in a workspace they own or pay for. Bank statements uploaded by
            // operations may show other customers' transfers and stay internal. Anything else looks missing.
            if (!"customer".equals(f.get("uploader_kind")) || f.get("workspace") == null || db.queryForList("""
                select 1 from commerce.membership where workspace=? and user_id=? and role in ('owner','billing')
                """, f.get("workspace"), uid).isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        } else {
            try {
                ops.log(uid, "file.view", id.toString(), json.writeValueAsString(Map.of("name", f.get("name"))));
            } catch (JsonProcessingException e) {
                throw new IllegalStateException(e);
            }
        }
        String name = URLEncoder.encode(String.valueOf(f.get("name")), StandardCharsets.UTF_8).replace("+", "%20");
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(String.valueOf(f.get("content_type"))))
            .header(HttpHeaders.CONTENT_DISPOSITION, (view == 1 ? "inline" : "attachment") + "; filename*=UTF-8''" + name)
            .header("X-Content-Type-Options", "nosniff")
            .header("Content-Security-Policy", "default-src 'none'; img-src 'self'; object-src 'self'; sandbox")
            .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
            .body((byte[]) f.get("content"));
    }
}
