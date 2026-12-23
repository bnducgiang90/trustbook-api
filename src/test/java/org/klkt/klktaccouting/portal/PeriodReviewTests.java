package org.klkt.klktaccouting.portal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.klkt.klktaccouting.controller.portal.PortalController;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Objects;
import java.util.stream.Collectors;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@EnabledIfSystemProperty(named = "review.month", matches = "[0-9]{4}-[0-9]{2}")
class PeriodReviewTests {
    @Autowired PortalController portal;
    @Autowired IDatabaseExecutor database;

    @Test void exportPeriodForIndependentSignoff() throws Exception {
        String mst = System.getProperty("review.mst", "");
        assertTrue(mst.matches("[0-9]{10}(-?[0-9]{3})?"));
        YearMonth month = YearMonth.parse(System.getProperty("review.month"));
        Path folder = Files.createDirectories(Path.of("target","period-review",mst,month.toString()));
        Map<String,List<String>> reports = Map.of(
                "trial", List.of("account","opening","debit","credit","closing"),
                "debts", List.of("account","object","debit","credit","difference"),
                "inventory", List.of("code","warehouse","opening_qty","incoming","outgoing","closing_qty"),
                "vat", List.of("kind","invoices","net","tax","gross"));
        for (var report : reports.entrySet()) {
            var fields = report.getValue();
            long rows = 0, blanks = 0;
            try (var output = Files.newBufferedWriter(folder.resolve(report.getKey()+".csv"))) {
                output.write(String.join(",", fields));
                output.newLine();
                int page = 1;
                JsonNode result;
                do {
                    result = portal.read(Map.of("tax_code",mst,"uid","period-review"),report.getKey(),month.atDay(1),month.atEndOfMonth(),"","",page++,500,"","","","","","");
                    for (var row : result.required("rows")) {
                        blanks += fields.stream().filter(f -> !row.hasNonNull(f)).count();
                        output.write(fields.stream().map(f -> csv(row.path(f).asText(""))).collect(Collectors.joining(",")));
                        output.newLine();
                        rows++;
                    }
                } while (!result.required("rows").isEmpty() && rows < result.required("total").longValue());
                assertEquals(result.required("total").longValue(), rows);
            }
            System.out.printf("REVIEW %s %s rows=%d null_fields=%d%n",month,report.getKey(),rows,blanks);
        }
        var params = new LinkedHashMap<String,Object>();
        params.put("mst",mst);
        params.put("start",month.atDay(1));
        params.put("end",month.plusMonths(1).atDay(1));
        var diagnostics = database.executeQuery("""
            with scope(mst,first_day,next_month) as (values (?::text,?::date,?::date)),
            docs as (select id from public.tblchungtu_hdr h join scope using(mst)
                     where ngay_ct>=first_day and ngay_ct<next_month),
            entries as (select hdr_id,account,sum(dr) dr,sum(cr) cr from public.tblchungtu_dtl_hachtoan d
              join scope using(mst) cross join lateral(values(d.tk_no,d.so_tien,0),(d.tk_co,0,d.so_tien)) legs(account,dr,cr)
              where ngay_ct>=first_day and ngay_ct<next_month and nullif(account,'') is not null group by hdr_id,account),
            ledger as (select hdr_id,sohieutk account,sum(so_tien_no) dr,sum(so_tien_co) cr from public.tblgiaodich_taikhoan
              join scope using(mst) where ngay_ct>=first_day and ngay_ct<next_month group by hdr_id,sohieutk)
            select (select count(*) from docs) documents,
              (select count(*) from docs h where not exists (select 1 from ledger g where g.hdr_id=h.id)) documents_without_ledger,
              (select count(*) from (select hdr_id from ledger group by hdr_id having sum(coalesce(dr,0)-coalesce(cr,0))<>0) v) unbalanced_documents,
              count(*) filter(where e.hdr_id is null or g.hdr_id is null or coalesce(e.dr,0)<>coalesce(g.dr,0)
                or coalesce(e.cr,0)<>coalesce(g.cr,0)) document_account_differences
            from entries e full join ledger g using(hdr_id,account)
            """, params);
        System.out.println("REVIEW " + month + " " + diagnostics.get(0));
    }

    private static String csv(Object value) {
        return "\"" + Objects.toString(value,"").replace("\"","\"\"") + "\"";
    }
}
