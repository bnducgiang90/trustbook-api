package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@ScratchDatabaseTest
class VoucherDataDatabaseTests {
    private final ObjectMapper json = new ObjectMapper();
    private Connection db;
    private final ObjectNode request = json.createObjectNode().put("mst","9900000301").put("uid","author")
            .put("year","2026").put("day","2026-01-02").put("title","B3").put("kind","phieuthutienmat");
    private final ObjectNode doc = request.putObject("payload");
    private final ObjectNode head = doc.putObject("header").put("maSoThue","0123")
            .put("email","test@example.org").put("soTaiKhoan","001").put("nganHang","Bank").put("tenDonVi","Buyer");
    private final ObjectNode line = doc.putArray("entries").addObject()
            .put("debit","111").put("credit","331").put("amount",100);

    @BeforeEach void start() throws Exception {
        String url = System.getenv("TB_TEST_JDBC_URL");
        assertTrue(url.matches("jdbc:postgresql://localhost:5433/trustbook_agent_test"));
        assertEquals("trustbook_agent",System.getenv("TB_TEST_DB_USER"));
        db = DriverManager.getConnection(url,System.getenv("TB_TEST_DB_USER"),System.getenv("TB_TEST_DB_PASSWORD"));
        db.setAutoCommit(false);
        execute("""
            insert into purchase.unit(mst,name) values ('9900000301','B3');
            insert into purchase.member(mst,uid,reviewer) values ('9900000301','author',false),('9900000301','reviewer',true);
            insert into purchase.period(mst,month,is_open) values ('9900000301','2026-01-01',true);
            insert into public.tbldmtaikhoan(mst,sohieutk,ten_tk,trang_thai,chitiet_doituong)
            values ('9900000301','111','Cash',1,0),('9900000301','331','Supplier',1,0),
                   ('9900000301','131','Customer',1,1),('9900000301','1121','Bank',1,0);
            """);
        request.put("id",UUID.randomUUID().toString());
    }

    @AfterEach void finish() throws SQLException {
        if (db != null) try (Connection connection = db) { connection.rollback(); }
    }

    private void execute(String sql) throws SQLException {
        try (Statement stmt = db.createStatement()) { stmt.execute(sql); }
    }

    private String scalar(String sql) throws SQLException {
        try (Statement stmt = db.createStatement(); ResultSet rs = stmt.executeQuery(sql)) {
            assertTrue(rs.next());
            return rs.getString(1);
        }
    }

    private ArrayNode call(String proc, ObjectNode params) throws SQLException {
        try (var stmt = db.prepareStatement("call portal_v2."+proc+"(?::text,'b3'::refcursor)")) {
            stmt.setString(1,params.toString());
            stmt.execute();
        }
        var rows = json.createArrayNode();
        try (Statement stmt = db.createStatement(); ResultSet rs = stmt.executeQuery("fetch all from b3")) {
            while (rs.next()) {
                var row = rows.addObject();
                for (int i=1;i<=rs.getMetaData().getColumnCount();i++) {
                    row.put(rs.getMetaData().getColumnLabel(i),rs.getString(i));
                }
            }
        }
        execute("close b3");
        return rows;
    }

    private String invalid(String proc, ObjectNode params) throws SQLException {
        Savepoint point = db.setSavepoint();
        SQLException error = assertThrows(SQLException.class,() -> call(proc,params));
        db.rollback(point);
        assertEquals("V0400",error.getSQLState(),error.getMessage());
        return error.getMessage().split("\n")[0];
    }

    private ObjectNode approve() throws SQLException {
        request.put("id",UUID.randomUUID().toString());
        call("review_submit_v1",request);
        var decision = request.deepCopy().put("uid","reviewer").put("action","approve").put("version",1);
        call("review_decide_v1",decision);
        return decision.put("action","post").put("version",2);
    }

    private String post() throws SQLException {
        return call("review_decide_v1",approve()).get(0).get("header_id").asText();
    }

