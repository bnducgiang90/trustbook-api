package org.klkt.klktaccouting.service.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.core.text.CatalogColumns;
import org.klkt.klktaccouting.repository.portal.TransferRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.util.*;

@Service
@Transactional(rollbackFor = SQLException.class)
public class TransferService {
    private final TransferRepository repository;
    private final BookAccessService access;
    private final CatalogGuard guard;
    private final ObjectMapper mapper;

    public TransferService(TransferRepository repository, BookAccessService access, CatalogGuard guard, ObjectMapper mapper) {
        this.repository = repository;
        this.access = access;
        this.guard = guard;
        this.mapper = mapper;
    }

    private ObjectNode error(String code) {
        return mapper.createObjectNode().put("error",code);
    }

    public JsonNode columns(JsonNode params) {
        JsonNode spec = CatalogColumns.spec(params.path("catalog").asText());
        if (spec.isMissingNode()) return error("unknown");
        ObjectNode result = (ObjectNode) spec;
        result.remove(List.of("chart","accountField","needsWarehouse"));
        result.put("maxRows",5000);
        for (var col : result.get("columns")) ((ObjectNode) col).remove("max");
        return result;
    }

    public JsonNode export(JsonNode params) throws SQLException {
        ObjectNode out = (ObjectNode) columns(params);
        if (!out.has("error")) out.set("rows",repository.export(params));
        return out;
    }

    private String key(JsonNode spec,JsonNode row) {
        var joined = new StringJoiner("\u0001");
        for (var field : spec.required("keys")) {
            joined.add(row.path(field.asText()).asText("").toUpperCase(Locale.ROOT));
        }
        return joined.toString();
    }

    private String label(JsonNode spec,String field) {
        return CatalogColumns.column(spec,field).get("label").asText();
    }

    /** Reads the role cell into the two role flags. A blank cell keeps the roles of a partner already there. */
    private boolean roles(ObjectNode row) {
        String text = row.path("vai_tro").asText("").toLowerCase(Locale.ROOT).strip();
        if (row.path("vai_tro").isNull() || text.isEmpty()) return row.path("_existing").asBoolean();
        boolean both = text.equals("cả hai");
        boolean customer = both || text.contains("khách hàng");
        boolean supplier = both || text.contains("nhà cung cấp");
        row.put("khach_hang",customer).put("nha_cungcap",supplier);
        return customer || supplier;
    }

    private void issue(ArrayNode issues,int line,String column,String message) {
        issues.addObject().put("row",line).put("column",column).put("message",message);
    }

    private ObjectNode parse(JsonNode raw,JsonNode spec,int line,ArrayNode issues) {
        var row = mapper.createObjectNode().put("_line",line);
        int initial = issues.size();
        for (var column : spec.required("columns")) {
            String field = column.get("field").asText();
            var cell = raw.path(field);
            try {
                Object value = CatalogColumns.value(column,cell.isNumber() ? cell.numberValue() : cell.asText(null));
                row.set(field,mapper.valueToTree(value));
            } catch (IllegalArgumentException invalid) {
                issue(issues,line,column.get("label").asText(),invalid.getMessage());
            }
        }
        return initial == issues.size() ? row : null;
    }

