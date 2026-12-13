package org.klkt.klktaccouting.controller.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.web.multipart.EvidenceUpload;
import org.klkt.klktaccouting.web.security.OpsAccess;
import org.klkt.klktaccouting.web.security.RateLimit;
import org.klkt.klktaccouting.integration.payment.VietQr;
import org.klkt.klktaccouting.service.commerce.PaymentService;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import jakarta.servlet.http.HttpServletRequest;
import java.sql.SQLException;
import java.util.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/commerce/workspaces/{wid}/orders/{id}")
public class Payments {
    public static final int CLAIM_MAX_BYTES = 5 * 1024 * 1024;
    private final ObjectMapper mapper;
    private final PaymentService service;

    private ObjectNode params(Map<String,Object> user, UUID wid, UUID id) {
        return mapper.createObjectNode().put("uid", OpsAccess.uid(user))
                .put("wid",wid.toString()).put("id",id.toString());
    }

    @GetMapping(value = "/qr.png", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> qr(@RequestAttribute("user") Map<String, Object> user, @PathVariable UUID wid, @PathVariable UUID id) throws SQLException {
        var o = service.qr(params(user,wid,id));
        try {
            String payload = VietQr.payload(o.required("bank_bin").asText(),
                    o.path("bank_account").asText("null").replaceAll("[^0-9A-Za-z]", ""),
                    o.required("left").longValue(), o.required("transfer_code").asText());
            return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "private, max-age=300").body(VietQr.png(payload,440));
        } catch (IllegalArgumentException error) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    @GetMapping("/print")
    public JsonNode print(@RequestAttribute("user") Map<String, Object> user, @PathVariable UUID wid, @PathVariable UUID id,
                        @RequestParam(defaultValue = "confirm") String kind) throws SQLException {
        return service.print(params(user,wid,id).put("kind",kind));
    }

    @PostMapping(value = "/claims", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public JsonNode claim(@RequestAttribute("user") Map<String, Object> user, @PathVariable UUID wid, @PathVariable UUID id,
                        @RequestParam long amount, @RequestParam String paidAt, @RequestParam(required = false) String bank,
                        @RequestPart(required = false) MultipartFile file, HttpServletRequest request) throws SQLException {
        var input = params(user,wid,id).put("amount",amount).put("bank",bank == null ? "" : bank.strip())
                .put("ip",RateLimit.ip(request)).put("agent",RateLimit.agent(request));
        // Preserve the order of business errors when both the form and order are invalid.
        try {
            input.put("paidAt",PaymentInput.paidAt(paidAt).toString());
            if (file != null && !file.isEmpty()) {
                input.set("file", EvidenceUpload.prepare(file, input.required("uid").asText(), "customer", wid, CLAIM_MAX_BYTES));
            }
        } catch (ResponseStatusException error) {
            input.put(input.has("paidAt") ? "fileError" : "timeError",error.getReason());
        }
        return service.claim(input);
    }
}
