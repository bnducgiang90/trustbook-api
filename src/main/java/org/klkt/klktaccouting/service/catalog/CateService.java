package org.klkt.klktaccouting.service.catalog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.core.time.SubscriptionCalendar;
import org.klkt.klktaccouting.repository.catalog.CateRepository;
import org.klkt.klktaccouting.service.portal.CatalogGuard;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.transaction.NoTransactionException;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Transactional(rollbackFor = Exception.class)
public class CateService {
    /** Employees tracked under account 141 have their own procedures; the generic catalog procedures do not know them. */
    private static final String EMPLOYEES = "tbldmcanbo_141";
    /** One partner catalogue behind three table codes; the two old ones only stand for a role. */
    private static final Set<String> PARTNER_TABLES =
            Set.of("tbldmkhachhang", "tbldmnhacungcap", "tblkhachhang_nhacungcap");
    /** Tables whose opening figures are one set for all years (FEAT-FISCAL-YEAR-01). */
    private static final Set<String> OPENING_TABLES =
            Set.of("tbldmtaikhoan", "tbldmtaikhoan_chitiet", "tbldmtaisan");
    private static final Set<String> OPENING_WRITES = Set.of("upsert", "update", "opening");
    private static final String[] ASSET_KEY = {"sohieutk", "ma_kho", "ma_nhom", "ma_taisan"};
    /** Columns of an asset that are not text, with the label the refusal uses. */
    private static final String[][] ASSET_DATES = {{"ngaylap_the", "Ngày lập thẻ"},
            {"ngay_bienban_bangiao", "Ngày biên bản bàn giao"}, {"ngay_dieuchinh", "Ngày điều chỉnh"}};
    private static final String[][] ASSET_AMOUNTS = {{"soluong_dauky", "Số lượng đầu kỳ"}, {"nguyengia", "Nguyên giá"},
            {"haomon_luyke", "Hao mòn lũy kế"}, {"giatri_conlai", "Giá trị còn lại"}, {"so_nam_phanbo", "Số năm phân bổ"}};
    private static final String[][] ASSET_WHOLE_NUMBERS = {{"nam_sanxuat", "Năm sản xuất"},
            {"sothang_phanbo", "Số tháng phân bổ"}, {"trang_thai", "Trạng thái"}};

    private final CateRepository repository;
    private final CatalogGuard guard;
    private final ObjectMapper mapper;

    public JsonNode accounts(JsonNode params) throws SQLException {
        var result = mapper.createObjectNode();
        result.set("mst",params.required("mst"));
        return result.set("items",repository.accounts(params));
    }

    public JsonNode details(JsonNode params) throws SQLException {
        return repository.details(params);
    }

    private ObjectNode scoped(JsonNode user,JsonNode input) {
        ObjectNode params = input.deepCopy();
        return params.set("user",user);
    }

    private int bounded(String raw, int fallback, int maximum) {
        String digits = raw.trim();
        if (!digits.matches("[0-9]+")) return fallback;
        try {
            return Math.max(1, Math.min(Integer.parseInt(digits), maximum));
        } catch (NumberFormatException overflow) {
            return maximum;
        }
    }

