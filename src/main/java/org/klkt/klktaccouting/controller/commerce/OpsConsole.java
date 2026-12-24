package org.klkt.klktaccouting.controller.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.web.security.OpsAccess;
import org.klkt.klktaccouting.service.commerce.ConsoleService;
import org.klkt.klktaccouting.web.multipart.EvidenceUpload;
import org.klkt.klktaccouting.exception.CommerceProblem;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.sql.SQLException;
import java.util.*;

@RestController
@RequestMapping("/api/commerce/ops")
@RequiredArgsConstructor
public class OpsConsole {
    private static final String[] ANY={"admin","ops","sales","legal","finance"};
    private final OpsAccess ops;
    private final ObjectMapper json;
    private final ConsoleService service;

    @GetMapping("/overview")
    public JsonNode overview(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        String uid=ops.require(user,ANY);
        var scope=json.createObjectNode().put("uid",uid).put("actor",uid);
        return service.overview(scope);
    }

    @GetMapping("/receipts")
    public JsonNode receipts(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        String uid=ops.require(user,"ops");
        var scope=json.createObjectNode().put("uid",uid).put("actor",uid);
        return service.receipts(scope);
    }

    @PostMapping("/receipts/propose")
    public JsonNode propose(@RequestAttribute("user") Map<String,Object> user,@RequestBody JsonNode input) throws SQLException {
        String uid=ops.require(user,"ops");
        var scope=json.createObjectNode().put("uid",uid).put("actor",uid);
        return service.propose(scope,input);
    }

    @PostMapping("/receipts/cases/{id}")
    public JsonNode decideReceipt(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id,@RequestBody JsonNode input) throws SQLException {
        String uid=ops.require(user,"ops_approver");
        var scope=json.createObjectNode().put("uid",uid).put("actor",uid);
        scope.put("id",id.toString());
        return service.decideReceipt(scope,input);
    }

    @GetMapping("/activations")
    public JsonNode activations(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        String uid=ops.require(user,"ops");
        var scope=json.createObjectNode().put("uid",uid).put("actor",uid);
        return service.activations(scope);
    }

    @PostMapping("/activations/{id}/retry")
    public JsonNode retry(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id) throws SQLException {
        String uid=ops.require(user,"ops");
        var scope=json.createObjectNode().put("uid",uid).put("actor",uid);
        scope.put("id",id.toString());
        return service.retry(scope);
    }

    @PostMapping("/activations/{id}/refund")
    public JsonNode proposeRefund(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id,@RequestBody JsonNode input) throws SQLException {
        String uid=ops.require(user,"ops");
        var scope=json.createObjectNode().put("uid",uid).put("actor",uid);
        scope.put("id",id.toString());
        return service.proposeRefund(scope,input);
    }

    @PostMapping("/activations/{id}/refund/decide")
    public JsonNode decideRefund(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id,@RequestBody JsonNode input) throws SQLException {
        String uid=ops.require(user,"ops_approver");
        var scope=json.createObjectNode().put("uid",uid).put("actor",uid);
        scope.put("id",id.toString());
        return service.decideRefund(scope,input);
    }

    @GetMapping("/invoices")
    public JsonNode invoices(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        String uid=ops.require(user,"finance","ops");
        var scope=json.createObjectNode().put("uid",uid).put("actor",uid);
        return service.invoices(scope);
    }

