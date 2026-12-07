package org.klkt.klktaccouting.commerce;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Company details kept in one place (spec R8.6): mail footer, print pages and the public contact data.
 * Values come from TRUSTBOOK_COMPANY_* environment variables, see application.yaml.
 */
@ConfigurationProperties("trustbook.company")
public record CompanyInfo(String name, String taxCode, String address, String hotline, String supportEmail,
                          String hours, String sla) {
    public CompanyInfo {
        name = blank(name, "TrustBook Cloud");
        taxCode = blank(taxCode, "");
        address = blank(address, "");
        hotline = blank(hotline, "");
        supportEmail = blank(supportEmail, "");
        hours = blank(hours, "8:00 đến 17:30, thứ Hai đến thứ Sáu");
        sla = blank(sla, "trong giờ làm việc, thường dưới 2 giờ");
    }
    private static String blank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.strip();
    }
}
