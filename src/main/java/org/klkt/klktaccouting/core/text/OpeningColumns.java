package org.klkt.klktaccouting.core.text;

import java.util.Set;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.ArrayNode;

public final class OpeningColumns {
    private OpeningColumns() {}

    public static final int MAX_ROWS = 5000;
    public static final Set<String> TABS = Set.of("accounts","details","stock","assets");

    private static ObjectNode column(String field, String label, boolean required) {
        var c = JsonNodeFactory.instance.objectNode();
        c.put("field", field);
        c.put("label", label);
        c.put("required", required);
        return c;
    }

    private static ArrayNode columns(ObjectNode... fields) {
        var columns = JsonNodeFactory.instance.arrayNode();
        for (var field : fields) columns.add(field);
        return columns;
    }

    public static ObjectNode spec(String tab) {
        var out = JsonNodeFactory.instance.objectNode();
        out.put("maxRows", MAX_ROWS);
        switch (tab) {
            case "accounts" -> {
                out.put("title", "Số dư tài khoản");
                out.set("columns", columns(column("account", "Số hiệu tài khoản", true), column("debit", "Dư Nợ đầu kỳ", false), column("credit", "Dư Có đầu kỳ", false)));
                out.putObject("example").put("account","1111").put("debit",15000000).put("credit",0);
            }
            case "details" -> {
                out.put("title", "Số dư công nợ chi tiết");
                out.set("columns", columns(column("account", "Số hiệu tài khoản", true), column("code", "Mã chi tiết", true), column("name", "Tên chi tiết", false),
                    column("debit", "Dư Nợ đầu kỳ", false), column("credit", "Dư Có đầu kỳ", false)));
                out.putObject("example").put("account","131").put("code","KH001").put("name","Công ty Minh An").put("debit",5000000).put("credit",0);
            }
            case "stock" -> {
                out.put("title", "Tồn kho đầu kỳ");
                out.set("columns", columns(column("code", "Mã vật tư", true), column("warehouse", "Mã kho", true),
                    column("account", "Tài khoản tồn kho", false), column("quantity", "Số lượng đầu kỳ", false),
                    column("amount", "Giá trị đầu kỳ", false), column("confirmed", "Đã xác nhận", false)));
                out.putObject("example").put("code","VT001").put("warehouse","K01").put("account","156")
                    .put("quantity",10).put("amount",2500000).put("confirmed",true);
            }
            case "assets" -> {
                out.put("title", "Tài sản cố định đầu kỳ");
                out.set("columns", columns(column("code", "Mã tài sản", true), column("cost", "Nguyên giá", false), column("depreciation", "Hao mòn lũy kế", false)));
                out.putObject("example").put("code","TS001").put("cost",120000000).put("depreciation",30000000);
            }
            default -> throw new IllegalArgumentException(tab);
        }
        return out;
    }
}
