package org.klkt.klktaccouting.controller.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.exception.VoucherRuleErrors;
import org.klkt.klktaccouting.service.portal.TransferService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.sql.SQLException;
import org.springframework.http.ResponseEntity;
import org.klkt.klktaccouting.service.portal.CatalogGuard;
import java.util.Map;

@RestController
@VoucherRuleErrors
@RequestMapping("/api/dm")
public class CatalogTransfer {
    private final TransferService transfer;

    public CatalogTransfer(TransferService transfer) {
        this.transfer = transfer;
    }

    private ObjectNode scope(Map<String,Object> user) {
        if (!(user.get("tax_code") instanceof String mst) || mst.isBlank() || user.get("uid") == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        var out = JsonNodeFactory.instance.objectNode().put("mst",mst).put("uid",user.get("uid").toString())
                .put("username",java.util.Objects.toString(user.get("username"),"import"));
        // Always sent, null when the session has no year: the import then checks against the default year.
        Object fy = user.get("financialYear");
        if (fy != null && fy.toString().matches("[1-9][0-9]{3}")) out.put("year", Integer.parseInt(fy.toString()));
        else out.putNull("year");
        return out;
    }

    @GetMapping("/{catalog}/columns")
    public JsonNode columns(@PathVariable String catalog) {
        return checked(transfer.columns(JsonNodeFactory.instance.objectNode().put("catalog",catalog)));
    }

    @GetMapping("/{catalog}/export")
    public JsonNode export(@RequestAttribute("user") Map<String,Object> user, @PathVariable String catalog) throws SQLException {
        return checked(transfer.export(scope(user).put("catalog",catalog)));
    }

    @PostMapping("/{catalog}/import")
    public ResponseEntity<JsonNode> save(@RequestAttribute("user") Map<String,Object> user, @PathVariable String catalog,
                                         @RequestBody JsonNode input) throws SQLException {
        var result = checked(transfer.save(scope(user).put("catalog",catalog),input));
        return ResponseEntity.status(result.required("issues").isEmpty() ? 200 : 422).body(result);
    }

    @GetMapping("/copy-sources")
    public JsonNode sources(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        return transfer.sources(scope(user));
    }

    @PostMapping("/copy")
    public JsonNode copy(@RequestAttribute("user") Map<String,Object> user, @RequestBody JsonNode input) throws SQLException {
        var context = scope(user).put("username",java.util.Objects.toString(user.get("username"),"copy"));
        return checked(transfer.copy(context,input));
    }

    @GetMapping("/accounts/template-new")
    public JsonNode template(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        return transfer.template(scope(user));
    }

    @PostMapping("/accounts/template-new")
    public JsonNode add(@RequestAttribute("user") Map<String,Object> user, @RequestBody JsonNode input) throws SQLException {
        return checked(transfer.add(scope(user),input));
    }

    private JsonNode checked(JsonNode result) {
        if (!result.has("error")) return result;
        throw switch (result.get("error").asText()) {
            case "unknown" -> new ResponseStatusException(HttpStatus.NOT_FOUND,"Danh mục này chưa hỗ trợ nhập, xuất.");
            case "chart" -> new ResponseStatusException(HttpStatus.FORBIDDEN,CatalogGuard.CHART_REFUSED);
            case "source" -> new ResponseStatusException(HttpStatus.FORBIDDEN,"Chỉ chép được từ đơn vị mà bạn là quản trị.");
            case "empty" -> new ResponseStatusException(HttpStatus.BAD_REQUEST,"Tệp chưa có dòng dữ liệu nào.");
            case "limit" -> new ResponseStatusException(HttpStatus.BAD_REQUEST,"Mỗi lần nhập tối đa 5000 dòng.");
            case "group" -> new ResponseStatusException(HttpStatus.BAD_REQUEST,"Chọn danh mục cần chép.");
            case "from" -> new ResponseStatusException(HttpStatus.BAD_REQUEST,"Chọn đơn vị nguồn khác đơn vị đang làm việc.");
            case "codes" -> new ResponseStatusException(HttpStatus.BAD_REQUEST,"Chọn tài khoản cần thêm.");
            case "maxCodes" -> new ResponseStatusException(HttpStatus.BAD_REQUEST,"Mỗi lần thêm tối đa 500 tài khoản.");
            default -> new ResponseStatusException(HttpStatus.BAD_REQUEST,"Chọn cách ghi.");
        };
    }
}
