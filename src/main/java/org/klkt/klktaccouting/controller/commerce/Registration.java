package org.klkt.klktaccouting.controller.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.web.security.RateLimit;
import org.klkt.klktaccouting.service.commerce.RegistrationService;
import org.springframework.web.bind.annotation.*;
import java.sql.SQLException;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/commerce/registration")
public class Registration {
    private final RegistrationService service;
    private final ObjectMapper mapper;

    @GetMapping
    public JsonNode availability() {
        return service.availability(mapper.createObjectNode());
    }

    @PostMapping("/code")
    public void start(@RequestBody JsonNode input,HttpServletRequest request) throws SQLException {
        service.start(mapper.createObjectNode().put("ip",RateLimit.ip(request)),input);
    }

    @PostMapping("/confirm")
    public void confirm(@RequestBody JsonNode input,HttpServletRequest request) throws SQLException {
        service.confirm(mapper.createObjectNode().put("ip",RateLimit.ip(request)),input);
    }
}
