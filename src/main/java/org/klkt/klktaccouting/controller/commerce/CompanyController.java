package org.klkt.klktaccouting.controller.commerce;

import org.klkt.klktaccouting.service.commerce.CompanyService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;


/** Public company details for the payment block, print pages and the contact page (spec R8.6). */
@RestController
@RequestMapping("/api/commerce")
public class CompanyController {
    private final CompanyService company;
    public CompanyController(CompanyService company) { this.company = company; }

    @GetMapping("/company")
    public JsonNode company() {
        return company.details(com.fasterxml.jackson.databind.node.NullNode.instance);
    }
}
