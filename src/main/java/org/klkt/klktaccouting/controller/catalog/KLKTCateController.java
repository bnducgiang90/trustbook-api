package org.klkt.klktaccouting.controller.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.service.catalog.MetadataService;
import org.springframework.web.bind.annotation.*;

import java.sql.SQLException;
import jakarta.servlet.http.HttpServletRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Map;

@RestController
@RequestMapping("/api/cate")
@RequiredArgsConstructor
public class KLKTCateController {
    private final MetadataService service;
    private final HttpServletRequest request;
    private final ObjectMapper mapper;

    private ObjectNode params(String table) {
        var params = mapper.createObjectNode().put("table", table);
        if (request.getAttribute("user") instanceof Map<?,?> user && user.get("tax_code") instanceof String mst) {
            params.put("mst", mst);
        }
        return params;
    }

    private JsonNode change(String table, String action, JsonNode data, Long id) throws SQLException {
        var params = params(table).put("op", action);
        if (id != null) params.put("id", id);
        return service.change(params.set("data", data));
    }

    @ExceptionHandler(SQLException.class)
    void handleError(SQLException error, jakarta.servlet.http.HttpServletResponse response)
            throws java.io.IOException, SQLException {
        int status = switch (java.util.Objects.toString(error.getSQLState(), "")) {
            case "P0002" -> 404;
            case "TB400" -> 400;
            case "TB403" -> 403;
            default -> throw error;
        };
        response.sendError(status);
    }

    @GetMapping("/user")
    public String getUser() { return "Thông tin người dùng"; }

    @GetMapping("/metadata/{tableName}")
    public JsonNode metadata(@PathVariable String tableName) throws SQLException {
        return service.metadata(params(tableName));
    }

    @GetMapping("/get-tables")
    public JsonNode tables() throws SQLException { return service.tables(mapper.createObjectNode()); }

    @PostMapping("/create/{tableName}")
    public String create(@PathVariable String tableName,@RequestBody JsonNode data) throws SQLException {
        change(tableName, "insert", data, null);
        return "Created";
    }

    @PostMapping("/search/{tableName}")
    public JsonNode search(@PathVariable String tableName,@RequestBody JsonNode filter) throws SQLException {
        return service.rows(params(tableName).set("query", filter.get("query")));
    }

    @GetMapping("/get-all/{tableName}")
    public JsonNode rows(@PathVariable String tableName) throws SQLException {
        return service.rows(params(tableName));
    }

    @PutMapping("/update/{tableName}/{id}")
    public String update(@PathVariable String tableName,@PathVariable Long id,@RequestBody JsonNode data) throws SQLException {
        return change(tableName, "update", data, id).asBoolean() ? "Updated" : "No match data update!";
    }

    @PutMapping("/edit/{tableName}")
    public String edit(@PathVariable String tableName,@RequestBody JsonNode data) throws SQLException {
        return change(tableName, "update", data, null).asBoolean() ? "Updated" : "No match data update!";
    }

    @DeleteMapping("/delete/{tableName}/{id}")
    public String delete(@PathVariable String tableName,@PathVariable Long id) throws SQLException {
        return change(tableName, "delete", mapper.createObjectNode(), id).asBoolean() ? "Deleted" : "No match data delete!";
    }

    @DeleteMapping("/remove/{tableName}")
    public String remove(@PathVariable String tableName,@RequestBody JsonNode keys) throws SQLException {
        return change(tableName, "delete", keys, null).asBoolean() ? "Deleted" : "No match data delete!";
    }

    @PutMapping("/update2")
    public String update2(@RequestBody JsonNode data) { return "Updated"; }
}