    @Test void profilesPrioritizeOneBankPairAndPreserveTenantScope() throws Exception {
        execute("""
            insert into public.tbldmkhachhang(mst,id,mst_kh_ncc,ten_congty,tai_khoan,ngan_hang,trang_thai)
                values ('9900000301','C1','0123','Buyer','001','',1);
            insert into public.tbldmnhacungcap(mst,id,mst_kh_ncc,ten_congty,tai_khoan,ngan_hang,trang_thai)
                values ('9900000301','S1','0123','Vendor','002','Supplier',1);
            """);
        var profile = json.createObjectNode().put("mst","9900000301").put("mst_kh_ncc","0123")
                .put("table_code","tbldmkhachhang").put("id","C1").put("has_email",true)
                .put("email","test@example.org").put("sync_banks",true);
        var banks = profile.putArray("bank_accounts");
        banks.addObject().put("code","001").put("name","Bank").put("is_default",true);
        banks.addObject().put("code","002").put("name","Other");
        call("partner_profile_sync_v1",profile);
        var query = json.createObjectNode().put("view","PARTNERS").put("mst","9900000301").put("ref","0123")
                .put("search","").put("size",500).put("offset",0);
        var partner = call("read_view_v1",query).get(0);
        assertEquals("test@example.org",partner.path("email").asText());
        assertEquals("001",partner.path("bank_account").asText());
        assertEquals("",partner.path("bank").asText());
        var result = call("read_view_v1",query.put("view","PARTNER_BANKS"));
        assertEquals(2,result.size());
        assertEquals("true",result.at("/0/is_default").asText());
        assertEquals("Bank",result.at("/0/name").asText());
        assertEquals("false",result.at("/1/is_default").asText());
        assertEquals("0",call("read_view_v1",query.put("mst","9900000302")).at("/0/total").asText());
        String id = post();
        banks.removeAll();
        call("partner_profile_sync_v1",profile);
        assertEquals("TM|001|Bank|test@example.org",scalar("select concat_ws('|',hinhthuctt,so_tknh,ngan_hang,email) "
                +"from public.tblchungtu_hdr where id='"+id+"'"));
    }

    @Test void staleAndIncompleteDraftsCannotWriteBanks() throws Exception {
        var draft = request.deepCopy().put("owner","author").put("category","vouchers").put("version",0).put("date","2026-01-02");
        draft.set("details",doc);
        assertEquals("1",call("work_save_v1",draft).at("/0/version").asText());
        head.put("soTaiKhoan","002");
        assertTrue(call("work_save_v1",draft).isEmpty());
        head.put("nganHang","X".repeat(151));
        assertEquals("2",call("work_save_v1",draft.put("version",1)).at("/0/version").asText());
        assertEquals("001",scalar("select string_agg(account_number,',') from portal_v2.partner_bank_account where mst='9900000301'"));
    }

    @Test void postingRechecksDetailAndPropagatesMessage() throws Exception {
        head.remove("tenDonVi");
        assertTrue(invalid("review_submit_v1",request).contains("Người giao dịch"));
        head.put("tenDonVi","Buyer");
        ObjectNode decision = approve();
        execute("""
            update public.tbldmtaikhoan set chitiet_doituong=1 where mst='9900000301' and sohieutk='331';
            insert into public.tbldmtaikhoan_chitiet(mst,sohieutk,ma_chitiet,ten_chitiet,trang_thai)
                values ('9900000301','1121','B','Bank',1);
            """);
        var accounts = call("lookup_accounts_v1",request);
        assertEquals("account_detail",accounts.at("/1/detail_source").asText());
        assertEquals("customer",accounts.at("/2/detail_source").asText());
        assertEquals("supplier",accounts.at("/3/detail_source").asText());
        assertTrue(accounts.at("/0/detail_source").isNull());
        // A new voucher: resending the one already submitted returns the earlier answer (SPEC H1).
        request.put("id",UUID.randomUUID().toString());
        String message = invalid("review_submit_v1",request);
        assertTrue(message.endsWith("Dòng 1 · Chi tiết Có TK 331 chưa chọn nhà cung cấp."),message);
        assertEquals(message,invalid("review_decide_v1",decision));
        line.put("chiTietCo","foreign");
        execute("insert into public.tbldmnhacungcap(mst,id,mst_kh_ncc,ten_congty,trang_thai) values ('9900000302','foreign','0123','Other',1)");
        assertTrue(invalid("review_submit_v1",request).endsWith("Dòng 1 · Chi tiết Có TK 331 không hợp lệ."));
    }

    private ObjectNode stock() throws SQLException {
        execute("""
            insert into public.tbldmvattu_hanghoa(mst,sohieutk,ma_kho,ma_nhom,ma_vattu,ten_vattu,nam,trang_thai)
            values ('9900000301','156','WH','G','I','Item',2026,1),
                   ('9900000301','156','WH','OLD','I','Item',2025,1);
            """);
        doc.put("schemaVersion",3);
        return doc.putArray("stockOut").addObject().put("maKhoXuat","WH").put("maVatTu","I").put("tenVatTu","Item")
                .put("tkNhap","632").put("tkXuat","156").put("soLuong",2).put("dongHachToan",1);
    }

