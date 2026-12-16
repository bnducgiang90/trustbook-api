package org.klkt.klktaccouting.controller.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.exception.VoucherRuleErrors;
import org.klkt.klktaccouting.service.portal.WorkspaceService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;

@VoucherRuleErrors
@RestController
@RequestMapping("/api/portal/work/{category}")
public class WorkspaceController {
    private final WorkspaceService service;
    private final ObjectMapper mapper;

    public WorkspaceController(WorkspaceService service, ObjectMapper mapper) {
        this.service = service;
        this.mapper = mapper;
    }

    @GetMapping
    public JsonNode list(@RequestAttribute("user") Map<String,Object> user,
                         @PathVariable String category) throws SQLException {
        return checked(service.list(scope(user,category)));
    }

    @PutMapping("/{id}")
    public JsonNode save(@RequestAttribute("user") Map<String,Object> user, @PathVariable String category,
                         @PathVariable UUID id, @RequestBody JsonNode item) throws SQLException {
        return checked(service.save(scope(user,category).put("id",id.toString()),item));
    }

    @DeleteMapping("/{id}")
    public void remove(@RequestAttribute("user") Map<String,Object> user, @PathVariable String category,
                       @PathVariable UUID id, @RequestParam int version) throws SQLException {
        checked(service.remove(scope(user,category).put("id",id.toString()).put("version",version)));
    }

    private ObjectNode scope(Map<String,Object> user, String category) {
        var scope = mapper.createObjectNode().put("category",category);
        scope.set("mst",mapper.valueToTree(user.get("tax_code")));
        scope.set("owner",mapper.valueToTree(user.get("uid")));
        return scope;
    }

    private JsonNode checked(JsonNode result) {
        if (!result.has("error")) return result;
        throw switch (result.get("error").asText()) {
            case "category" -> new ResponseStatusException(HttpStatus.NOT_FOUND);
            case "scope" -> new ResponseStatusException(HttpStatus.FORBIDDEN);
            case "changed" -> new ResponseStatusException(HttpStatus.CONFLICT,"Bản ghi đã thay đổi");
            case "missing" -> new ResponseStatusException(HttpStatus.CONFLICT);
            default -> new ResponseStatusException(HttpStatus.BAD_REQUEST);
        };
    }
}
