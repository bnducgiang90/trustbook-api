package org.klkt.klktaccouting.controller.commerce;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.service.commerce.ExportService;
import org.klkt.klktaccouting.web.export.BookArchive;
import org.springframework.web.bind.annotation.*;
import java.io.IOException;
import java.sql.SQLException;
import java.util.*;

@RestController
@RequiredArgsConstructor
public class BookExport {
    private final ExportService service;
    private final BookArchive archive;
    private final ObjectMapper mapper;

    @GetMapping("/api/commerce/workspaces/{wid}/units/{mst}/export")
    public void export(@RequestAttribute("user") Map<String,Object> user,@PathVariable UUID wid,@PathVariable String mst,
                       HttpServletResponse response) throws IOException, SQLException {
        var scope = mapper.createObjectNode().put("wid",wid.toString()).put("mst",mst)
                .put("uid",Objects.toString(user.get("uid"),null)).put("write",false);
        service.authorize(scope);
        response.setContentType("application/zip");
        response.setHeader("Content-Disposition","attachment; filename=TrustBook-"+mst+".zip");
        archive.open(response.getOutputStream());
        try {
            service.export(scope);
        } finally {
            archive.close();
        }
    }
}
