package org.klkt.klktaccouting.controller.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.service.commerce.InvitationService;
import org.klkt.klktaccouting.web.security.OpsAccess;
import org.springframework.web.bind.annotation.*;
import java.sql.SQLException;
import java.util.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/commerce")
public class CommerceInvites {
    private final InvitationService service;
    private final ObjectMapper mapper;

    @PostMapping("/workspaces/{wid}/invitations")
    public JsonNode invite(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid,
                           @RequestBody JsonNode input) throws SQLException {
        return service.invite(mapper.createObjectNode().put("uid",OpsAccess.uid(user)).put("wid",wid.toString()),input);
    }

    @PostMapping("/invitations/{id}/accept")
    public JsonNode accept(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id) throws SQLException {
        return service.accept(mapper.createObjectNode().put("uid",OpsAccess.uid(user)).put("id",id.toString()));
    }
}
