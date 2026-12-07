package org.klkt.klktaccouting.commerce;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;

/** Public company details for the payment block, print pages and the contact page (spec R8.6). */
@RestController
@RequestMapping("/api/commerce")
@EnableConfigurationProperties(CompanyInfo.class)
public class CompanyController {
    private final CompanyInfo company;
    public CompanyController(CompanyInfo company) { this.company = company; }

    @GetMapping("/company")
    public Object company() {
        var out = new LinkedHashMap<String, Object>();
        out.put("name", company.name());
        out.put("taxCode", company.taxCode());
        out.put("address", company.address());
        out.put("hotline", company.hotline());
        out.put("supportEmail", company.supportEmail());
        out.put("hours", company.hours());
        out.put("sla", company.sla());
        return out;
    }
}
