package org.klkt.klktaccouting.portal;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;

record PortalActor(String mst, String owner) {
    static PortalActor from(Map<String, Object> user) {
        if (!(user.get("tax_code") instanceof String mst) || mst.isBlank() || user.get("uid") == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return new PortalActor(mst, user.get("uid").toString());
    }

    Map<String, Object> parameters() {
        var values = new LinkedHashMap<String, Object>();
        values.put("mst", mst);
        values.put("owner", owner);
        return values;
    }
}
