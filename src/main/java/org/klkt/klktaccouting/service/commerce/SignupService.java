package org.klkt.klktaccouting.service.commerce;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.integration.CommerceGateway;
import org.klkt.klktaccouting.repository.commerce.SignupRepository;
import org.klkt.klktaccouting.exception.CommerceProblem;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.sql.SQLException;
import java.time.*;
import java.util.*;
import static org.klkt.klktaccouting.exception.CommerceProblem.Reason.*;

@Service
@RequiredArgsConstructor
public class SignupService {
    private final SignupRepository repository;
    private final CommerceGateway gateway;
    private final BillingService billing;
    private final OrderService orders;
    private final ObjectMapper mapper;

    public JsonNode find(JsonNode tax) {
        return gateway.find(tax);
    }

    public JsonNode channels(JsonNode context) {
        return mapper.createObjectNode().put("gateway",gateway.configured());
    }

    public JsonNode checkout(JsonNode params) throws SQLException {
        var order=repository.gateway(params).path(0);
        if (order.isMissingNode()) throw new CommerceProblem(MISSING,null);
        if (!gateway.configured()) return mapper.getNodeFactory().missingNode();
        return gateway.checkout(order);
    }

    private static final String MST_TRIED="Mã số thuế này đã dùng thử. Đặt hàng để tiếp tục dùng TrustBook.";
    private static final String EMAIL_TRIED="Email này đã dùng thử. Đặt hàng để tiếp tục dùng TrustBook.";

    private static String mst(String value) {
        String raw = value == null ? "" : value.strip();
        if (!raw.matches("[0-9]{10}(-?[0-9]{3})?")) throw new CommerceProblem(INVALID,"Mã số thuế đơn vị cần 10 hoặc 13 chữ số.");
        String digits = raw.replace("-", "");
        return digits.length() == 13 ? digits.substring(0, 10) + "-" + digits.substring(10) : digits;
    }

    /**
     * The books open with the payment or the trial unless the registry says the tax code is not active. Everything else
     * that staff would want to look at (no registry answer, another buyer, a check digit that does not match) is kept as
     * a note to check after the book is open, so a new customer never waits for a person to start working.
     */
    private static List<String> openBlockers(String unitMst, String buyerTax, JsonNode record) {
        var out = new ArrayList<String>();
        if (record != null && !"active".equalsIgnoreCase(record.path("status").asText(""))) out.add("Tra cứu MST không báo đang hoạt động.");
        return out;
    }

    /** What staff check after the book is open. Empty when the registry confirmed the unit and the buyer is the unit. */
    private static List<String> checkLater(String unitMst, String buyerTax, JsonNode record) {
        var out = new ArrayList<String>();
        if (!unitMst.replace("-", "").equals(Objects.toString(buyerTax, "").replace("-", "")))
            out.add("Bên mua khác đơn vị dùng sổ.");
        if (record == null) out.add("Chưa tra cứu được MST, đối chiếu tên và địa chỉ với cơ quan thuế.");
        if (!checkDigit(unitMst)) out.add("MST không khớp số kiểm tra, có thể gõ nhầm.");
        return out;
    }

    /** The tenth digit of a Vietnamese tax code is 10 minus the weighted sum of the first nine, modulo 11. */
    private static boolean checkDigit(String mst) {
        String digits = Objects.toString(mst, "").replace("-", "");
        if (!digits.matches("[0-9]{10}([0-9]{3})?")) return false;
        int[] weights = {31, 29, 23, 19, 17, 13, 7, 5, 3};
        int sum = 0;
        for (int i = 0; i < 9; i++) sum += weights[i] * (digits.charAt(i) - '0');
        return 10 - sum % 11 == digits.charAt(9) - '0';
    }


    private String join(JsonNode messages) {
        var joined=new StringJoiner(" ");
        messages.forEach(message -> joined.add(message.asText()));
        return joined.toString();
    }

    public JsonNode inspect(JsonNode input) {
        String code=mst(input.path("mst").asText(null));
        String buyer=input.path("buyerTax").asText(null);
        var lookup=input.hasNonNull("record") ? input.get("record") : null;
        var result=mapper.createObjectNode().put("mst",code).put("valid",checkDigit(code));
        result.set("blockers",mapper.valueToTree(openBlockers(code,buyer,lookup)));
        result.set("later",mapper.valueToTree(checkLater(code,buyer,lookup)));
        return result;
    }

