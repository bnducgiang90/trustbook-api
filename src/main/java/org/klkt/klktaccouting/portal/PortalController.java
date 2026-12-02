package org.klkt.klktaccouting.portal;

import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.sql.SQLException;
import java.time.LocalDate;
import java.util.*;

@RestController
@RequestMapping("/api/portal")
public class PortalController {
    private final IDatabaseExecutor database;

    public PortalController(IDatabaseExecutor database) {
        this.database = database;
    }

    public record Page(String mst, LocalDate from, LocalDate to, long total, List<Map<String, Object>> rows) {}

    @GetMapping("/{view}")
    public Page read(@RequestAttribute("user") Map<String, Object> user, @PathVariable String view,
                     @RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to,
                     @RequestParam(defaultValue = "") String search, @RequestParam(defaultValue = "") String ref,
                     @RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "25") int size) throws SQLException {
        if (!(user.get("tax_code") instanceof String mst) || mst.isBlank()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        PortalView source;
        try {
            source = PortalView.valueOf(view.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        String selectedYear = Objects.toString(user.get("financialYear"), "");
        int year = selectedYear.matches("[1-9][0-9]{3}") ? Integer.parseInt(selectedYear) : LocalDate.now().getYear();
        if (from == null) from = LocalDate.of(year, 1, 1);
        if (to == null) to = LocalDate.of(year, 12, 31);
        if (from.isAfter(to) || page < 1 || size < 1 || size > 500 || search.length() > 250 || ref.length() > 150) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("mst", mst);
        params.put("from", from);
        params.put("to", to);
        params.put("ref", ref);
        params.put("search", search.strip());
        params.put("limit", size);
        params.put("offset", ((long) page - 1) * size);
        String sql = """
                with scope(mst,start_date,end_date,ref) as (values (?::text,?::date,?::date,?::text)),
                records as (
                """ + source.query + """
                ), filtered as (
                  select r.* from records r where strpos(lower(r::text),lower(?)) > 0
                ), batch as (
                  select * from filtered f order by
                """ + source.order + ", f::text limit ? offset ?) " + """
                select (select count(*) from filtered) as total, b.*
                from (values(1)) as single(n) left join batch b on true
                order by """ + " " + source.order + ", b::text";
        List<Map<String, Object>> records = database.executeQuery(sql, params);
        long total = ((Number) records.get(0).get("total")).longValue();
        boolean empty = ((long) page - 1) * size >= total;
        records.forEach(row -> row.remove("total"));
        return new Page(mst, from, to, total, empty ? List.of() : records);
    }
}
