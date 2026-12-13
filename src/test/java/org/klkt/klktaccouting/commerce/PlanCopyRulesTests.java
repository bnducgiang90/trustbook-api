package org.klkt.klktaccouting.commerce;
import org.klkt.klktaccouting.service.commerce.PlanCopyRules;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.exception.CommerceProblem;

import static org.junit.jupiter.api.Assertions.*;

class PlanCopyRulesTests {
    private final ObjectMapper json = new ObjectMapper();

    // Same content as version 1 seeded by commerce-v2.sql.
    private ObjectNode seed() throws Exception {
        return (ObjectNode) json.readTree(getClass().getResourceAsStream("/commerce/plan-copy-v1.json"));
    }
    private String refused(ObjectNode content) {
        return assertThrows(CommerceProblem.class, () -> PlanCopyRules.validate(content)).getMessage();
    }

    @Test void seededCopyPassesUnchanged() throws Exception {
        assertEquals(seed(), PlanCopyRules.validate(seed()));
    }
    @Test void trimsTextAndDropsUnknownFields() throws Exception {
        var content = seed();
        var mini = (ObjectNode) content.withArray("plans").get(0);
        mini.put("desc", "  Ghi   thu chi hằng ngày. ");
        mini.put("price", 1);
        var out = PlanCopyRules.validate(content);
        assertEquals("Ghi thu chi hằng ngày.", out.at("/plans/0/desc").asText());
        assertFalse(out.at("/plans/0").has("price"));
    }
    @Test void refusesBannedCharactersWordsAndEmoji() throws Exception {
        for (String bad : new String[]{"Sổ \u2014 chứng từ", "Báo cáo \u00B7 sổ", "Từ \u2192 tới", "Sổ đẹp \uD83D\uDE00", "Giải pháp toàn diện"}) {
            var content = seed();
            ((ObjectNode) content.withArray("plans").get(1)).put("desc", bad);
            assertNotNull(refused(content), bad);
        }
    }
    @Test void refusesWrongShape() throws Exception {
        var swapped = seed();
        var plans = swapped.withArray("plans");
        var first = plans.get(0).deepCopy();
        plans.set(0, plans.get(1));
        plans.set(1, first);
        assertTrue(refused(swapped).contains("Thứ tự gói"));

        var badKind = seed();
        ((ObjectNode) badKind.at("/groups/2/rows/2/cells/0")).put("kind", "maybe");
        assertTrue(refused(badKind).contains("loại ô"));

        var shortRow = seed();
        ((com.fasterxml.jackson.databind.node.ArrayNode) shortRow.at("/groups/2/rows/2/cells")).remove(3);
        assertTrue(refused(shortRow).contains("đủ 4 ô"));

        var badLimit = seed();
        ((ObjectNode) badLimit.at("/groups/0/rows/1")).put("limit", "storage");
        assertNotNull(refused(badLimit));
    }
}