    // Registry I/O happens before the transaction that locks the workspace.
    public JsonNode prepare(JsonNode context,JsonNode input) throws SQLException {
        boolean trial=context.required("trial").asBoolean();
        String plan=input.path("plan").asText("");
        boolean partnerTrial=trial && "Partner".equals(plan);
        JsonNode rawUnit=input.path("unit");
        ObjectNode unit;
        if (rawUnit.isObject()) {
            unit=rawUnit.deepCopy();
        } else if (partnerTrial) {
            // QA-04: Partner trial accepts primary agency info from top-level taxCode/buyer/address if unit object omitted
            unit=mapper.createObjectNode();
            if (input.hasNonNull("taxCode")) unit.set("mst", input.get("taxCode"));
            else if (input.hasNonNull("mst")) unit.set("mst", input.get("mst"));
            if (input.hasNonNull("buyer")) unit.set("name", input.get("buyer"));
            else if (input.hasNonNull("name")) unit.set("name", input.get("name"));
            if (input.hasNonNull("address")) unit.set("address", input.get("address"));
        } else {
            throw new CommerceProblem(INVALID,
                    trial ? "Thiếu thông tin đơn vị." : "Thiếu thông tin đơn vị hoặc đơn hàng.");
        }
        if (!trial && !input.hasNonNull("requestId")) throw new CommerceProblem(INVALID,
                "Thiếu thông tin đơn vị hoặc đơn hàng.");
        if (trial) {
            if (!Set.of("Mini","Basic","Pro","Partner").contains(plan)) throw new CommerceProblem(INVALID,"Chọn gói Mini, Basic, Pro hoặc Partner để dùng thử.");
            var offer=repository.offer(input).path(0);
            if (offer.isMissingNode()) throw new CommerceProblem(INVALID,"Gói này chưa mở bán.");
            if (!input.path("consent").asBoolean() || !offer.required("terms_version").equals(input.get("termsVersion"))) {
                throw new CommerceProblem(INVALID,"Đọc và đồng ý hợp đồng phiên bản hiện hành trước khi dùng thử.");
            }
        }
        String rawCode=unit.hasNonNull("mst") && !unit.path("mst").asText("").isBlank()
                ? unit.path("mst").asText(null) : unit.path("taxCode").asText(null);
        String code=mst(rawCode);
        String name=unit.path("name").asText("");
        if (name.isBlank() || name.length()>150) throw new CommerceProblem(INVALID,"Kiểm tra trường bắt buộc.");
        name=name.strip();
        String address=unit.path("address").asText("").strip();
        if (address.length()>300 || (trial && address.isEmpty())) throw new CommerceProblem(INVALID,trial ?
                "Nhập địa chỉ đơn vị, tối đa 300 ký tự." : "Địa chỉ đơn vị tối đa 300 ký tự.");
        LocalDate opened;
        String rawOpened=unit.path("opened").asText("");
        if (partnerTrial && rawOpened.isBlank()) {
            opened=LocalDate.now().withDayOfMonth(1);
        } else {
            try {
                opened=LocalDate.parse(rawOpened);
                if (opened.getYear()<2000 || opened.getYear()>2100) throw new DateTimeException("year");
            } catch (DateTimeException error) {
                throw new CommerceProblem(INVALID,"Chọn ngày bắt đầu ghi sổ.");
            }
        }
        String mode=unit.path("mode").asText("");
        if (partnerTrial && mode.isBlank()) mode="sme";
        boolean valid=switch(plan) {
            case "Mini" -> mode.equals("household");
            case "Basic" -> Set.of("sme","enterprise").contains(mode);
            case "Pro" -> Set.of("sme","enterprise").contains(mode);
            default -> Set.of("household","sme","enterprise").contains(mode);
        };
        if (!valid) throw new CommerceProblem(INVALID,"Kiểm tra loại đơn vị và quyền phục vụ.");
        ObjectNode params=context.deepCopy();
        params.put("mst",code).put("name",name).put("mode",mode).put("address",address).put("plan",plan)
                .put("opened",opened.toString()).put("request",UUID.randomUUID().toString());
        params.set("termsVersion",input.get("termsVersion"));
        if (input.hasNonNull("requestId") && !input.path("requestId").asText("").isBlank()) {
            try {
                params.put("requestId",UUID.fromString(input.required("requestId").asText().strip()).toString());
            } catch (IllegalArgumentException error) {
                throw new CommerceProblem(INVALID,"Mã yêu cầu không hợp lệ.");
            }
        }
        boolean same=trial || input.path("sameBuyer").asBoolean();
        String buyerTax=same ? code : input.path("taxCode").asText(null);
        if (trial) {
            String email=repository.email(context).path(0).path("email").asText("").strip().toLowerCase(Locale.ROOT);
            if (email.isEmpty()) throw new CommerceProblem(CONFLICT,"Tài khoản cần có email để dùng thử.");
            params.put("email",email);
        } else {
            ObjectNode order=input.deepCopy();
            if (same) order.put("buyerKind","household".equals(mode) ? "household" : "company")
                    .put("buyer",name).put("taxCode",code).put("address",address);
            params.set("checkout",order);
        }
        var record=gateway.find(params.get("mst"));
        if (record.isNull()) record=null;
        else {
            ObjectNode lookup=record.deepCopy();
            lookup.remove("taxCode");
            params.set("lookup",lookup);
        }
        var assessment=mapper.createObjectNode().put("mst",code).put("buyerTax",buyerTax);
        assessment.set("record",record);
        var review=inspect(assessment);
        var blockers=review.required("blockers");
        return params.put("open",blockers.isEmpty()).put("blockers",join(blockers))
                .put("later",join(review.required("later")));
    }

