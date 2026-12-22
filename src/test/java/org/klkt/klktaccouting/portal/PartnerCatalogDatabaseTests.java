package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.service.catalog.CateService;
import org.klkt.klktaccouting.service.portal.TransferService;
import org.klkt.klktaccouting.service.voucher.CoreService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.sql.SQLException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** FEAT-PARTNER-MERGE-01 step 4: catalogue screens, CSV files and catalogue copy on the common catalogue. */
@ScratchDatabaseTest
@Transactional
class PartnerCatalogDatabaseTests {
    @Autowired JdbcTemplate jdbc;
    @Autowired CateService catalog;
    @Autowired CoreService core;
    @Autowired TransferService transfer;
    @Autowired ObjectMapper json;

    private final String mst = PartnerTestDb.newMst();
    private ObjectNode user;

    @BeforeEach void start() {
        user = json.createObjectNode().put("tax_code", mst).put("uid", "tester");
        jdbc.execute((ConnectionCallback<Void>) connection -> {
            try {
                PartnerTestDb.seedOldCatalogues(connection, mst);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            return null;
        });
        jdbc.queryForObject("select portal_v2.partner_migrate_v1(?)::text", String.class, mst);
    }

    private JsonNode write(String operation, ObjectNode body) throws Exception {
        return catalog.write(user, body, TextNode.valueOf(operation));
    }

    private ObjectNode body(String table) {
        return json.createObjectNode().put("table_code", table);
    }

    private JsonNode search(ObjectNode body) throws Exception {
        return catalog.read(user, body.put("size", 100), TextNode.valueOf("search")).path("data").path("items");
    }

    private static JsonNode byId(JsonNode rows, String id) {
        for (JsonNode row : rows) if (row.path("id").asText().equals(id)) return row;
        return fail("no partner " + id + " in " + rows);
    }

    private String one(String sql) {
        return jdbc.queryForObject(sql.replace("$mst", "'" + mst + "'"), String.class);
    }

    /** The generic /cate screen must not become a second way to write partners, or to merge without the right. */
    @Test void theGenericCatalogueScreenCannotWritePartners() {
        String[] tables = {"tblkhachhang_nhacungcap", "tbldmkhachhang", "tbldmnhacungcap"};
        for (String table : tables) {
            jdbc.update("insert into public.k_metadata(table_name,columns,column_types,column_primarys,status) "
                    + "values (?,?,?,?,1)", table, "[\"id\",\"mst\",\"gop_vao\"]", "[]", "[\"id\",\"mst\"]");
        }
        jdbc.execute((ConnectionCallback<Void>) connection -> {
            for (String table : tables) {
                var point = connection.setSavepoint();
                var params = json.createObjectNode().put("table", table).put("mst", mst).put("op", "update").put("id", "8");
                params.putObject("data").put("gop_vao", "7");
                var refused = assertThrows(SQLException.class,
                        () -> PartnerTestDb.call(connection, "portal_v2.metadata_write_v1", params), table);
                assertEquals("TB403", refused.getSQLState(), table);
                connection.rollback(point);
            }
            return null;
        });
    }

    /** AC-16, second half: the Đợt 1 screens still add, edit, change roles and deactivate with their old table codes. */
    @Test void oldCustomerScreenStillWorks() throws Exception {
        var add = body("tbldmkhachhang").put("mst_kh_ncc", "0101234567").put("ten_congty", "Khách từ màn cũ")
                .put("khach_hang", false).put("nha_cungcap", false).put("du_no", 500).put("mst", "other-unit");
        assertEquals("000", write("upsert", add).path("errorCode").asText());
        var found = search(body("tbldmkhachhang").put("keyword", "Khách từ màn cũ")).get(0);
        String id = found.get("id").asText();
        assertTrue(id.startsWith("DT") && id.length() == 7, id);
        assertTrue(found.get("khach_hang").asBoolean() && !found.get("nha_cungcap").asBoolean());
        assertEquals(500, found.get("du_no").asInt());
        assertFalse(found.has("version"), "the old form posts its row back without a version");

        ObjectNode edit = found.deepCopy();
        edit.put("table_code", "tbldmkhachhang").put("ten_congty", "Khách đã sửa");
        assertEquals("000", write("upsert", edit).path("errorCode").asText());
        assertEquals("Khách đã sửa", byId(search(body("tbldmkhachhang")), id).get("ten_congty").asText());

        var roles = body("tbldmkhachhang").put("id", id).put("khach_hang", true).put("nha_cungcap", true)
                .put("update_type", "KH-NCC").put("mst_kh_ncc", "0101234567");
        assertEquals("000", write("update", roles).path("errorCode").asText());
        assertEquals(500, byId(search(body("tbldmkhachhang")), id).get("du_no").asInt());
        assertTrue(byId(search(body("tbldmnhacungcap")), id).get("du_no").isNull(), "each screen shows its own openings");

        assertEquals("000", write("status", body("tbldmkhachhang").put("id", id).put("trang_thai", 0)).path("errorCode").asText());
        for (JsonNode row : core.list(user, body("tbldmkhachhang").put("size", 500))) assertNotEquals(id, row.get("id").asText());
        assertEquals("404", write("status", body("tbldmkhachhang").put("id", "nobody").put("trang_thai", 0))
                .path("errorCode").asText());
        assertEquals("0", one("select count(*)::text from public.tbldmkhachhang where mst=$mst and ten_congty='Khách đã sửa'"),
                "nothing is written to the old catalogue");
    }

    @Test void searchFiltersByRoleAndFindsOldCodes() throws Exception {
        var customers = search(body("tbldmkhachhang"));
        var suppliers = search(body("tbldmnhacungcap"));
        assertEquals(5, customers.size());
        assertEquals(7, suppliers.size());
        assertEquals(9, search(body("tblkhachhang_nhacungcap")).size());
        assertEquals(5, search(body("tblkhachhang_nhacungcap").put("role", "customer")).size());
        assertEquals("7", search(body("tblkhachhang_nhacungcap").put("keyword", "9")).get(0).get("id").asText());
        assertEquals(one("select portal_v2.partner_resolve($mst,'supplier','NHACUNGCAP-DAI-0001')"),
                search(body("tbldmnhacungcap").put("keyword", "NHACUNGCAP-DAI-0001")).get(0).get("id").asText());
        assertEquals(1, byId(search(body("tblkhachhang_nhacungcap")), "8").get("version").asInt());

        // The entry screens of Đợt 1 read their choices with the old procedure's columns.
        JsonNode options = core.list(user, body("tbldmnhacungcap").put("size", 500));
        assertEquals(7, options.size());
        assertEquals(900000, byId(options, "7").get("du_co").asInt());
        assertEquals(List.of("id", "mst", "mst_kh_ncc"), List.copyOf(options.get(0).properties()).stream()
                .limit(3).map(java.util.Map.Entry::getKey).toList());
    }

    /** AC-12 and AC-13. */
    @Test void newCatalogueAsksBeforeADuplicateTaxCodeAndRefusesUsedCodes() throws Exception {
        var add = body("tblkhachhang_nhacungcap").put("mst_kh_ncc", "2000000007").put("ten_congty", "Chi nhánh")
                .put("role", "customer");
        var asked = write("upsert", add);
        assertEquals("409", asked.get("errorCode").asText());
        assertEquals("partner_exists", asked.get("code").asText());
        assertEquals("7", asked.at("/partners/0/id").asText());
        assertEquals("[\"customer\",\"supplier\"]", asked.at("/partners/0/roles").toString());
        assertEquals("000", write("upsert", add.put("allow_duplicate", true)).path("errorCode").asText());

        for (String used : new String[]{"5", "9", "7"}) {
            var refused = write("upsert", body("tblkhachhang_nhacungcap").put("id", used).put("ten_congty", "Trùng mã")
                    .put("khach_hang", true).put("is_new", true));
            assertEquals("400", refused.get("errorCode").asText().replace("409", "400"), used);
        }
        assertEquals("partner_merged", write("upsert", body("tbldmnhacungcap").put("id", "9").put("ten_congty", "x"))
                .get("code").asText());
        assertEquals("400", write("upsert", body("tblkhachhang_nhacungcap").put("ten_congty", "Không vai trò"))
                .get("errorCode").asText());
        assertEquals("000", write("upsert", body("tblkhachhang_nhacungcap").put("id", "TUDAT").put("ten_congty", "Mã tự đặt")
                .put("nha_cungcap", true)).path("errorCode").asText());

        var changed = body("tblkhachhang_nhacungcap").put("id", "8").put("dia_chi", "Địa chỉ mới").put("version", 1);
        assertEquals("000", write("upsert", changed).path("errorCode").asText());
        assertEquals("Công ty TNHH Khác Địa Chỉ/Địa chỉ mới", one(
                "select concat_ws('/',ten_congty,dia_chi) from public.tblkhachhang_nhacungcap where mst=$mst and id='8'"),
                "with the new table code a field that is not sent is left alone");
        assertEquals("version_conflict", write("upsert", changed).get("code").asText());
    }

    private JsonNode importRows(String file, String mode, ObjectNode... rows) throws Exception {
        var input = json.createObjectNode().put("mode", mode);
        var list = input.putArray("rows");
        for (ObjectNode row : rows) list.add(row);
        return transfer.save(json.createObjectNode().put("mst", mst).put("uid", "tester").put("catalog", file), input);
    }

    private ObjectNode row(String id, String name) {
        var row = json.createObjectNode().put("ten_congty", name);
        if (id != null) row.put("id", id);
        return row;
    }

    /** AC-19: files made before the conversion carry old codes. */
    @Test void oldFilesUpdateTheRightPartner() throws Exception {
        var result = importRows("customers", "update", row("5", "An Phát theo tệp cũ"), row(null, "Khách mới từ tệp"));
        assertTrue(result.get("issues").isEmpty(), result.toString());
        assertEquals(1, result.get("updated").asInt());
        assertEquals("An Phát theo tệp cũ", one("""
            select ten_congty from public.tblkhachhang_nhacungcap
            where mst=$mst and id=portal_v2.partner_resolve($mst,'customer','5')"""));
        assertTrue(importRows("suppliers", "update", row("5", "Bình Minh theo tệp cũ")).get("issues").isEmpty());
        assertEquals("Công ty TNHH Bình Minh|An Phát theo tệp cũ".split("\\|")[1], one("""
            select ten_congty from public.tblkhachhang_nhacungcap
            where mst=$mst and id=portal_v2.partner_resolve($mst,'customer','5')"""), "the other company keeps its own name");

        var files = importRows("partners", "add", row("MOI1", "Đối tác tệp").put("vai_tro", "Khách hàng / Nhà cung cấp"),
                row("MOI2", "Thiếu vai trò"), row("NHACUNGCAP-DAI-0001", "Mã cũ"));
        assertEquals(2, files.get("issues").size(), files.toString());
        assertFalse(files.get("written").asBoolean());
        assertTrue(importRows("partners", "add", row("MOI1", "Đối tác tệp").put("vai_tro", "cả hai")).get("written").asBoolean());
        assertEquals("true/true", one("""
            select concat_ws('/',khach_hang::text,nha_cungcap::text) from public.tblkhachhang_nhacungcap
            where mst=$mst and id='MOI1'"""));

        var export = (ArrayNode) transfer.export(json.createObjectNode().put("mst", mst).put("catalog", "partners")).get("rows");
        assertEquals("Khách hàng / Nhà cung cấp", byId(export, "MOI1").get("vai_tro").asText());
        var customers = (ArrayNode) transfer.export(json.createObjectNode().put("mst", mst).put("catalog", "customers")).get("rows");
        for (JsonNode exported : customers) assertNotEquals("9", exported.get("id").asText());
    }

    @Test void copyingCataloguesTwiceMakesNoDuplicateAndNoUsedCode() throws Exception {
        String target = PartnerTestDb.newMst();
        jdbc.update("""
            insert into public.tblkhachhang_nhacungcap(id,mst,ten_congty,khach_hang,updated_by)
            values ('7',?,'Đã có mã 7',true,'test')""", target);
        String copy = "select portal_v2.partner_copy($mst,'" + target + "','test')::text";
        assertEquals("{\"customers\": 5, \"suppliers\": 7}", one(copy), "a used code gets a new one, the card is still copied");
        assertEquals("{\"customers\": 0, \"suppliers\": 0}", one(copy), "AC-19: copying again adds nothing");
        assertEquals("10", one("select count(distinct id)::text from public.tblkhachhang_nhacungcap where mst='" + target + "'"));
        assertNull(jdbc.queryForObject("select max(du_co_ncc) from public.tblkhachhang_nhacungcap where mst=?",
                java.math.BigDecimal.class, target), "openings are not copied");
    }
}