    public JsonNode save(JsonNode params,JsonNode input) throws SQLException {
        String catalog = params.required("catalog").asText();
        var spec = CatalogColumns.spec(catalog);
        if (spec.isMissingNode()) return error("unknown");
        if (spec.path("chart").asBoolean() && !guard.mayEditChart(params).asBoolean()) return error("chart");
        var inputRows = input.path("rows");
        if (!inputRows.isArray() || inputRows.isEmpty()) return error("empty");
        if (inputRows.size()>5000) return error("limit");
        String mode = input.path("mode").asText("add");
        if (!Set.of("add","update").contains(mode)) return error("mode");
        boolean update = mode.equals("update");
        var issues = mapper.createArrayNode();
        var rows = mapper.createArrayNode();
        var seen = new HashMap<String,Integer>();
        var existing = new HashSet<String>();
        // Partner codes that name nobody any more: old codes of the other catalogue (FEAT-PARTNER-MERGE-01).
        var taken = new HashSet<String>();
        // The first cursor acquires the transaction lock shared by all imports of this table.
        for (var row : repository.existing(params)) (row.path("usable").asBoolean(true) ? existing : taken).add(key(spec,row));
        boolean partners = Set.of("customers","suppliers","partners").contains(catalog);
        var accounts = new HashSet<String>();
        var warehouses = new HashSet<String>();
        for (var ref : repository.references(params)) {
            String account = ref.path("sohieutk").asText();
            if (ref.hasNonNull("warehouse")) warehouses.add(account+"\u0001"+ref.get("warehouse").asText());
            else accounts.add(account);
        }
        if (catalog.equals("accounts")) {
            for (var raw : inputRows) accounts.add(raw.path("sohieutk").asText("").strip());
        }
        int existingRows = 0;
        for (int i=0;i<inputRows.size();i++) {
            int line = i+2;
            var row = parse(inputRows.get(i),spec,line,issues);
            if (row == null) continue;
            if (!row.has("id") || row.hasNonNull("id")) {
                var k = key(spec,row);
                Integer first = seen.putIfAbsent(k,line);
                if (first != null) {
                    var keys = spec.required("keys");
                    issue(issues,line,label(spec,keys.get(keys.size()-1).asText()),"Trùng mã với dòng "+first+" trong tệp.");
                    continue;
                }
                row.put("_existing",existing.contains(k));
                if (partners && !existing.contains(k)) {
                    String wanted = row.path("id").asText("");
                    if (taken.contains(k) || wanted.length() > 15) {
                        issue(issues,line,label(spec,"id"),taken.contains(k)
                                ? "Mã "+wanted+" đã được dùng. Chọn mã khác hoặc để trống."
                                : "Mã đối tác mới tối đa 15 ký tự.");
                        continue;
                    }
                }
            }
            if (catalog.equals("partners") && !roles(row)) {
                issue(issues,line,label(spec,"vai_tro"),"Ghi vai trò: Khách hàng, Nhà cung cấp, hoặc Khách hàng / Nhà cung cấp.");
                continue;
            }
            String accountField = spec.path("accountField").asText(null);
            if (accountField != null && !accounts.contains(row.path(accountField).asText(""))) {
                issue(issues,line,label(spec,accountField),"Tài khoản "+row.path(accountField).asText("")+" chưa có trong hệ thống tài khoản của đơn vị.");
                continue;
            }
            String code = row.path("sohieutk").asText("");
            String warehouse = row.path("ma_kho").asText("");
            if (spec.path("needsWarehouse").asBoolean() && !warehouses.contains(code+"\u0001"+warehouse.toUpperCase(Locale.ROOT))) {
                issue(issues,line,"Mã kho","Kho "+warehouse+" của tài khoản "+code+" chưa có trong danh mục kho.");
                continue;
            }
            if (catalog.equals("assets") && row.hasNonNull("taikhoan_phanbo") && !accounts.contains(row.get("taikhoan_phanbo").asText())) {
                issue(issues,line,"Tài khoản chi phí khấu hao","Tài khoản "+row.get("taikhoan_phanbo").asText()+" chưa có trong hệ thống tài khoản của đơn vị.");
                continue;
            }
            if (catalog.equals("accounts")) {
                if (!code.matches("[0-9][0-9A-Za-z]{2,19}")) {
                    issue(issues,line,"Số hiệu tài khoản","Số hiệu tài khoản bắt đầu bằng chữ số, từ 3 đến 20 ký tự.");
                    continue;
                }
                row.put("sohieutk_cha",CatalogColumns.parent(code,accounts));
            }
            if (row.path("_existing").asBoolean()) existingRows++;
            rows.add(row);
        }
        if (catalog.equals("assets") && issues.isEmpty()) {
            for (var row : rows) {
                if (row.path("_existing").asBoolean()) continue;
                String code = row.required("ma_taisan").asText();
                var query = mapper.createObjectNode().put("code",code).put("mst",params.required("mst").asText());
                if (guard.assetCodeTaken(query).asBoolean()) {
                    issue(issues,row.required("_line").asInt(),"Mã tài sản","Mã tài sản "+code+" đã có trong sổ của đơn vị.");
                }
            }
        }
        boolean write = issues.isEmpty() && !input.path("dryRun").asBoolean();
        if (write) {
            ObjectNode data = params.deepCopy();
            data.put("update",update).set("rows",rows);
            repository.write(data).required(0).required("written");
        }
        var result = mapper.createObjectNode().put("added",rows.size()-existingRows).put("updated",update?existingRows:0)
                .put("skipped",update?0:existingRows).put("written",write);
        return result.set("issues",issues);
    }

    public JsonNode sources(JsonNode params) throws SQLException {
        return repository.sources(params);
    }

    public JsonNode copy(JsonNode context, JsonNode input) throws SQLException {
        String group = input.path("group").asText("");
        String from = input.path("from").asText(null);
        if (!Set.of("accounts","partners","materials").contains(group)) return error("group");
        if (from == null || from.equals(context.required("mst").asText())) return error("from");
        ObjectNode params = context.deepCopy();
        if (!"manager".equals(access.unit(params.deepCopy().put("mst",from)).path(0).path("role").asText())) return error("source");
        if (group.equals("accounts") && !guard.mayEditChart(context).asBoolean()) return error("chart");
        return repository.copy(params.put("group",group).put("from",from)).required(0).required("result");
    }

    public JsonNode template(JsonNode context) throws SQLException {
        ObjectNode params = context.deepCopy();
        var template = repository.template(params).required(0).required("template");
        params.set("template",template);
        var result = mapper.createObjectNode();
        result.set("template",template);
        result.set("accounts",repository.missing(params));
        return result.set("canAdd",guard.mayEditChart(context));
    }

    public JsonNode add(JsonNode context, JsonNode input) throws SQLException {
        if (!guard.mayEditChart(context).asBoolean()) return error("chart");
        var codes = input.path("codes");
        if (!codes.isArray() || codes.isEmpty()) return error("codes");
        if (codes.size()>500) return error("maxCodes");
        ObjectNode params = context.deepCopy();
        params.set("template",repository.template(context).required(0).required("template"));
        params.set("codes",codes);
        return repository.add(params).required(0);
    }
}
