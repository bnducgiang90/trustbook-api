package org.klkt.klktaccouting.service.portal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.klkt.klktaccouting.repository.portal.OnboardingRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;
import java.util.Set;

@Service
@Transactional(rollbackFor = SQLException.class)
public class OnboardingService {
    private final OnboardingRepository onboarding;
    private final ObjectMapper mapper;

    public OnboardingService(OnboardingRepository onboarding, ObjectMapper mapper) {
        this.onboarding = onboarding;
        this.mapper = mapper;
    }

    private static final Set<String> STEPS = Set.of("balances","partners","invite","voucher","hidden");

    private ObjectNode checklist(JsonNode scope, JsonNode rows) {
        var row = rows.required(0);
        var out = mapper.createObjectNode();
        out.set("mst",scope.required("mst"));
        out.set("mode",row.required("mode"));
        out.set("accounts",row.required("accounts"));
        out.set("manager",row.required("manager"));
        boolean hasAccounts = row.get("accounts").asLong() > 0;
        out.put("canSeed",row.get("manager").asBoolean() && !hasAccounts);
        out.set("hidden",row.required("hidden"));
        var steps = out.putObject("steps").put("accounts",hasAccounts);
        for (String step : new String[]{"balances","partners","invite","voucher"}) {
            steps.set(step,row.required(step));
        }
        return out;
    }

    public JsonNode state(JsonNode scope) throws SQLException {
        return checklist(scope,onboarding.state(scope));
    }

    public JsonNode mark(JsonNode scope) throws SQLException {
        if (!STEPS.contains(scope.path("step").asText())) return mapper.createObjectNode().put("error","step");
        return checklist(scope,onboarding.mark(scope));
    }

    public JsonNode seed(JsonNode scope) throws SQLException {
        ObjectNode params = scope.deepCopy();
        var row = onboarding.seed(params.put("template","TT99-2026")).required(0);
        if (row.has("error")) return row;
        return checklist(scope,onboarding.state(scope)).set("added",row.required("added"));
    }
}