    @Test void groupResolutionAndWarehouseScope() throws Exception {
        var row = stock().put("dongHachToan",2);
        assertTrue(invalid("review_submit_v1",request).contains("hạch toán"));
        row.put("dongHachToan",1);
        execute("""
            insert into public.tbldmvattu_hanghoa(mst,sohieutk,ma_kho,ma_nhom,ma_vattu,ten_vattu,nam,trang_thai)
                values ('9900000301','156','WH','G2','I','Item',2026,1);
            insert into public.tbldmkhohang(mst,sohieutk,ma_kho,ten_kho,trang_thai)
                values ('9900000301','152','WH','Other',0);
            """);
        assertTrue(invalid("review_submit_v1",request).contains("Nhóm vật tư"));
        row.put("maNhom","G2");
        var inbound = row.deepCopy().put("tkNhap","156").put("tkXuat","331").put("maKhoNhap","WH").put("donGiaBan",10);
        doc.putArray("stockIn").add(inbound);
        String id = post();
        assertEquals("G2",scalar("select tk_no_ma_nhom from public.tblchungtu_dtl_nhapvattu where hdr_id='"+id+"'"));
        assertEquals("G2",scalar("select tk_co_ma_nhom from public.tblchungtu_dtl_xuatvattu where hdr_id='"+id+"'"));
        assertEquals("2",scalar("select count(*) from public.tblgiaodich_vattu where coalesce(tk_no_ma_nhom,tk_co_ma_nhom)='G2' and hdr_id='"+id+"'"));
        execute("insert into public.tbldmkhohang(mst,sohieutk,ma_kho,ten_kho,trang_thai) values ('9900000301','156','WH','Locked',0)");
        request.put("id",UUID.randomUUID().toString());
        assertTrue(invalid("review_submit_v1",request).contains("kho"));
    }

    @Test void fxAndUncostedSalesNeverInflateStockLedger() throws Exception {
        var row = stock().put("donGiaVon","1.235").put("donGiaBan","3.455");
        doc.put("currency","USD").put("rate",25000);
        String id = post();
        assertEquals("t",scalar("select don_gia=30875 and thanh_tien=61750 and don_gia_ban=86375 and thanh_tien_ban=172750 "
                +"from public.tblchungtu_dtl_xuatvattu where hdr_id='"+id+"'"));
        assertEquals("t",scalar("select don_gia=30875 and thanh_tien=61750 from public.tblgiaodich_vattu where hdr_id='"+id+"'"));
        row.remove("donGiaVon");
        id = post();
        assertEquals("t",scalar("select don_gia is null and thanh_tien=0 and thanh_tien_ban=172750 "
                +"from public.tblchungtu_dtl_xuatvattu where hdr_id='"+id+"'"));
        assertEquals("t",scalar("select thanh_tien=0 from public.tblgiaodich_vattu where hdr_id='"+id+"'"));
    }

    @Test void oldDraftUsesLegacyCostAndOnlyMatchingYearGroup() throws Exception {
        stock().put("donGiaBan",12);
        head.remove("email");
        doc.remove("schemaVersion");
        for (int version=1;version<=2;version++) {
            if (version==2) doc.put("schemaVersion",2);
            String id = post();
            assertEquals("t",scalar("select tk_co_ma_nhom='G' and don_gia=12 and thanh_tien=24 "
                    +"and don_gia_ban is null and thanh_tien_ban is null from public.tblchungtu_dtl_xuatvattu where hdr_id='"+id+"'"));
        }
    }

    private void migrate(String file) throws Exception {
        String sql = Files.readString(Path.of("src/main/resources/db",file+".sql"));
        // Let the enclosing test transaction own both DDL and fixtures.
        execute(sql.substring(sql.indexOf("BEGIN;")+6,sql.lastIndexOf("COMMIT;")));
    }

    @Test void repeatUpgradeThenRollbackPreservesAdditions() throws Exception {
        migrate("portal-voucher-data-v1");
        execute("select portal_v2.upsert_partner_bank_account('9900000301','0123','001','Bank',true)");
        migrate("portal-voucher-data-v1");
        migrate("rollback/portal-voucher-data-v1-rollback");
        assertTrue(call("lookup_accounts_v1",request).at("/0/requires_detail").isMissingNode());
        assertEquals("Bank",scalar("select bank_name from portal_v2.partner_bank_account where mst='9900000301'"));
        execute("select don_gia_ban,thanh_tien_ban from public.tblchungtu_dtl_xuatvattu limit 0");
    }
}
