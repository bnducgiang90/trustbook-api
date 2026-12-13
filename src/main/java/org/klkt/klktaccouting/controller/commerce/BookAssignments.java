package org.klkt.klktaccouting.controller.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.service.commerce.BookService;
import org.springframework.web.bind.annotation.*;
import java.sql.SQLException;
import java.util.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/commerce/workspaces/{wid}/units/{mst}")
public class BookAssignments {
    private final BookService service;
    private final ObjectMapper mapper;

    private JsonNode scope(UUID wid,String mst,Map<String,Object> user) {
        return mapper.createObjectNode().put("wid",wid.toString()).put("mst",mst)
                .put("uid",Objects.toString(user.get("uid"),null));
    }

    @PutMapping("/assignment")
    public void assign(@PathVariable UUID wid,@PathVariable String mst,@RequestAttribute("user") Map<String,Object> user,
                       @RequestBody JsonNode input) throws SQLException {
        service.assign(scope(wid,mst,user),input);
    }

    @PutMapping("/period")
    public void period(@PathVariable UUID wid,@PathVariable String mst,@RequestAttribute("user") Map<String,Object> user,
                       @RequestBody JsonNode input) throws SQLException {
        service.period(scope(wid,mst,user),input);
    }
}
