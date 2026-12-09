package org.klkt.klktaccouting.commerce;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.net.URI;
import java.util.*;

@RestController
@RequestMapping("/api/commerce")
public class CommercePartners {
    private final JdbcTemplate db;
    private final RestClient partner;
    private final String gatewayHost;

    public CommercePartners(DataSource source,@Value("${TRUSTBOOK_ADAPTER_URL:}") String url,
                            @Value("${TRUSTBOOK_ADAPTER_TOKEN:}") String token,@Value("${TRUSTBOOK_GATEWAY_HOST:}") String gatewayHost){
        db=new JdbcTemplate(source);this.gatewayHost=gatewayHost;
        var factory=new SimpleClientHttpRequestFactory();factory.setConnectTimeout(3000);factory.setReadTimeout(8000);
        partner=url.isBlank() || token.isBlank()?null:RestClient.builder().requestFactory(factory).baseUrl(url)
            .defaultHeader(HttpHeaders.AUTHORIZATION,"Bearer "+token).build();
    }
    public record TaxRecord(String taxCode,String name,String address,String status){}
    public record GatewaySession(String url){}
    @GetMapping("/tax/{tax}")
    public Object lookup(@PathVariable String tax){
        if(!tax.matches("\\d{10}(-?\\d{3})?"))throw CommerceService.bad("MST cần 10 hoặc 13 chữ số.");
        var record=find(tax);
        return record==null?Map.of("found",false):Map.of("found",true,"record",record);
    }
    /** The registry record of an MST, or null when the registry is not connected, unavailable or has no record. */
    public TaxRecord find(String tax){
        String normalized=tax.replace("-","");
        if(normalized.length()==13)normalized=normalized.substring(0,10)+"-"+normalized.substring(10);
        if(partner!=null)try {
            var record=partner.get().uri("/tax/{mst}",normalized).retrieve().body(TaxRecord.class);
            if(record!=null && normalized.equals(record.taxCode()) && record.name()!=null)return record;
        } catch(RestClientException ignored) { /* An unavailable registry must allow manual entry. */ }
        return null;
    }
    @GetMapping("/channels")
    public Object channels(){return Map.of("gateway",partner!=null && !gatewayHost.isBlank());}
    @PostMapping("/workspaces/{wid}/orders/{id}/gateway")
    public GatewaySession checkout(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid,@PathVariable UUID id){
        var orders=db.queryForList("""
            select o.id,o.total-o.allocated as amount,o.transfer_code as reference,o.expires from commerce.orders o
            join commerce.membership m on m.workspace=o.workspace where o.id=? and o.workspace=? and m.user_id=?
            and m.role in ('owner','billing') and o.state='pending' and o.expires>now()
            """,id,wid,user.get("uid"));
        if(orders.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        if(partner==null || gatewayHost.isBlank())throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        var result=partner.post().uri("/checkout").header("Idempotency-Key",id+"-"+orders.get(0).get("amount"))
            .body(orders.get(0)).retrieve().body(GatewaySession.class);
        if(result==null || result.url()==null)throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
        URI uri=URI.create(result.url());
        if(!"https".equalsIgnoreCase(uri.getScheme()) || !gatewayHost.equalsIgnoreCase(uri.getHost()) || uri.getUserInfo()!=null)
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
        return result;
    }
}
