package org.klkt.klktaccouting.controller.voucher;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.klkt.klktaccouting.service.voucher.CoreService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.sql.SQLException;
import java.util.Map;

@RestController
@RequestMapping("/api/core")
public class CoreController {
    private final CoreService service;
    private final ObjectMapper mapper;

    public CoreController(CoreService service, ObjectMapper mapper) {
        this.service = service;
        this.mapper = mapper;
    }

    @PostMapping("/get-list-data")
    public ResponseEntity<?> list(@RequestAttribute("user") Map<String,Object> user,
                                  @RequestBody JsonNode input) {
        try {
            return ResponseEntity.ok(service.list(mapper.valueToTree(user),input));
        } catch (SQLException | RuntimeException error) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body("System busy, please try again!!!");
        }
    }

    @PostMapping("/upsert-tax-doc")
    public JsonNode upsert(@RequestAttribute("user") Map<String,Object> user,
                           @RequestBody JsonNode input) throws SQLException {
        return service.upsert(mapper.valueToTree(user),input);
    }
}
