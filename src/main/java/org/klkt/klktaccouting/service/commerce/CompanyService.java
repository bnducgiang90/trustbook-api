package org.klkt.klktaccouting.service.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class CompanyService {
    private final JsonNode details;

    public CompanyService(
            @Value("${trustbook.company.name:}") String name,
            @Value("${trustbook.company.tax-code:}") String taxCode,
            @Value("${trustbook.company.address:}") String address,
            @Value("${trustbook.company.hotline:}") String hotline,
            @Value("${trustbook.company.support-email:}") String supportEmail,
            @Value("${trustbook.company.hours:}") String hours,
            @Value("${trustbook.company.sla:}") String sla) {
        var data = JsonNodeFactory.instance.objectNode();
        data.put("name", blank(name, "TrustBook Cloud"));
        data.put("taxCode", blank(taxCode, ""));
        data.put("address", blank(address, ""));
        data.put("hotline", blank(hotline, ""));
        data.put("supportEmail", blank(supportEmail, ""));
        data.put("hours", blank(hours, "8:00 đến 17:30, thứ Hai đến thứ Sáu"));
        data.put("sla", blank(sla, "trong giờ làm việc, thường dưới 2 giờ"));
        details = data;
    }

    public JsonNode details(JsonNode context) {
        return details.deepCopy();
    }

    private static String blank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.strip();
    }
}
