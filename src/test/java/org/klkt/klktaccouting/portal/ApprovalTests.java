package org.klkt.klktaccouting.portal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.service.commerce.ApprovalService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.*;

@ScratchDatabaseTest
@Transactional
class ApprovalTests {
    @Autowired ApprovalService service;
    @Autowired ObjectMapper mapper;

    private ObjectNode bank() {
        return mapper.createObjectNode().put("bin","000000").put("account","LAB0001")
                .put("bank","Lab Bank").put("holder","Lab").put("note","Simulated approval");
    }

    @Test void proposalAndApprovalAreSeparate() throws Exception {
        var scope=mapper.createObjectNode().put("uid","lab-a");
        var proposal=service.proposeBank(scope,bank());
        assertEquals(proposal.get("id"),service.banks(scope).at("/proposed/id"));
        scope.set("id",proposal.get("id"));
        scope.put("uid","lab-b");
        assertEquals("active",service.decideBank(scope,mapper.createObjectNode().put("approve",true)).get("state").asText());
        assertEquals("lab-b",service.banks(scope).at("/active/decided_by").asText());
    }

    @Test void refusesSelfApproval() throws Exception {
        var scope=mapper.createObjectNode().put("uid","lab-a");
        var id=service.proposeBank(scope,bank()).required("id");
        scope.set("id",id);
        assertEquals("TB409",assertThrows(SQLException.class,
                () -> service.decideBank(scope,mapper.createObjectNode().put("approve",true))).getSQLState());
    }

    @Test void authorMayWithdrawPlanWithoutPublishingIt() throws Exception {
        var scope=mapper.createObjectNode().put("uid","lab-a").put("note","Lab review");
        var initial=service.published(scope);
        ObjectNode content=initial.required("content").deepCopy();
        content.put("lab",true);
        scope.set("content",content);
        var proposal=service.proposePlan(scope);
        assertEquals(content,service.plans(scope).at("/proposed/content"));
        scope.set("version",proposal.get("version"));
        assertEquals("rejected",service.decidePlan(scope,mapper.createObjectNode().put("approve",false)).path("state").asText());
        assertEquals(initial,service.published(scope));
    }
}
