package org.klkt.klktaccouting.commerce;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

@RestController
@RequestMapping("/api/commerce")
public class CommerceController {
    private final CommerceService service;
    private final String settlementKey;
    private final Provisioning provisioning;
    private final int exportDays;
    public CommerceController(CommerceService service,Provisioning provisioning,@Value("${TRUSTBOOK_SETTLEMENT_KEY:}") String settlementKey,
                              @Value("${TRUSTBOOK_EXPORT_DAYS:30}") int exportDays) {
        this.service=service;
        this.provisioning=provisioning;
        this.settlementKey=settlementKey;
        this.exportDays=exportDays;
    }
    @GetMapping("/pending")
    public Object pending(@RequestAttribute("user") Map<String,Object> user){return service.pendingOrders(uid(user));}
    @GetMapping("/unit-status")
    public Object unitStatus(@RequestAttribute("user") Map<String,Object> user,@RequestParam String mst){return service.unitStatus(uid(user),mst,exportDays);}
    @GetMapping("/terms/{version}")
    public Object terms(@PathVariable String version){return service.terms(version);}
    private String uid(Map<String,Object> user) {
        if(user.get("uid")==null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return user.get("uid").toString();
    }
    @GetMapping("/catalog")
    public Object catalog(){return service.catalog();}
    @GetMapping("/workspaces")
    public Object spaces(@RequestAttribute("user") Map<String,Object> user){return service.spaces(uid(user));}
    public record NewSpace(String name) {}
    @PostMapping("/workspaces")
    public Object create(@RequestAttribute("user") Map<String,Object> user,@RequestBody NewSpace input){
        return Map.of("id",service.createSpace(uid(user),input.name()));
    }
    @GetMapping("/workspaces/{wid}")
    public Object billing(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid){
        return service.billing(wid,uid(user));
    }
    // R8.3: notices up to now count as read for this user.
    @PostMapping("/workspaces/{wid}/notices/read")
    public Object read(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid){
        return service.markRead(wid,uid(user));
    }
    @PostMapping("/workspaces/{wid}/orders")
    public Object place(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid,@RequestBody CommerceService.Checkout input){
        return service.place(wid,uid(user),input);
    }
    @DeleteMapping("/workspaces/{wid}/orders/{id}")
    public void cancel(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid,@PathVariable UUID id){
        service.cancel(wid,uid(user),id);
    }
    @PostMapping("/workspaces/{wid}/units")
    public void unit(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid,@RequestBody CommerceService.Setup input){
        service.setup(wid,uid(user),input);
    }
    // Inbound adapter for an authenticated bank/gateway reconciler. Never distribute its key to web clients.
    @PostMapping("/settlements")
    public Object settled(@RequestHeader(value="X-Settlement-Key",defaultValue="") String key,@RequestBody CommerceService.Receipt input){
        if(settlementKey.length()<32 || !MessageDigest.isEqual(key.getBytes(StandardCharsets.UTF_8),settlementKey.getBytes(StandardCharsets.UTF_8)))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        String state=service.receive(input);
        if("allocated".equals(state))provisioning.afterReceipt(input.source(),input.reference());
        return Map.of("state",state);
    }
}
