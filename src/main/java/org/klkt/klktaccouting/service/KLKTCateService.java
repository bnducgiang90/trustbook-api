package org.klkt.klktaccouting.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.sql.SQLException;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class KLKTCateService {
    private final IDatabaseExecutor database;
    private final ObjectMapper json;
    private final HttpServletRequest request;

    public KLKTCateService(IDatabaseExecutor database,
                           ObjectMapper json, HttpServletRequest request) {
        this.database = database;
        this.json = json;
        this.request = request;
    }

    private String identifier(String name) {
        if (name == null || !name.matches("[a-z][a-z0-9_]*")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return "\"" + name + "\"";
    }

    public JsonNode getMetadataByTableName(String table) throws SQLException {
        var rows = database.executeQueryToJson("select * from public.k_metadata where table_name=? and status=1", Map.of("table", table));
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return rows.get(0);
    }

    public JsonNode getAllTables() throws SQLException {
        return database.executeQueryToJson("select * from public.k_metadata where status=1 order by table_name", Map.of());
    }

    public Map<String,List<Map<String,Object>>> getDropdownDataFromTable(String table) throws SQLException {
        var values = new HashMap<String,List<Map<String,Object>>>();
        for (var def : getMetadataByTableName(table).path("column_dropdown_sources")) {
            if (!"dropdown".equals(def.path("type").asText())) continue;
            String source = def.path("source_table").asText();
            var params = new LinkedHashMap<String,Object>();
            var scoped = database.executeQuery("select 1 from information_schema.columns where table_schema='public' and table_name=? and column_name='mst'", Map.of("table",source));
            String where = "";
            if (!scoped.isEmpty()) { params.put("mst",mst()); where=" where mst=?"; }
            String sql = "select " + identifier(def.path("value_column").asText()) + " as id," +
                    identifier(def.path("label_column").asText()) + " as name from public." + identifier(source) + where;
            values.put(def.path("name").asText(), database.executeQuery(sql,params));
        }
        return values;
    }

    private String mst() {
        if (request.getAttribute("user") instanceof Map<?,?> user && user.get("tax_code") instanceof String value && !value.isBlank()) return value;
        throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }

    public List<Map<String,Object>> searchRecords(String table,String search) throws SQLException {
        var meta = getMetadataByTableName(table);
        var conditions = new ArrayList<String>();
        var params = new LinkedHashMap<String,Object>();
        if (meta.path("columns").has("mst")) { conditions.add("mst=?"); params.put("mst",mst()); }
        if (search != null && !search.isBlank()) {
            var fields = new ArrayList<String>();
            for (var col : meta.path("column_searchs")) {
                fields.add(identifier(col.asText())+"::text ilike ?");
                params.put("q"+params.size(),"%"+search+"%");
            }
            if (!fields.isEmpty()) conditions.add("("+String.join(" or ",fields)+")");
        }
        return database.executeQuery("select * from public."+identifier(table)+(conditions.isEmpty()?"":" where "+String.join(" and ",conditions)),params);
    }

    public List<Map<String,Object>> getAllRecords(String table) throws SQLException { return searchRecords(table,null); }

    private int write(String table,Map<String,Object> input,String operation,Long id) throws Exception {
        var meta = getMetadataByTableName(table);
        var values = new LinkedHashMap<>(input);
        values.remove("primaryKeys");
        if (meta.path("columns").has("mst")) values.put("mst",mst());
        List<String> keys = new ArrayList<>();
        for (var k : meta.path("column_primarys")) keys.add(k.asText());
        if (id != null) { keys = new ArrayList<>(List.of("id")); values.put("id",id); }
        if (meta.path("columns").has("mst") && !keys.contains("mst")) keys.add("mst");
        if (values.isEmpty() || values.keySet().stream().anyMatch(k -> !meta.path("columns").has(k) && !(id!=null && k.equals("id")))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String target = "public."+identifier(table);
        String from = "jsonb_populate_record(null::"+target+",?::jsonb) v";
        var params = Map.<String,Object>of("values",json.writeValueAsString(values));
        if ("insert".equals(operation)) {
            String columns=values.keySet().stream().map(this::identifier).collect(Collectors.joining(","));
            return database.executeNonQuery("insert into "+target+"("+columns+") select "+columns+" from "+from,params);
        }
        if (keys.isEmpty() || keys.stream().anyMatch(k -> values.get(k)==null)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        String where=keys.stream().map(this::identifier).map(k->"t."+k+"=v."+k).collect(Collectors.joining(" and "));
        if ("delete".equals(operation)) return database.executeNonQuery("delete from "+target+" t using "+from+" where "+where,params);
        var fields = new ArrayList<>(values.keySet());
        fields.removeAll(keys);
        if (fields.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        String set=fields.stream().map(this::identifier).map(k->k+"=v."+k).collect(Collectors.joining(","));
        return database.executeNonQuery("update "+target+" t set "+set+" from "+from+" where "+where,params);
    }

    public int createRecord(String t, Map<String,Object> v) throws Exception { return write(t,v,"insert",null); }
    public int updateRecord(String t, Map<String,Object> v) throws Exception { return write(t,v,"update",null); }
    public int updateRecord(String t, Map<String,Object> v, Long id) throws Exception { return write(t,v,"update",id); }
    public int deleteRecord(String t, Map<String,Object> v) throws Exception { return write(t,v,"delete",null); }
    public int deleteRecord(String t, Long id) throws Exception { return write(t,Map.of(),"delete",id); }
}