    @PostMapping(value="/invoices/{id}/issue",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public JsonNode issueInvoice(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id,
                               @RequestParam String series,@RequestParam String number,@RequestParam String issuedOn,
                               @RequestParam String lookupUrl,@RequestParam(required=false) String lookupCode,
                               @RequestPart(name="file",required=false) MultipartFile file) throws SQLException {
        String uid=ops.require(user,"finance","ops");
        var scope=json.createObjectNode().put("uid",uid).put("actor",uid);
        scope.put("id",id.toString());
        var input=json.createObjectNode().put("series",series).put("number",number).put("issuedOn",issuedOn)
                .put("lookupUrl",lookupUrl).put("lookupCode",lookupCode);
        if (file!=null && !file.isEmpty()) {
            if (file.getSize()>5*1024*1024) throw new CommerceProblem(CommerceProblem.Reason.INVALID,"File PDF tối đa 5 MB.");
            byte[] bytes;
            try { bytes=file.getBytes(); }
            catch (java.io.IOException error) { throw new CommerceProblem(CommerceProblem.Reason.INVALID,"Không đọc được file PDF."); }
            if (!"application/pdf".equals(EvidenceUpload.sniff(bytes))) throw new CommerceProblem(CommerceProblem.Reason.INVALID,"Chỉ nhận file PDF của hóa đơn.");
            input.put("content",bytes).put("name",EvidenceUpload.cleanName(file.getOriginalFilename()))
                    .put("size",bytes.length).put("hash",EvidenceUpload.sha256(bytes));
        }
        return service.issueInvoice(scope,input);
    }

    @PostMapping("/invoices/{id}/requeue")
    public JsonNode requeue(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id) throws SQLException {
        String uid=ops.require(user,"finance","ops");
        var scope=json.createObjectNode().put("uid",uid).put("actor",uid);
        scope.put("id",id.toString());
        return service.requeue(scope);
    }

    @GetMapping("/requests")
    public JsonNode requests(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        String uid=ops.require(user,"ops","sales","legal");
        var scope=json.createObjectNode().put("uid",uid).put("actor",uid);
        return service.requests(scope);
    }

    @PostMapping("/requests/{id}")
    public JsonNode step(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id,@RequestBody JsonNode input) throws SQLException {
        String uid=ops.require(user,"ops","sales","legal");
        var scope=json.createObjectNode().put("uid",uid).put("actor",uid);
        scope.put("id",id.toString());
        return service.step(scope,input);
    }

    @PostMapping("/requests/{id}/recover")
    public JsonNode recover(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id,@RequestBody JsonNode input) throws SQLException {
        String uid=ops.require(user,"legal");
        var scope=json.createObjectNode().put("uid",uid).put("actor",uid);
        scope.put("id",id.toString());
        return service.recover(scope,input);
    }

    @PostMapping("/requests/{id}/handover")
    public JsonNode handover(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id,@RequestBody JsonNode input) throws SQLException {
        String uid=ops.require(user,"legal");
        var scope=json.createObjectNode().put("uid",uid).put("actor",uid);
        scope.put("id",id.toString());
        scope.put("operator",ops.lookup(uid).path("name").asText(uid));
        return service.handover(scope,input);
    }

    @GetMapping("/book-reviews")
    public JsonNode bookReviews(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        String uid=ops.require(user,"legal");
        var scope=json.createObjectNode().put("uid",uid).put("actor",uid);
        return service.bookReviews(scope);
    }

    @GetMapping("/book-reviews/check-later")
    public JsonNode checkLater(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        String uid=ops.require(user,"legal");
        var scope=json.createObjectNode().put("uid",uid).put("actor",uid);
        return service.checkLater(scope);
    }

    @PostMapping("/book-reviews/{id}/checked")
    public JsonNode checked(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id,@RequestBody JsonNode input) throws SQLException {
        String uid=ops.require(user,"legal");
        var scope=json.createObjectNode().put("uid",uid).put("actor",uid);
        scope.put("id",id.toString());
        return service.checked(scope,input);
    }

    @GetMapping("/book-reviews/reasons")
    public JsonNode declineReasons(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        String uid=ops.require(user,"legal");
        var scope=json.createObjectNode().put("uid",uid).put("actor",uid);
        return service.declineReasons(scope);
    }

    @PostMapping("/book-reviews/{id}")
    public JsonNode decideBook(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id,@RequestBody JsonNode input) throws SQLException {
        String uid=ops.require(user,"legal");
        var scope=json.createObjectNode().put("uid",uid).put("actor",uid);
        scope.put("id",id.toString());
        return service.decideBook(scope,input);
    }

    @PostMapping("/book-reviews/{id}/take")
    public JsonNode takeBook(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id) throws SQLException {
        String uid=ops.require(user,"legal");
        var scope=json.createObjectNode().put("uid",uid).put("actor",uid);
        scope.put("id",id.toString());
        return service.takeBook(scope);
    }

    @PostMapping("/book-reviews/{id}/need-info")
    public JsonNode needInfo(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id,@RequestBody JsonNode input) throws SQLException {
        String uid=ops.require(user,"legal");
        var scope=json.createObjectNode().put("uid",uid).put("actor",uid);
        scope.put("id",id.toString());
        return service.needInfo(scope,input);
    }

    @GetMapping("/unit-admins")
    public JsonNode unitAdmins(@RequestAttribute("user") Map<String,Object> user,@RequestParam String mst) throws SQLException {
        String uid=ops.require(user,"legal");
        var scope=json.createObjectNode().put("uid",uid).put("actor",uid);
        scope.put("mst",mst);
        return service.unitAdmins(scope);
    }

    @PostMapping("/unit-admins")
    public JsonNode grantUnitAdmin(@RequestAttribute("user") Map<String,Object> user,@RequestBody JsonNode input) throws SQLException {
        String uid=ops.require(user,"legal");
        var scope=json.createObjectNode().put("uid",uid).put("actor",uid);
        return service.grantUnitAdmin(scope,input);
    }

    @GetMapping("/notices")
    public JsonNode notices(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        String uid=ops.require(user,ANY);
        var scope=json.createObjectNode().put("uid",uid).put("actor",uid);
        scope.set("roles",json.valueToTree(ops.lookup(uid).get("roles")));
        return service.notices(scope);
    }

    @PostMapping("/notices/read")
    public JsonNode readNotices(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        String uid=ops.require(user,ANY);
        var scope=json.createObjectNode().put("uid",uid).put("actor",uid);
        return service.readNotices(scope);
    }

    @GetMapping("/log")
    public JsonNode log(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        String uid=ops.require(user,ANY);
        var scope=json.createObjectNode().put("uid",uid).put("actor",uid);
        return service.log(scope);
    }
}