    @Transactional(rollbackFor=SQLException.class)
    public JsonNode create(JsonNode prepared) throws SQLException {
        ObjectNode params=prepared.deepCopy();
        boolean trial=params.required("trial").asBoolean();
        var prior=repository.lock(params).path(0);
        if (prior.isMissingNode()) {
            var check=repository.checks(params).get(0);
            if (check.path("registered").asBoolean()) throw new CommerceProblem(CONFLICT,"Đơn vị này đã có sổ trên TrustBook. Nhờ quản trị đơn vị cấp quyền cho email của bạn.");
            if (trial && check.path("tried").asBoolean()) throw new CommerceProblem(CONFLICT,MST_TRIED);
            if (trial && check.path("used").asBoolean()) throw new CommerceProblem(CONFLICT,EMAIL_TRIED);
            var space=repository.spaces(params).path(0);
            if (space.hasNonNull("plan")) throw new CommerceProblem(CONFLICT,"Tài khoản đã có gói dịch vụ. Thêm đơn vị ở tab Đơn vị kế toán của trang Gói dịch vụ.");
            if (trial && !repository.pending(params).isEmpty()) throw new CommerceProblem(CONFLICT,"Bạn đang có đơn chờ thanh toán. Hủy đơn đó trước khi dùng thử.");
            params.set("wid",space.isMissingNode() ? billing.create(params).required("id") : space.required("id"));
        } else params.set("wid",prior.required("workspace"));
        var result=mapper.createObjectNode();
        result.set("workspace",params.required("wid"));
        boolean partnerTrial=trial && "Partner".equals(params.path("plan").asText(""));
        JsonNode saved;
        if (trial) {
            try {
                result.set("days",repository.trial(params).get(0).required("days"));
            } catch (SQLException ex) {
                if ("V0409".equals(ex.getSQLState())) {
                    throw new CommerceProblem(CONFLICT,"request_conflict",
                            org.klkt.klktaccouting.core.database.PostgresErrors.message(ex,"Mã yêu cầu dùng thử đã được dùng cho nội dung khác."));
                }
                // Two buyers passed the checks together and a unique index chose one. The other gets the usual answer.
                // These are all the indexes a second buyer can meet; signup_trial_v1 writes commerce.trial first.
                if ("23505".equals(ex.getSQLState())) {
                    switch (org.klkt.klktaccouting.core.database.PostgresErrors.constraint(ex)) {
                        case "trial_once_per_mst", "trial_primary_mst_uq" ->
                                throw new CommerceProblem(CONFLICT,MST_TRIED);
                        case "trial_identity_claim_identity_type_identity_key_plan_key" ->
                                throw new CommerceProblem(CONFLICT,EMAIL_TRIED);
                        default -> { }
                    }
                }
                throw ex;
            }
            if (partnerTrial) {
                // QA-04: Partner trial registers agency primary MST in trial_unit_relation without creating a client book request!
                repository.notice(params);
                return result.put("plan","Partner").put("clientLimit",10).put("seatLimit",10);
            }
            saved=repository.savetrial(params);
        } else {
            var scope=mapper.createObjectNode();
            scope.set("wid",params.required("wid"));
            scope.set("uid",params.required("uid"));
            var order=orders.place(scope,params.required("checkout"));
            result.set("order",order);
            params.set("order",order.required("id"));
            params.set("email",order.required("email"));
            saved=repository.savepaid(params);
        }
        if (saved.isEmpty()) throw new CommerceProblem(CONFLICT,"Đơn vị này đang có yêu cầu mở sổ khác. Xem ở tab Đơn vị kế toán.");
        if (trial) repository.notice(params);
        return result.set("request",saved.get(0).required("id"));
    }

    public JsonNode status(JsonNode result) throws SQLException {
        ObjectNode response=result.deepCopy();
        if (!result.hasNonNull("request")) return response.put("status","active");
        return response.set("status",repository.status(result).get(0).required("status"));
    }
}
