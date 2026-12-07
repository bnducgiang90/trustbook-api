package org.klkt.klktaccouting.portal;

import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.sql.SQLException;
import java.time.LocalDate;
import java.nio.charset.StandardCharsets;
import java.util.*;

@RestController
@RequestMapping("/api/portal")
public class PortalOperations {
    private final IDatabaseExecutor database;
    private final InvoiceReceiptService receipts;

    public PortalOperations(IDatabaseExecutor database, InvoiceReceiptService receipts) {
        this.database = database;
        this.receipts = receipts;
    }

    private static boolean invalid(String value, int max) { return value == null || value.isBlank() || value.length() > max; }

    @PostMapping("/inbox/import")
    public Map<String, Boolean> receive(@RequestAttribute("user") Map<String, Object> user,
                                        @RequestBody IncomingInvoice invoice) throws SQLException {
        return Map.of("created", receipts.receive(PortalActor.from(user), invoice));
    }

    public record ShareRequest(UUID reportId, LocalDate validUntil,String recipientEmail) {}

    public record InvoiceKey(String seller,String series,String form,String number) {}
    @PostMapping("/inbox/draft")
    public Map<String,String> prepareVoucher(@RequestAttribute("user") Map<String,Object> user,@RequestBody InvoiceKey key) throws SQLException {
        var p=PortalActor.from(user).parameters();
        if (invalid(key.seller(),20) || invalid(key.series(),30) || invalid(key.form(),20) || invalid(key.number(),30))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        p.put("seller",key.seller());p.put("series",key.series());p.put("form",key.form());p.put("number",key.number());
        String identity=String.join("\u0000",p.values().stream().map(Object::toString).toList());
        UUID id=UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8));
        p.put("id",id);
        var result=database.executeQuery("""
                with s(mst,uid,seller,series,form,number,id) as (values(?::text,?::text,?::text,?::text,?::text,?::text,?::uuid)),
                invoice as (select i.*,s.uid,s.id from s join portal_v2.invoice_inbox i using(mst,seller,series,form,number)),
                created as (insert into portal_v2.work_item(mst,owner_id,category,item_id,title,work_date,details)
                  select mst,uid,'vouchers',id,'Hóa đơn '||series||' · '||number,invoice_date,
                    jsonb_build_object('kind',case when seller=mst then 'Bán hàng thu tiền sau' else 'Chứng từ ghi sổ' end,
                      'partner',partner,'invoice',jsonb_build_object('series',series,'number',number,'seller',seller,'buyer',buyer,'currency',currency,'gross',gross::text,'form',form,'lines',lines),
                      case when seller=mst then 'invoiceOut' else 'invoiceIn' end,jsonb_build_array(jsonb_build_object(
                        'kyHieu',series,'mauHoaDon',form,'soHoaDon',number,'ngayHoaDon',to_char(invoice_date,'DD/MM/YYYY'),
                        'maSoThue',case when seller=mst then buyer else seller end,'nguoiMuaBan',partner,
                        'tienHang',replace(trim_scale(net)::text,'.',','),'tienThue',replace(trim_scale(tax)::text,'.',','),'tongTien',replace(trim_scale(gross)::text,'.',','))),
                      'entries',jsonb_build_array(jsonb_build_object('debit','','credit','','amount',case when currency='VND' then gross::text else '' end,'memo','')))
                  from invoice on conflict do nothing)
                select id::text from invoice
                """,p);
        if(result.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return Map.of("id",id.toString());
    }

    @PostMapping("/shares")
    public Map<String,Object> share(@RequestAttribute("user") Map<String,Object> user,@RequestBody ShareRequest input) throws SQLException {
        var params=PortalActor.from(user).parameters();
        if (input.reportId()==null || input.validUntil()==null || input.validUntil().isBefore(LocalDate.now()) ||
            input.validUntil().isAfter(LocalDate.now().plusDays(90))) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        params.put("id",UUID.randomUUID()); params.put("report",input.reportId()); params.put("expiry",input.validUntil());
        params.put("email",Objects.toString(input.recipientEmail(),"").strip().toLowerCase(java.util.Locale.ROOT));
        var rows=database.executeQuery("""
                with input(mst,owner,id,report,expiry,email) as (values(?::text,?::text,?::uuid,?::uuid,?::date,?::text)),
                recipient as (select u.u_id from input i join public.k_users u on lower(u.email)=i.email
                   where exists(select 1 from portal_v2.unit_access a where a.user_id=u.u_id and a.mst=i.mst)
                   or exists(select 1 from public.k_orgs k where k.u_id=u.org_u_id and k.tax_code=i.mst))
                insert into portal_v2.report_share(id,mst,owner_id,report_id,title,details,valid_until,recipient_id)
                select i.id,w.mst,w.owner_id,w.item_id,w.title,w.details,i.expiry,(select u_id from recipient)
                from portal_v2.work_item w join input i on w.mst=i.mst and w.owner_id=i.owner and w.item_id=i.report
                where w.category='reports' and ((i.email<>'' and (select count(*) from recipient)=1) or
                  (i.email='' and not exists(select 1 from commerce.unit u join commerce.workspace ws on ws.id=u.workspace
                     where u.mst=i.mst and ws.plan='Partner')))
                returning id::text,title,valid_until::text
                """,params);
        if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return rows.get(0);
    }

    @GetMapping("/shares/mine")
    public List<Map<String,Object>> shares(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        return database.executeQuery("select id::text,title,valid_until::text from portal_v2.report_share where mst=? and owner_id=? and not revoked order by created_at desc",PortalActor.from(user).parameters());
    }

    @GetMapping("/shares/{id}")
    public Map<String,Object> shared(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id) throws SQLException {
        var params=new LinkedHashMap<String,Object>();
        params.put("mst",PortalActor.from(user).parameters().get("mst")); params.put("id",id);
        params.put("viewer",user.get("uid"));
        var rows=database.executeQuery("select title,details::text as payload,valid_until::text from portal_v2.report_share where mst=? and id=? and not revoked and valid_until>=current_date and (recipient_id is null or ? in (recipient_id,owner_id))",params);
        if(rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return rows.get(0);
    }

    @DeleteMapping("/shares/{id}")
    public void revoke(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id) throws SQLException {
        var params=PortalActor.from(user).parameters(); params.put("id",id);
        database.executeNonQuery("delete from portal_v2.report_share where mst=? and owner_id=? and id=?",params);
    }
}
