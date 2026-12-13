package org.klkt.klktaccouting.service.commerce;

import com.fasterxml.jackson.databind.JsonNode;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.klkt.klktaccouting.service.commerce.OpeningService;
import org.klkt.klktaccouting.service.commerce.SettlementService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import java.util.UUID;

@org.springframework.stereotype.Service
public class ProvisioningService {
    private static final Logger LOG=LoggerFactory.getLogger(ProvisioningService.class);
    private final ObjectMapper mapper;
    private final SettlementService commerce;
    private final OpeningService books;
    private final int exportDays;
    public ProvisioningService(ObjectMapper mapper,SettlementService commerce,OpeningService books,@Value("${TRUSTBOOK_EXPORT_DAYS:30}") int exportDays){
        this.mapper=mapper;this.commerce=commerce;this.books=books;this.exportDays=exportDays;
    }
    public JsonNode retry(JsonNode scope) throws java.sql.SQLException {
        var params=mapper.createObjectNode().put("days",exportDays);
        for (var row : commerce.reminders(params)) tryActivate(UUID.fromString(row.required("id").asText()));
        for (var row : commerce.books(params)) {
            UUID id=UUID.fromString(row.required("order_id").asText());
            try {books.settle(mapper.createObjectNode().put("id",id.toString()));}
            catch(java.sql.SQLException | RuntimeException error){LOG.warn("Book request after payment of order {} ({})",id,error.getClass().getSimpleName());}
        }
        return mapper.nullNode();
    }

    @org.springframework.transaction.annotation.Transactional(propagation=org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public JsonNode afterReceipt(JsonNode input) {
        String source=input.required("source").asText(),ref=input.required("reference").asText();
        var params=mapper.createObjectNode().put("source",source.strip()).put("reference",ref.strip());
        for (var row : commerce.allocated(params)) tryActivate(UUID.fromString(row.required("order_id").asText()));
        return mapper.nullNode();
    }

    private void tryActivate(UUID id){
        try {commerce.activate(mapper.createObjectNode().put("id",id.toString()));}
        catch(RuntimeException error){LOG.warn("Pending activation for paid order {} ({})",id,error.getClass().getSimpleName());return;}
        // Spec P3: a book request placed with the order opens, or joins the legal queue, once the plan is active.
        try {books.settle(mapper.createObjectNode().put("id",id.toString()));}
        catch(java.sql.SQLException | RuntimeException error){LOG.warn("Book request after payment of order {} ({})",id,error.getClass().getSimpleName());}
    }
}
