package org.klkt.klktaccouting.controller.commerce;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.web.security.OpsAccess;
import org.klkt.klktaccouting.service.commerce.PaymentService;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/commerce/files")
public class PaymentFiles {
    private final PaymentService service;
    private final OpsAccess ops;
    private final ObjectMapper mapper;

    @GetMapping("/{id}")
    public ResponseEntity<byte[]> download(@RequestAttribute("user") Map<String, Object> user, @PathVariable UUID id,
                                           @RequestParam(defaultValue = "0") int view) throws Exception {
        String uid = OpsAccess.uid(user);
        var f = service.download(mapper.createObjectNode().put("id",id.toString())
                .put("uid",uid).put("verified",ops.verified(uid)));
        String name = URLEncoder.encode(f.required("name").asText(), StandardCharsets.UTF_8).replace("+", "%20");
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(f.required("content_type").asText()))
            .header(HttpHeaders.CONTENT_DISPOSITION, (view == 1 ? "inline" : "attachment") + "; filename*=UTF-8''" + name)
            .header("X-Content-Type-Options", "nosniff")
            .header("Content-Security-Policy", "default-src 'none'; img-src 'self'; object-src 'self'; sandbox")
            .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
            .body(f.required("content").binaryValue());
    }
}
