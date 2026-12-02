package org.klkt.klktaccouting.portal;

import org.klkt.klktaccouting.core.database.rdbms.IDatabaseExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.*;

@RestController
public class InvoiceConnections {
    private final IDatabaseExecutor database;
    private final InvoiceReceiptService receipts;
    private final SecureRandom random = new SecureRandom();

    public InvoiceConnections(IDatabaseExecutor database, InvoiceReceiptService receipts) {
        this.database=database;
        this.receipts = receipts;
    }

    private String digest(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    @GetMapping("/api/portal/connections/list")
    public List<Map<String,Object>> list(@RequestAttribute("user") Map<String,Object> user) throws SQLException {
        return database.executeQuery("""
                select id::text,title,expires_at::date::text as expiry,last_received::text,received,
                  case when revoked then 'Đã thu hồi' when expires_at<=now() then 'Hết hạn' else 'Đang nhận' end status
                from portal_v2.invoice_connection where mst=? order by title,id
                """,Map.of("mst",PortalActor.from(user).mst()));
    }

    public record Connection(String title,int days) {}

    @PostMapping("/api/portal/connections/keys")
    public Map<String,String> create(@RequestAttribute("user") Map<String,Object> user,@RequestBody Connection input) throws SQLException {
        if(input.title()==null || input.title().isBlank() || input.title().length()>160 || input.days()<1 || input.days()>365)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        byte[] bytes=new byte[32];
        random.nextBytes(bytes);
        String token=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        var params=PortalActor.from(user).parameters();
        params.put("id",UUID.randomUUID());params.put("name",input.title().strip());params.put("digest",digest(token));params.put("days",input.days());
        int count=database.executeNonQuery("""
                with s(mst,uid,id,name,digest,days) as (values(?::text,?::text,?::uuid,?::text,?::text,?::int))
                insert into portal_v2.invoice_connection(id,mst,title,digest,owner_id,expires_at)
                select s.id,s.mst,s.name,s.digest,s.uid,now()+s.days*interval '1 day' from s
                join portal_v2.unit_access a on a.mst=s.mst and a.user_id=s.uid and a.role='manager'
                """,params);
        if(count==0) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return Map.of("key",token);
    }

    @DeleteMapping("/api/portal/connections/keys/{id}")
    public void revoke(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID id) throws SQLException {
        var params=PortalActor.from(user).parameters();params.put("id",id);
        int count=database.executeNonQuery("""
                with s(mst,uid,id) as (values(?::text,?::text,?::uuid))
                update portal_v2.invoice_connection c set revoked=true from s join portal_v2.unit_access a
                on a.mst=s.mst and a.user_id=s.uid and a.role='manager' where c.mst=s.mst and c.id=s.id
                """,params);
        if(count==0) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }

    @PostMapping("/api/integrations/invoices")
    public Map<String,Boolean> receive(@RequestHeader(value="Authorization",defaultValue="") String auth,
                                      @RequestBody IncomingInvoice invoice) throws SQLException {
        if(!auth.matches("Bearer [A-Za-z0-9_-]{43}")) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        boolean created = receipts.receiveFromConnection(digest(auth.substring(7)), invoice);
        return Map.of("created", created);
    }
}
