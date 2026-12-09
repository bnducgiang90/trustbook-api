package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * BA spec G14 (workbook #6, #7): duplicate checks that run before data reaches the legacy stored procedures
 * or the approval queue, so the user learns about a duplicate when entering it, not at posting time.
 */
@Component
public class CatalogGuard {
    private final JdbcTemplate db;
    public CatalogGuard(DataSource source){db=new JdbcTemplate(source);}

    /** Chart of accounts and opening balances: only a manager of the unit may change them (spec P6, Q6). */
    public static final java.util.Set<String> CHART_TABLES=java.util.Set.of("tbldmtaikhoan","tbldmtaikhoan_chitiet");
    public static final String CHART_REFUSED="Chỉ quản trị đơn vị được sửa hệ thống tài khoản và số dư đầu kỳ. Nhờ quản trị đơn vị thực hiện.";

    /**
     * A unit carried over from the older system may have no manager yet; its own users keep editing as before
     * until an operator names the first manager.
     */
    public boolean mayEditChart(java.util.Map<String,Object> user){
        if(user==null || user.get("tax_code")==null)return false;
        String mst=user.get("tax_code").toString(),uid=Objects.toString(user.get("uid"),"");
        return Boolean.TRUE.equals(db.queryForObject("""
            select not exists(select from portal_v2.unit_access where mst=? and role='manager')
                or exists(select from portal_v2.unit_access where mst=? and user_id=? and role='manager')
            """,Boolean.class,mst,mst,uid));
    }

    /**
     * Asset code must be unique among active cards of one accounting unit (workbook: "mã 01 dùng cho 4 tài sản").
     * Applies to new cards only: tbldmtaisan has no surrogate id, and an edit keeps its own code.
     */
    public boolean assetCodeTaken(String mst,String code,Object id){
        if(id!=null && !id.toString().isBlank())return false;
        if(mst==null || mst.isBlank() || code==null || code.isBlank() || "null".equals(code))return false;
        return Boolean.TRUE.equals(db.queryForObject("""
            select exists(select from public.tbldmtaisan where mst=? and upper(btrim(ma_taisan))=upper(btrim(?)) and trang_thai=1)
            """,Boolean.class,mst,code));
    }

    /**
     * An invoice line (seller or buyer tax code, series, number, year) may appear once per unit,
     * across posted vouchers and vouchers still in the approval queue.
     */
    public void invoicesUnique(String mst,UUID voucher,JsonNode payload){
        String fallbackSeries=payload.path("invoice").path("series").asText("");
        for(String tab:List.of("invoiceIn","invoiceOut")){
            String table="invoiceIn".equals(tab)?"tblchungtu_dtl_hoadon":"tblchungtu_dtl_hoadon_banra";
            for(JsonNode line:payload.path(tab)){
                String number=line.path("soHoaDon").asText("").trim(),tax=line.path("maSoThue").asText("").trim();
                String series=line.path("kyHieu").asText("").trim();
                if(series.isEmpty())series=fallbackSeries;
                String day=line.path("ngayHoaDon").asText("");
                if(number.isEmpty() || tax.isEmpty())continue; // post_voucher reports the missing fields
                boolean posted=Boolean.TRUE.equals(db.queryForObject("""
                    select exists(select from public.%s where mst=? and mst_nguoi_muaban=? and upper(coalesce(kyhieu_hoadon,''))=upper(?)
                      and so_hoadon=? and (portal_v2.voucher_day(?) is null or extract(year from ngay_hoadon)=extract(year from portal_v2.voucher_day(?))))
                    """.formatted(table),Boolean.class,mst,tax,series,number,day,day));
                if(posted)throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Hóa đơn ký hiệu "+series+" số "+number+" của MST "+tax+" đã có trong sổ.");
                var queued=db.queryForList("""
                    select v.title from portal_v2.voucher_review v cross join lateral jsonb_array_elements(coalesce(v.payload->?,'[]'::jsonb)) x
                    where v.mst=? and v.id<>? and v.state in ('pending','approved','returned')
                      and x->>'soHoaDon'=? and x->>'maSoThue'=? and upper(coalesce(nullif(x->>'kyHieu',''),v.payload#>>'{invoice,series}',''))=upper(?)
                    limit 1
                    """,String.class,tab,mst,voucher,number,tax,series);
                if(!queued.isEmpty())throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Hóa đơn ký hiệu "+series+" số "+number+" đang nằm trong chứng từ chờ duyệt \""+Objects.toString(queued.get(0),"")+"\".");
            }
        }
    }
}
