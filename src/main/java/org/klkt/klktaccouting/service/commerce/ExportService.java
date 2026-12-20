package org.klkt.klktaccouting.service.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.repository.commerce.BookRepository;
import org.klkt.klktaccouting.repository.commerce.TrialRepository;
import org.klkt.klktaccouting.service.portal.BookAccessService;
import org.klkt.klktaccouting.web.export.BookArchive;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.io.IOException;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional(readOnly=true,rollbackFor=Exception.class)
public class ExportService {
    private final BookRepository repository;
    private final TrialRepository trials;
    private final BookAccessService access;
    private final BookArchive archive;

    // Each relation is scoped by its own MST. Exclude login credentials and service keys.
    private static final List<String> RELATIONS=List.of("commerce.unit","commerce.cash_entry","commerce.household_due","public.tbldmtaikhoan",
        "public.tbldmtaikhoan_chitiet","public.tbldmkhachhang","public.tbldmvattu_hanghoa","public.tblchungtu_hdr",
        "public.tblchungtu_dtl_hachtoan","public.tblchungtu_dtl_nhapvattu","public.tblchungtu_dtl_hoadon",
        "public.tblchungtu_dtl_hoadon_banra","public.tblgiaodich_taikhoan","public.tblgiaodich_vattu",
        "public.tblchungtu_dtl_xuatvattu","public.tbldmtaisan","public.tbldmchiphi_tratruoc","public.tblchungtu_dtl_tangtaisan",
        "public.tblchungtu_dtl_giamtaisan","public.tblchungtu_dtl_khaohao","public.tbldmnhacungcap","public.tblkhachhang_nhacungcap","portal_v2.partner_alias","portal_v2.partner_merge","portal_v2.voucher_review",
        "portal_v2.invoice_inbox","portal_v2.work_item","purchase.receipt","purchase.payment",
        "public.tbldmcanbo_141","portal_v2.partner_bank_account",
        "portal_v2.voucher_reopen_snapshot","portal_v2.item_group","portal_v2.item","portal_v2.item_account",
        "portal_v2.item_opening","portal_v2.stock_method","portal_v2.cost_run","portal_v2.cost_result",
        "portal_v2.renumber_run","portal_v2.renumber_line");

    public JsonNode authorize(JsonNode params) throws SQLException {
        if (repository.manager(params).isEmpty()) throw new SQLException("Forbidden book","TB403");
        var status=access.book(params);
        if (status.has("error")) throw new SQLException(status.required("error").asText(),"TB413");
        JsonNode trialInfo = trials.status(params).path(0).path("info");
        if (trialInfo.path("trial").asBoolean(false) && !trialInfo.path("canExport").asBoolean(false)) {
            throw new SQLException("Đã hết thời hạn xuất dữ liệu dùng thử.","V0403");
        }
        return status;
    }

    // Physical row positions are valid only within this one repeatable-read snapshot.
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ,rollbackFor=Exception.class)
    public JsonNode export(JsonNode params) throws SQLException, IOException {
        var result=authorize(params);
        JsonNode trialInfo = trials.status(params).path(0).path("info");
        boolean isTrial = trialInfo.path("trial").asBoolean(false);
        ObjectNode manifest = JsonNodeFactory.instance.objectNode()
                .put("format", "trustbook-ndjson-v2")
                .put("mst", params.path("mst").asText())
                .put("workspace", params.path("wid").asText())
                .put("exportedAt", Instant.now().toString())
                .put("trial", isTrial);
        if (isTrial) manifest.put("watermark", "Bản dùng thử");
        else manifest.putNull("watermark");
        var tables = manifest.putArray("relations");
        RELATIONS.forEach(tables::add);
        archive.manifest(manifest);
        for (String table : RELATIONS) {
            archive.entry(table);
            ObjectNode query=params.deepCopy();
            query.put("relation",table);
            while (true) {
                var rows=repository.export(query);
                archive.write(rows);
                if (rows.size()<500) break;
                query.set("after",rows.get(rows.size()-1).required("position"));
            }
        }
        return result;
    }
}
