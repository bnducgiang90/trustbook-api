package org.klkt.klktaccouting.controller.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.service.portal.MembershipService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.sql.SQLException;
import java.util.Map;

@RestController
@RequestMapping("/api/portal/access")
public class UnitAccessChanges {
    private final MembershipService access;

    public UnitAccessChanges(MembershipService access) {
        this.access = access;
    }

    private ObjectNode scope(Map<String,Object> user) {
        if (!(user.get("tax_code") instanceof String mst) || mst.isBlank() || user.get("uid") == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return JsonNodeFactory.instance.objectNode().put("mst",mst).put("uid",user.get("uid").toString());
    }

    static final String LAST_MANAGER = "Bạn là quản trị cuối cùng của đơn vị. Chuyển quyền quản trị cho người khác trước khi rời.";
    static final String OWNER_STAYS = "Bạn là chủ gói dịch vụ của đơn vị nên không rời được. Đổi chủ gói ở mục Gói dịch vụ trước.";
    static final String HOME_STAYS = "Đây là đơn vị gốc của tài khoản, không rời được.";

    private JsonNode checked(JsonNode result) {
        if (!result.has("error")) return result;
        throw switch (result.get("error").asText()) {
            case "manager" -> new ResponseStatusException(HttpStatus.FORBIDDEN,"Chỉ quản trị đơn vị làm được việc này.");
            case "unknown" -> new ResponseStatusException(HttpStatus.NOT_FOUND,"Không tìm thấy người dùng này.");
            case "absent" -> new ResponseStatusException(HttpStatus.NOT_FOUND,"Bạn không còn quyền trong đơn vị này.");
            case "self" -> new ResponseStatusException(HttpStatus.CONFLICT,"Chọn một thành viên khác để chuyển quyền quản trị.");
            case "role" -> new ResponseStatusException(HttpStatus.CONFLICT,"Chỉ chuyển quyền quản trị cho thành viên đang có quyền kế toán trong đơn vị.");
            case "email" -> new ResponseStatusException(HttpStatus.CONFLICT,"Tài khoản của bạn chưa có email để nhận mã. Cập nhật email với bộ phận hỗ trợ.");
            case "last" -> new ResponseStatusException(HttpStatus.CONFLICT,LAST_MANAGER);
            case "owner" -> new ResponseStatusException(HttpStatus.CONFLICT,OWNER_STAYS);
            case "home" -> new ResponseStatusException(HttpStatus.CONFLICT,HOME_STAYS);
            case "limit" -> new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"Bạn đã xin mã quá nhiều lần. Thử lại sau ít phút.");
            case "after" -> new ResponseStatusException(HttpStatus.BAD_REQUEST,"Chọn giữ quyền kế toán hoặc rời đơn vị.");
            case "code" -> new ResponseStatusException(HttpStatus.BAD_REQUEST,"Mã xác nhận gồm 6 chữ số.");
            case "wrong" -> new ResponseStatusException(HttpStatus.BAD_REQUEST,"Mã xác nhận không đúng.");
            default -> new ResponseStatusException(HttpStatus.BAD_REQUEST,"Mã đã hết hiệu lực hoặc không dùng cho người này. Xin mã mới.");
        };
    }

    @GetMapping("/history")
    public JsonNode history(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        return checked(access.history(scope(user)));
    }

    @PostMapping("/transfer/code")
    public JsonNode issue(@RequestAttribute("user") Map<String,Object> user, @RequestBody JsonNode input) throws SQLException {
        return checked(access.issue(scope(user),input));
    }

    @PostMapping("/transfer")
    public JsonNode transfer(@RequestAttribute("user") Map<String,Object> user, @RequestBody JsonNode input) throws SQLException {
        return checked(access.transfer(scope(user),input));
    }

    @PostMapping("/leave")
    public JsonNode leave(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        return checked(access.leave(scope(user)));
    }
}
