package org.klkt.klktaccouting.service.commerce;

import java.util.*;

public final class DeclineReasons {
    private DeclineReasons() {}
    public static final Map<String,String> ALL;
    static {
        var reasons=new LinkedHashMap<String,String>();
        reasons.put("inactive","Mã số thuế không còn hoạt động theo tra cứu của cơ quan thuế.");
        reasons.put("no_authority","Chưa chứng minh được quyền đại diện cho đơn vị.");
        reasons.put("exists","Đơn vị đã có sổ trên TrustBook. Nhờ quản trị của sổ đó cấp quyền cho bạn.");
        reasons.put("mismatch","Tên hoặc địa chỉ đơn vị không khớp với thông tin tra cứu mã số thuế.");
        reasons.put("other","");
        ALL=Collections.unmodifiableMap(reasons);
    }
}
