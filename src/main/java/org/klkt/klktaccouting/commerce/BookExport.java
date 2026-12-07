package org.klkt.klktaccouting.commerce;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import javax.sql.DataSource;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

@RestController
public class BookExport {
    private final JdbcTemplate db;
    private final SubscriptionAccess access;
    public BookExport(DataSource source,SubscriptionAccess access){db=new JdbcTemplate(source);db.setFetchSize(500);this.access=access;}
    // Each relation is scoped by its own MST. Exclude login credentials and service keys.
    private static final List<String> RELATIONS=List.of("commerce.unit","commerce.cash_entry","commerce.household_due","public.tbldmtaikhoan",
        "public.tbldmtaikhoan_chitiet","public.tbldmkhachhang","public.tbldmvattu_hanghoa","public.tblchungtu_hdr",
        "public.tblchungtu_dtl_hachtoan","public.tblchungtu_dtl_nhapvattu","public.tblchungtu_dtl_hoadon",
        "public.tblchungtu_dtl_hoadon_banra","public.tblgiaodich_taikhoan","public.tblgiaodich_vattu",
        "public.tblchungtu_dtl_xuatvattu","public.tbldmtaisan","public.tbldmchiphi_tratruoc","public.tblchungtu_dtl_tangtaisan",
        "public.tblchungtu_dtl_giamtaisan","public.tblchungtu_dtl_khaohao","public.tbldmnhacungcap","portal_v2.voucher_review",
        "portal_v2.invoice_inbox","portal_v2.work_item","purchase.receipt");
    @Transactional(readOnly=true)
    @GetMapping("/api/commerce/workspaces/{wid}/units/{mst}/export")
    public void export(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid,@PathVariable String mst,
                       HttpServletResponse res) throws IOException {
        if(db.queryForList("""
            select 1 from commerce.unit u join portal_v2.unit_access a on a.mst=u.mst and a.role='manager'
            where u.workspace=? and u.mst=? and a.user_id=?
            """,wid,mst,user.get("uid")).isEmpty())throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        access.check(mst,false);
        res.setContentType("application/zip");res.setHeader("Content-Disposition","attachment; filename=TrustBook-"+mst+".zip");
        try(var zip=new ZipOutputStream(res.getOutputStream())){
            for(String table:RELATIONS) {
                zip.putNextEntry(new ZipEntry(table+".ndjson"));
                String filter=table.equals("portal_v2.work_item")?" and category in ('reports','vouchers','reconciliations','schedules')":"";
                db.query("select row_to_json(t)::text from "+table+" t where mst=?"+filter, (RowCallbackHandler)rs->{
                    try{zip.write(rs.getString(1).getBytes(StandardCharsets.UTF_8));zip.write('\n');}
                    catch(IOException e){throw new UncheckedIOException(e);}
                },mst);
                zip.closeEntry();
            }
            zip.putNextEntry(new ZipEntry("purchase.payment.ndjson"));
            db.query("select row_to_json(p)::text from purchase.payment p join purchase.receipt r on r.id=p.receipt where r.mst=?", (RowCallbackHandler)rs->{
                try{zip.write(rs.getString(1).getBytes(StandardCharsets.UTF_8));zip.write('\n');}catch(IOException e){throw new UncheckedIOException(e);}
            },mst);
            zip.closeEntry();
        }
    }
}
