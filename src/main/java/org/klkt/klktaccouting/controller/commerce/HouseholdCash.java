package org.klkt.klktaccouting.controller.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.service.commerce.BookService;
import org.springframework.web.bind.annotation.*;
import java.sql.SQLException;
import java.time.YearMonth;
import java.util.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/commerce/cash/{mst}")
public class HouseholdCash {
    private final BookService service;
    private final ObjectMapper mapper;

    private JsonNode scope(String mst,Map<String,Object> user,YearMonth month) {
        var params = mapper.createObjectNode().put("mst",mst).put("uid",Objects.toString(user.get("uid"),null))
                .put("write",month==null);
        if (month!=null) params.put("start",month.atDay(1).toString()).put("end",month.plusMonths(1).atDay(1).toString());
        return params;
    }

    @GetMapping
    public JsonNode list(@PathVariable String mst,@RequestAttribute("user") Map<String,Object> user,
                         @RequestParam YearMonth month) throws SQLException {
        return service.list(scope(mst,user,month));
    }

    @GetMapping("/dues")
    public JsonNode dues(@PathVariable String mst,@RequestAttribute("user") Map<String,Object> user,
                         @RequestParam YearMonth month) throws SQLException {
        return service.dues(scope(mst,user,month));
    }

    @PostMapping
    public void record(@PathVariable String mst,@RequestAttribute("user") Map<String,Object> user,
                       @RequestBody JsonNode input) throws SQLException {
        service.entry(scope(mst,user,null),input);
    }

    @PostMapping("/dues")
    public void due(@PathVariable String mst,@RequestAttribute("user") Map<String,Object> user,
                    @RequestBody JsonNode input) throws SQLException {
        service.due(scope(mst,user,null),input);
    }
}