    public JsonNode read(JsonNode user,JsonNode input,JsonNode operation) throws SQLException {
        var params = scoped(user,input);
        var rows = switch (operation.asText()) {
            case "list" -> repository.list(params);
            case "search" -> {
                String table = params.path("table_code").asText();
                if (EMPLOYEES.equals(table)) {
                    params.remove("mst");
                    yield repository.employeeSearch(params);
                }
                if (!PARTNER_TABLES.contains(table.toLowerCase(Locale.ROOT))) {
                    yield repository.search(params);
                }
                params.remove("mst");
                String size = params.path("pageSize").asText("").trim();
                if (size.isEmpty()) size = params.path("size").asText("");
                params.put("page", bounded(params.path("page").asText(), 1, Integer.MAX_VALUE));
                params.put("pageSize", bounded(size, 10, 500));
                yield repository.partnerSearch(params);
            }
            case "balance" -> repository.balance(params);
            default -> throw new IllegalArgumentException("Unknown catalog read");
        };
        var result = mapper.createObjectNode().put("error_code","000").put("error_message","");
        if ("balance".equals(operation.asText())) {
            if (!rows.isEmpty()) result.set("data",rows.get(0));
        } else {
            var data = result.putObject("data");
            if (rows.isEmpty()) data.put("total",0);
            else data.set("total",rows.get(0).get("total"));
            data.set("items",rows);
            // The asset screens lock or warn on the opening figures of a card.
            if ("search".equals(operation.asText()) && "tbldmtaisan".equalsIgnoreCase(input.path("table_code").asText())) {
                data.set("openingFigures",repository.assetOpeningState(bookScope(user)).required(0));
            }
        }
        return result;
    }

    private ObjectNode badRequest(String message) {
        return mapper.createObjectNode().put("errorCode","400").put("errorMessage",message).put("message",message);
    }

    private static String partnerRefusal(String outcome, JsonNode row) {
        return switch (outcome) {
            case "exists" -> "Đã có đối tác cùng mã số thuế. Kiểm tra lại, hoặc xác nhận vẫn tạo mới.";
            case "merged" -> "Đối tác " + row.path("id").asText() + " đã được gộp vào " + row.path("kept").asText() + ".";
            case "version_conflict" -> "Đối tác vừa được người khác sửa. Tải lại rồi sửa tiếp.";
            case "taken" -> "Mã đối tác đã được dùng. Chọn mã khác.";
            case "missing" -> "Không tìm thấy đối tác.";
            default -> row.path("message").asText("Dữ liệu đối tác không hợp lệ.");
        };
    }

    /** Turns the one row of a partner procedure into the answer of /dm/*, with the error codes of SPEC 5.3. */
    private JsonNode partnerAnswer(JsonNode rows) throws SQLException {
        JsonNode row = rows.required(0);
        String outcome = row.required("outcome").asText();
        if ("ok".equals(outcome)) {
            return mapper.createObjectNode().put("errorCode", "000").put("errorMessage", "").putNull("data");
        }
        String status = switch (outcome) {
            case "exists", "merged", "version_conflict" -> "409";
            case "missing" -> "404";
            default -> "400";
        };
        String code = switch (outcome) {
            case "exists" -> "partner_exists";
            case "merged" -> "partner_merged";
            case "version_conflict" -> "version_conflict";
            case "missing" -> "not_found";
            default -> "validation_failed";
        };
        String message = partnerRefusal(outcome, row);
        var answer = mapper.createObjectNode().put("errorCode", status).put("errorMessage", message)
                .put("message", message).put("code", code);
        var errors = answer.putArray("errors");
        if ("merged".equals(outcome)) {
            errors.addObject().put("field", "id").put("partner_code", row.path("id").asText())
                    .put("kept_code", row.path("kept").asText());
        }
        if ("exists".equals(outcome)) answer.set("partners", row.required("partners"));
        return answer;
    }

