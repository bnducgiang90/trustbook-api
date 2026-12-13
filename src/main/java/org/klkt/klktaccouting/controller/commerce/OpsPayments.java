package org.klkt.klktaccouting.controller.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.web.security.OpsAccess;
import org.klkt.klktaccouting.service.commerce.CashDeskService;
import org.klkt.klktaccouting.web.multipart.EvidenceUpload;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

@RestController
@RequestMapping("/api/commerce/ops/payments")
@RequiredArgsConstructor
public class OpsPayments {
    private final OpsAccess ops;
    private final CashDeskService service;
    private final ObjectMapper json;

    private ObjectNode operator(Map<String,Object> user) {
        return json.createObjectNode().put("uid",ops.require(user,"ops"));
    }

    @GetMapping
    public JsonNode queues(@RequestAttribute("user") Map<String,Object> user,
                           @RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to) throws SQLException {
        return service.queues(operator(user).put("from",Objects.toString(from,null)).put("to",Objects.toString(to,null)));
    }

    @GetMapping("/orders")
    public JsonNode order(@RequestAttribute("user") Map<String,Object> user,@RequestParam String code) throws SQLException {
        return service.order(operator(user).put("code",code));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public JsonNode record(@RequestAttribute("user") Map<String, Object> user,
                         @RequestParam String orderCode, @RequestParam UUID bankAccountId, @RequestParam String reference,
                         @RequestParam long amount, @RequestParam String paidAt, @RequestParam String memo,
                         @RequestParam(required = false) UUID claimId, @RequestParam(required = false) String memoOverride,
                         @RequestParam(required = false) String note, @RequestParam(required = false) String action,
                         @RequestParam(defaultValue = "false") boolean confirmDuplicateFile,
                         @RequestPart(name = "files", required = false) List<MultipartFile> files) throws SQLException {
        var scope=operator(user);
        var input=json.createObjectNode().put("code",orderCode).put("account",bankAccountId.toString())
                .put("reference",reference).put("amount",java.math.BigDecimal.valueOf(amount))
                .put("paidAt",PaymentInput.paidAt(paidAt).toString()).put("memo",memo).put("claim",Objects.toString(claimId,null))
                .put("override",memoOverride).put("note",note).put("action",action).put("confirmed",confirmDuplicateFile);
        var upload=input.putArray("files");
        if (files!=null) for (var file:files) {
            if (file==null || file.isEmpty()) continue;
            if (upload.size()>=5) throw new org.klkt.klktaccouting.exception.CommerceProblem(
                    org.klkt.klktaccouting.exception.CommerceProblem.Reason.INVALID,"Tối đa 5 file chứng từ.");
            upload.add(EvidenceUpload.prepare(file,scope.get("uid").asText(),"operator",null,EvidenceUpload.MAX_BYTES));
        }
        return service.record(scope,input);
    }

    @PostMapping("/{entryId}/decide")
    public JsonNode decide(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID entryId,
                           @RequestBody JsonNode input) throws SQLException {
        String uid=ops.require(user,"ops_approver");
        return service.decide(json.createObjectNode().put("uid",uid).put("id",entryId.toString()),input);
    }

    @PostMapping("/claims/{claimId}/reject")
    public JsonNode reject(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID claimId,
                           @RequestBody JsonNode input) throws SQLException {
        return service.reject(operator(user).put("id",claimId.toString()),input);
    }

    @PostMapping("/refunds/{id}/done")
    public JsonNode refunded(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id,
                             @RequestBody JsonNode input) throws SQLException {
        String uid=ops.require(user,"ops_approver");
        return service.refunded(json.createObjectNode().put("uid",uid).put("id",id.toString()),input);
    }

    private static String time(JsonNode value) {
        return DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy").withZone(ZoneId.of("Asia/Ho_Chi_Minh"))
                .format(Instant.parse(value.asText()));
    }

    public static String csv(String value) {
        String v = value == null ? "" : value.toString();
        return v.matches(".*[\",\\n\\r].*") || v.startsWith("=") || v.startsWith("+") || v.startsWith("-") || v.startsWith("@")
            ? "\"" + (v.startsWith("=") || v.startsWith("+") || v.startsWith("-") || v.startsWith("@") ? "'" : "") + v.replace("\"", "\"\"") + "\"" : v;
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> export(@RequestAttribute("user") Map<String, Object> user,
                                         @RequestParam LocalDate from, @RequestParam LocalDate to) throws SQLException {
        String uid=ops.require(user,"ops","finance");
        var rows=service.export(json.createObjectNode().put("uid",uid).put("from",from.toString()).put("to",to.toString()));
        var out = new StringBuilder("﻿Thời điểm tiền về,Tài khoản nhận,Mã giao dịch,Số tiền,Mã đơn,Người ghi nhận,Người duyệt,Thời điểm duyệt,Trạng thái\r\n");
        for (var r : rows) {
            out.append(String.join(",", csv(time(r.get("paid_at"))), csv(r.path("bank_name").asText("") + " " + r.path("account_no").asText("")), csv(r.path("reference").asText("")),
                csv(r.path("amount").asText("")), csv(r.path("transfer_code").asText("")), csv(r.path("proposed_name").asText("")), csv(r.path("decided_name").asText("")),
                csv(!r.hasNonNull("decided_at") ? "" : time(r.get("decided_at"))), csv("approved".equals(r.path("state").asText("")) ? "Đã duyệt" : "Đã trả lại"))).append("\r\n");
        }
        return ResponseEntity.ok()
            .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"thanh-toan-" + from + "-" + to + ".csv\"")
            .body(out.toString().getBytes(StandardCharsets.UTF_8));
    }

}
