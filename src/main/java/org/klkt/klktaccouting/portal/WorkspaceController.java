package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.JsonNode;
import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.*;

@RestController
@RequestMapping("/api/portal/work/{category}")
public class WorkspaceController {
    private static final Set<String> CATEGORIES = Set.of("schedules", "reports", "connections", "policies", "imports", "reconciliations", "vouchers");
    private static final String RESULT = "item_id::text as id, title, work_date::text as date, details::text as payload, version";
    private final IDatabaseExecutor database;

    public WorkspaceController(IDatabaseExecutor database) {
        this.database = database;
    }

    public record Item(String title, LocalDate date, JsonNode details, int version) {}

    private Map<String,Object> scope(Map<String,Object> user, String category) {
        if (!CATEGORIES.contains(category)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        if (!(user.get("tax_code") instanceof String mst) || mst.isBlank() || user.get("uid") == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        var params = new LinkedHashMap<String,Object>();
        params.put("mst", mst);
        params.put("owner", user.get("uid").toString());
        params.put("category", category);
        return params;
    }

    @GetMapping
    public List<Map<String,Object>> list(@RequestAttribute("user") Map<String,Object> user, @PathVariable String category) throws SQLException {
        return database.executeQuery("select " + RESULT + " from portal_v2.work_item where mst=? and owner_id=? and category=? order by work_date desc, updated_at desc, item_id", scope(user,category));
    }

    @PutMapping("/{id}")
    public Map<String,Object> save(@RequestAttribute("user") Map<String,Object> user, @PathVariable String category,
              @PathVariable UUID id, @RequestBody Item item) throws SQLException {
        var params = scope(user,category);
        if (item.title() == null || item.title().isBlank() || item.title().length() > 180 || item.date() == null ||
                item.details() == null || !item.details().isObject() || item.details().toString().length() > 500_000 || item.version() < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        params.put("id",id);
        params.put("title",item.title().strip());
        params.put("date",item.date());
        params.put("details",item.details().toString());
        params.put("version",item.version());
        String sql = """
                with input(mst,owner_id,category,item_id,title,work_date,details,version) as (
                  values (?::text,?::text,?::text,?::uuid,?::text,?::date,?::jsonb,?::integer)
                ), inserted as (
                  insert into portal_v2.work_item(mst,owner_id,category,item_id,title,work_date,details)
                  select mst,owner_id,category,item_id,title,work_date,details from input where version=0
                  on conflict do nothing returning *
                ), updated as (
                  update portal_v2.work_item w set title=i.title,work_date=i.work_date,details=i.details,
                    version=w.version+1,updated_at=now() from input i
                  where (w.mst,w.owner_id,w.category,w.item_id,w.version)=(i.mst,i.owner_id,i.category,i.item_id,i.version)
                  returning w.*
                ) select """ + " " + RESULT + " from (select * from inserted union all select * from updated) saved";
        var saved = database.executeQuery(sql,params);
        if (saved.isEmpty()) throw new ResponseStatusException(HttpStatus.CONFLICT, "Bản ghi đã thay đổi");
        return saved.get(0);
    }

    @DeleteMapping("/{id}")
    public void remove(@RequestAttribute("user") Map<String,Object> user, @PathVariable String category,
                       @PathVariable UUID id, @RequestParam int version) throws SQLException {
        var params = scope(user,category);
        params.put("id",id);
        params.put("version",version);
        if (database.executeNonQuery("delete from portal_v2.work_item where mst=? and owner_id=? and category=? and item_id=? and version=?", params) != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
    }
}