    private JsonNode upsertPartner(JsonNode user, ObjectNode params) throws SQLException {
        boolean hasEmail = params.has("email");
        String email = params.path("email").asText("").trim();
        if (params.path("email").isContainerNode() || email.length() > 254
                || (!email.isEmpty() && !email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$"))) {
            return badRequest("Email đối tác không hợp lệ.");
        }
        String account = params.path("tai_khoan").asText("");
        String bank = params.path("ngan_hang").asText("");
        if (account.length() > 30 || bank.length() > 100) {
            return badRequest("Số tài khoản tối đa 30 ký tự, tên ngân hàng tối đa 100 ký tự.");
        }
        boolean syncBanks = params.hasNonNull("bank_accounts");
        var banks = params.path("bank_accounts");
        var sync = mapper.createObjectNode().put("has_email",hasEmail).put("email",email)
                .put("sync_banks",syncBanks).put("tai_khoan",account).put("ngan_hang",bank)
                .put("mst_kh_ncc",params.path("mst_kh_ncc").asText("").trim());
        sync.put("table_code",params.path("table_code").asText().toLowerCase(Locale.ROOT));
        sync.set("mst",user.get("tax_code"));
        if (syncBanks) {
            if (!banks.isArray() || banks.size() > 50) return badRequest("Danh sách tối đa 50 tài khoản ngân hàng.");
            var normalized = sync.putArray("bank_accounts");
            for (var entry : banks) {
                String code = entry.path("code").asText(entry.path("account_number").asText("")).trim();
                String name = entry.path("name").asText(entry.path("bank_name").asText("")).trim();
                if (!entry.isObject() || code.isBlank() || code.length() > 50 || name.length() > 150
                        || entry.path("name").isContainerNode() || entry.path("bank_name").isContainerNode()) {
                    return badRequest("Kiểm tra số tài khoản (1–50 ký tự) và tên ngân hàng (tối đa 150 ký tự).");
                }
                if (entry.hasNonNull("active") && !entry.get("active").isBoolean()) {
                    return badRequest("Trạng thái tài khoản ngân hàng không hợp lệ.");
                }
                // Older screens do not send the flag: what they list stays in use.
                normalized.addObject().put("code",code).put("name",name).put("is_default",entry.path("is_default").asBoolean())
                        .put("active",entry.path("active").asBoolean(true));
            }
        }
        params.remove("mst");
        var saved = repository.partnerSave(params);
        var answer = partnerAnswer(saved);
        if (!"000".equals(answer.path("errorCode").asText())) return answer;
        String id = saved.required(0).path("id").asText("").trim();
        if (hasEmail && id.isBlank()) {
            try {
                TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            } catch (NoTransactionException ignored) {
                // Direct service unit tests run without the transactional proxy.
            }
            return badRequest("Không xác định được mã đối tác để lưu email.");
        }
        repository.syncPartnerProfile(sync.put("id", id));
        return answer;
    }

    private JsonNode saveEmployee(ObjectNode params) throws SQLException {
        for (String field : new String[]{"ma", "ten", "bo_phan", "chuc_vu", "trang_thai"}) {
            if (params.path(field).isContainerNode()) return badRequest("Kiểm tra thông tin nhân viên.");
        }
        if (params.hasNonNull("is_new") && !params.get("is_new").isBoolean()) {
            return badRequest("Kiểm tra thông tin nhân viên.");
        }
        params.remove("mst");
        return switch (repository.employeeSave(params).required(0).required("outcome").asText()) {
            case "duplicate" -> mapper.createObjectNode().put("errorCode","409")
                    .put("errorMessage","Mã nhân viên đã có. Chọn mã khác.").put("message","Mã nhân viên đã có. Chọn mã khác.");
            case "missing" -> badRequest("Không tìm thấy nhân viên để sửa.");
            default -> mapper.createObjectNode().put("errorCode","000").put("errorMessage","").putNull("data");
        };
    }

    /**
     * Makes the dates and numbers of an asset safe for the legacy procedure, which casts the text as it comes.
     * An empty value means no value. Returns the refusal for the first value that is not of its kind, else null.
     */
    private String checkAssetValues(ObjectNode params) {
        for (String[] column : ASSET_DATES) {
            var value = filled(params, column[0]);
            if (value == null) continue;
            LocalDate day = value.isTextual() ? assetDay(value.asText().strip()) : null;
            if (day == null) return column[1] + " không hợp lệ.";
            params.put(column[0], day.toString());
        }
        for (String[] column : ASSET_AMOUNTS) {
            var value = filled(params, column[0]);
            if (value == null) continue;
            BigDecimal number = number(value);
            if (number == null) return column[1] + " phải là số.";
            if (value.isTextual()) params.put(column[0], number);
        }
        for (String[] column : ASSET_WHOLE_NUMBERS) {
            var value = filled(params, column[0]);
            if (value == null) continue;
            BigDecimal number = number(value);
            // trang_thai is a smallint, the others are integers.
            long limit = "trang_thai".equals(column[0]) ? Short.MAX_VALUE : Integer.MAX_VALUE;
            if (number == null || number.stripTrailingZeros().scale() > 0 || number.abs().compareTo(BigDecimal.valueOf(limit)) > 0) {
                return column[1] + " phải là số nguyên.";
            }
            params.put(column[0], number.longValueExact());
        }
        return null;
    }

    /** The value when there is one; a blank text is turned into no value. */
    private JsonNode filled(ObjectNode params, String field) {
        var value = params.get(field);
        if (value == null || value.isNull()) return null;
        if (value.isTextual() && value.asText().isBlank()) {
            params.putNull(field);
            return null;
        }
        return value;
    }

    private static BigDecimal number(JsonNode value) {
        if (!value.isNumber() && !value.isTextual()) return null;
        try {
            var number = new BigDecimal(value.asText().strip());
            // Far beyond any real figure, and beyond what the column takes.
            return Math.abs(number.scale()) > 1000 ? null : number;
        } catch (NumberFormatException notANumber) {
            return null;
        }
    }

    /**
     * An asset date is a day in Vietnam; the column has no zone and the server may run in any. A value with a zone,
     * from a date picker or a search result sent back, is read as its day in Vietnam, and only the day is kept, so
     * saving again never moves it. Without a zone the day is the one written. Returns null when it is not a date.
     */
    private static LocalDate assetDay(String value) {
        try {
            LocalDate day;
            if (value.length() > 10 && (value.charAt(10) == 'T' || value.charAt(10) == ' ')) {
                var read = DateTimeFormatter.ISO_DATE_TIME.parseBest(value.substring(0, 10) + 'T' + value.substring(11),
                        OffsetDateTime::from, LocalDateTime::from);
                day = read instanceof OffsetDateTime zoned
                        ? zoned.atZoneSameInstant(SubscriptionCalendar.ZONE).toLocalDate()
                        : ((LocalDateTime) read).toLocalDate();
            } else {
                day = LocalDate.parse(value);
            }
            return day.getYear() >= 1 && day.getYear() <= 9999 ? day : null;
        } catch (DateTimeException notADate) {
            return null;
        }
    }

    /**
     * Fills an asset edit from the stored row: the legacy upsert overwrites every column and not every screen
     * sends them all. Returns false when no asset of the unit has that natural key.
     */
    private boolean keepStoredAsset(JsonNode user, ObjectNode params) throws SQLException {
        var key = mapper.createObjectNode();
        key.set("mst", user.get("tax_code"));
        for (String field : ASSET_KEY) key.set(field, params.get(field));
        var found = repository.assetRow(key);
        if (found.isEmpty()) return false;
        found.get(0).required("row").properties().forEach(stored -> {
            if (!params.has(stored.getKey())) params.set(stored.getKey(), stored.getValue());
        });
        return true;
    }

    /** Outside the first year of the books these writes may not change opening figures; the database decides. */
    private void checkOpening(JsonNode user, JsonNode input, String table, boolean partial) throws SQLException {
        var check = bookScope(user).put("table", table).put("partial", partial);
        check.set("row", input);
        repository.sharedCheck(check).required(0);
    }

    /** The unit and working year of the session. */
    private ObjectNode bookScope(JsonNode user) {
        var scope = mapper.createObjectNode();
        scope.set("mst", user.get("tax_code"));
        String year = user.path("financialYear").asText("");
        if (year.matches("[1-9][0-9]{3}")) scope.put("year", Integer.parseInt(year));
        return scope;
    }

    public JsonNode write(JsonNode user,JsonNode input,JsonNode operation) throws SQLException {
        var params = scoped(user,input);
        String table = input.path("table_code").asText("");
        // The procedures lower the table code, so every check reads it the same way.
        String checked = table.strip().toLowerCase(Locale.ROOT);
        String action = operation.asText();
        var scope = mapper.createObjectNode();
        scope.set("mst",user.get("tax_code"));
        scope.set("uid",user.get("uid"));
        if (("opening".equals(action) || (!"update".equals(action) && CatalogGuard.CHART_TABLES.contains(checked)))
                && !guard.mayEditChart(scope).asBoolean()) {
            return mapper.createObjectNode().put("errorCode","403").put("errorMessage",CatalogGuard.CHART_REFUSED)
                    .put("message",CatalogGuard.CHART_REFUSED);
        }
        boolean assetUpsert = "upsert".equals(action) && "tbldmtaisan".equals(checked);
        boolean assetEdit = false;
        if (assetUpsert) {
            // is_new decides between adding and editing; screens that do not send it keep adding.
            var isNew = params.remove("is_new");
            if (isNew != null && !isNew.isNull() && !isNew.isBoolean()) return badRequest("Thông tin tài sản không hợp lệ.");
            assetEdit = isNew != null && isNew.isBoolean() && !isNew.booleanValue();
            String wrong = checkAssetValues(params);
            if (wrong != null) return badRequest(wrong);
            if (assetEdit && !keepStoredAsset(user, params)) return badRequest("Không tìm thấy tài sản để sửa.");
        }
        if (assetUpsert && !assetEdit) {
            scope.set("code",input.get("ma_taisan"));
            if (guard.assetCodeTaken(scope).asBoolean()) return mapper.createObjectNode().put("errorCode","409")
                    .put("errorMessage","Mã tài sản đã có trong sổ của đơn vị. Chọn mã khác.");
            // Saving under the key of a retired asset would overwrite it.
            for (String field : ASSET_KEY) scope.set(field,params.get(field));
            if (guard.assetKeyRetired(scope).asBoolean()) {
                String retired = "Mã này thuộc tài sản đã ngừng dùng. Chọn mã khác hoặc mở lại tài sản cũ.";
                return mapper.createObjectNode().put("errorCode","409").put("code","asset_retired")
                        .put("errorMessage",retired).put("message",retired);
            }
        }
        if (OPENING_WRITES.contains(action) && ("opening".equals(action) || OPENING_TABLES.contains(checked))) {
            // An asset is judged by the row that will be written.
            checkOpening(user, assetUpsert ? params : input, "opening".equals(action) ? "tbldmtaikhoan" : checked,
                    "update".equals(action));
        }
        if (EMPLOYEES.equals(table)) {
            return "upsert".equals(action) ? saveEmployee(params) : badRequest("Danh mục nhân viên chỉ hỗ trợ thêm và sửa.");
        }
        if (PARTNER_TABLES.contains(table.toLowerCase(Locale.ROOT))) {
            params.remove("mst");
            return switch (action) {
                case "upsert" -> upsertPartner(user, params);
                case "status" -> partnerAnswer(repository.partnerStatus(params));
                case "update" -> partnerAnswer(repository.partnerRoles(params));
                default -> badRequest("Danh mục đối tác chỉ hỗ trợ thêm, sửa và ngừng dùng.");
            };
        }
        switch (action) {
            case "upsert" -> repository.upsert(params);
            case "status" -> repository.status(params);
            case "opening" -> repository.opening(params);
            case "update" -> repository.update(params);
            default -> throw new IllegalArgumentException("Unknown catalog write");
        }
        // The old controller looked up hdr_id/update_type on a map containing only out_data.
        return mapper.createObjectNode().put("errorCode","000").put("errorMessage","").putNull("data");
    }
}
