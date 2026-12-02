package org.klkt.klktaccouting.controller;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.service.KLKTCateService;
import org.springframework.web.bind.annotation.*;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/cate")
@RequiredArgsConstructor
public class KLKTCateController {
    private final KLKTCateService service;

    @GetMapping("/user")
    public String getUser() { return "Thông tin người dùng"; }

    @GetMapping("/metadata/{tableName}")
    public Map<String,Object> metadata(@PathVariable String tableName) throws SQLException {
        return Map.of("metadata",service.getMetadataByTableName(tableName),
                      "dropdownValues",service.getDropdownDataFromTable(tableName));
    }

    @GetMapping("/get-tables")
    public JsonNode tables() throws SQLException { return service.getAllTables(); }

    @PostMapping("/create/{tableName}")
    public String create(@PathVariable String tableName,@RequestBody Map<String,Object> data) throws Exception {
        service.createRecord(tableName,data);
        return "Created";
    }

    @PostMapping("/search/{tableName}")
    public List<Map<String,Object>> search(@PathVariable String tableName,@RequestBody Map<String,String> filter) throws SQLException {
        return service.searchRecords(tableName,filter.get("query"));
    }

    @GetMapping("/get-all/{tableName}")
    public List<Map<String,Object>> rows(@PathVariable String tableName) throws SQLException {
        return service.getAllRecords(tableName);
    }

    @PutMapping("/update/{tableName}/{id}")
    public String update(@PathVariable String tableName,@PathVariable Long id,@RequestBody Map<String,Object> data) throws Exception {
        return service.updateRecord(tableName,data,id)>0 ? "Updated" : "No match data update!";
    }

    @PutMapping("/edit/{tableName}")
    public String edit(@PathVariable String tableName,@RequestBody Map<String,Object> data) throws Exception {
        return service.updateRecord(tableName,data)>0 ? "Updated" : "No match data update!";
    }

    @DeleteMapping("/delete/{tableName}/{id}")
    public String delete(@PathVariable String tableName,@PathVariable Long id) throws Exception {
        return service.deleteRecord(tableName,id)>0 ? "Deleted" : "No match data delete!";
    }

    @DeleteMapping("/remove/{tableName}")
    public String remove(@PathVariable String tableName,@RequestBody Map<String,Object> keys) throws Exception {
        return service.deleteRecord(tableName,keys)>0 ? "Deleted" : "No match data delete!";
    }

    @PutMapping("/update2")
    public String update2(@RequestBody Map<String,Object> data) { return "Updated"; }
}
