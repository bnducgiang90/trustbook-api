package org.klkt.klktaccouting.service.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.repository.commerce.BillingRepository;
import org.klkt.klktaccouting.repository.commerce.PaymentRepository;
import org.klkt.klktaccouting.repository.commerce.TrialRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.sql.SQLException;
import java.util.*;

@Service
@Transactional(rollbackFor=SQLException.class)
public class BillingService {
    private final BillingRepository repository;
    private final PaymentRepository payments;
    private final TrialRepository trials;
    private final ObjectMapper mapper;
    private final int exportDays;

    public BillingService(BillingRepository repository,PaymentRepository payments,TrialRepository trials,ObjectMapper mapper,
                          @Value("${TRUSTBOOK_EXPORT_DAYS:30}") int exportDays) {
        this.repository=repository;
        this.payments=payments;
        this.trials=trials;
        this.mapper=mapper;
        this.exportDays=exportDays;
    }

    private ObjectNode checked(JsonNode input,String key,int max) throws SQLException {
        String value=input.path(key).asText("");
        if (value.isBlank() || value.length()>max) throw new SQLException("Kiểm tra trường bắt buộc.","TB400");
        ObjectNode params=input.deepCopy();
        return params.put(key,value.strip());
    }

    public JsonNode catalog(JsonNode params) throws SQLException {
        return repository.catalog(params);
    }

    public JsonNode spaces(JsonNode params) throws SQLException {
        return repository.spaces(params);
    }

    public JsonNode pending(JsonNode params) throws SQLException {
        return repository.pending(params);
    }

    public JsonNode terms(JsonNode input) throws SQLException {
        var result=repository.terms(checked(input,"version",60));
        if (result.isEmpty()) throw new SQLException("Missing terms","TB404");
        return result.get(0);
    }

    public JsonNode status(JsonNode input) throws SQLException {
        var row=repository.status(checked(input,"mst",20)).path(0);
        var result=mapper.createObjectNode().put("managed",!row.isMissingNode());
        if (!row.isMissingNode()) {
            for (String key:List.of("workspace","plan","ends")) result.set(key,row.get(key));
            result.put("canBill",Set.of("owner","billing").contains(row.path("role").asText("")));
            result.put("exportDays",exportDays);
            boolean isTrial = row.path("trial").asBoolean(false);
            result.put("trial", isTrial);
            JsonNode info = row.path("trial_info");
            if (isTrial && info.isObject()) {
                result.set("trialInfo", memberSummary(info));
            }
        }
        return result;
    }

    private ObjectNode memberSummary(JsonNode info) {
        ObjectNode summary = mapper.createObjectNode();
        for (String key : List.of("state", "daysRemaining", "milestones", "canWrite", "canExport", "watermark", "simulationOnly")) {
            if (info.has(key)) summary.set(key, info.get(key));
        }
        return summary;
    }

    public JsonNode create(JsonNode input) throws SQLException {
        return repository.create(checked(input,"name",150).put("wid",UUID.randomUUID().toString())).get(0);
    }

    private void authorize(JsonNode input,boolean write) throws SQLException {
        ObjectNode params=input.deepCopy();
        var row=payments.scope(params.put("write",write)).path(0);
        if (row.isMissingNode()) throw new SQLException("Missing workspace","TB404");
        String role=row.required("role").asText();
        if (!Set.of("owner","billing").contains(role) && (write || !"viewer".equals(role))) {
            throw new SQLException("Forbidden workspace","TB403");
        }
    }

    public JsonNode mark(JsonNode params) throws SQLException {
        authorize(params,false);
        return repository.mark(params).get(0);
    }

    public JsonNode cancel(JsonNode params) throws SQLException {
        authorize(params,true);
        repository.expire(params);
        var result=repository.cancel(params).get(0);
        if (!result.required("cancelled").asBoolean()) throw new SQLException("Chỉ hủy được đơn chờ chưa nhận tiền.","TB409");
        return result;
    }

    public JsonNode billing(JsonNode params) throws SQLException {
        var member=repository.member(params).path(0);
        if (member.isMissingNode()) throw new SQLException("Missing membership","TB404");
        var result=mapper.createObjectNode();
        result.set("units",repository.units(params));
        // F-04 (R3-07/R3-08): Expose trial boolean & scope-appropriate trialInfo BEFORE early member return!
        JsonNode trialStatus = trials.status(params).path(0).path("info");
        boolean isTrial = trialStatus.path("trial").asBoolean(false);
        result.put("trial", isTrial);
        if ("member".equals(member.path("role").asText())) {
            if (isTrial && trialStatus.isObject()) result.set("trialInfo", memberSummary(trialStatus));
            result.putArray("payments");
            result.putArray("orders");
            return result;
        }
        if (isTrial && trialStatus.isObject()) result.set("trialInfo", trialStatus);
        repository.expire(params);
        result.set("orders",repository.orders(params));
        result.set("payments",repository.payments(params));
        result.set("usage",repository.usage(params).get(0));
        result.set("requests",repository.requests(params));
        result.set("amendments",repository.amendments(params));
        result.set("cases",repository.cases(params));
        result.set("quotes",repository.quotes(params));
        result.set("notices",repository.notices(params));
        result.set("profile",repository.profile(params).get(0));
        result.set("readUntil",repository.seen(params).path(0).get("read_until"));
        result.set("claims",repository.claims(params));
        result.set("mails",repository.mails(params));
        return result;
    }
}
