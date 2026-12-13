package org.klkt.klktaccouting.service.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.exception.CommerceProblem;
import org.klkt.klktaccouting.repository.commerce.EnrollmentRepository;
import org.springframework.stereotype.Service;
import java.sql.SQLException;

/** Each attempt crosses the transactional proxy. A failure rolls back before queueing. */
@Service("commerceOpeningService")
@RequiredArgsConstructor
public class OpeningService {
    private final EnrollmentRepository db;
    private final EnrollmentService enrollment;
    private final ObjectMapper mapper;

    public JsonNode settle(JsonNode scope) throws SQLException {
        boolean trial=scope.path("trial").asBoolean();
        var row=(trial?db.trial(scope):db.paid(scope)).path(0);
        if (row.isMissingNode()) return mapper.nullNode();
        var p=mapper.createObjectNode().put("actor",trial?"trial":"payment").put("automatic",true);
        p.set("id",row.required("id"));
        p.set("wid",row.required("workspace"));
        if (row.path("open_now").asBoolean()) {
            String proof=trial?"trial:"+row.required("mst").asText():"payment:"+row.required("transfer_code").asText();
            try {
                return enrollment.decide(p,mapper.createObjectNode().put("approve",true).put("evidence",proof));
            } catch (SQLException | RuntimeException error) {
                String reason=error instanceof CommerceProblem ? error.getMessage():error.getClass().getSimpleName();
                p.put("error","Mở sổ tự động không thành công: "+reason);
            }
        }
        return enrollment.pending(p);
    }
}
