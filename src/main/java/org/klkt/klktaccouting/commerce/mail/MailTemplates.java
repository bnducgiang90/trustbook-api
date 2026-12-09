package org.klkt.klktaccouting.commerce.mail;

import org.springframework.stereotype.Component;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Mail templates in src/main/resources/mail (spec R5.2). Each template has an HTML part (fragment "content",
 * placed in layout.html) and a plain text part; subject and preheader come from subjects.properties.
 * Placeholders in subjects are {name} keys of the model map "vars".
 */
@Component
public class MailTemplates {
    public record Rendered(String subject, String preheader, String html, String text) {}
    public record Info(String code, String name, String description) {}
    /** A file sent with a mail, for example the PDF of a service invoice (E14). */
    public record Attachment(String name, String contentType, byte[] content) {}

    /** Every template the sender knows, in the order the operations console lists them. */
    public static final List<Info> CATALOG = List.of(
        new Info("E01", "Mã xác thực tạo tài khoản", "Gửi khi khách xin mã ở tab Tạo tài khoản"),
        new Info("E02", "Mã đặt lại mật khẩu", "Email đã có tài khoản xin mã, hoặc Quên mật khẩu"),
        new Info("E03", "Chào mừng", "Tạo tài khoản xong"),
        new Info("E04", "Mật khẩu đã thay đổi", "Đặt lại mật khẩu xong"),
        new Info("E05", "Đơn hàng và thông tin chuyển khoản", "Tạo đơn, có QR"),
        new Info("E06", "Nhắc đơn sắp hết hạn", "Còn dưới 12 giờ, chưa có tiền và chưa báo chuyển"),
        new Info("E07", "Đơn đã hết hạn", "Đơn quá hạn thanh toán"),
        new Info("E08", "Đã nhận báo chuyển khoản", "Khách bấm Tôi đã chuyển khoản"),
        new Info("E09", "Đã nhận một phần", "Duyệt khoản thanh toán chưa đủ, có QR phần còn thiếu"),
        new Info("E10", "Thanh toán thành công", "Đơn đủ tiền và gói có hiệu lực"),
        new Info("E11", "Chưa xác nhận được thanh toán", "Vận hành từ chối báo chuyển khoản"),
        new Info("E12", "Đã nhận yêu cầu mở sổ", "Khách gửi yêu cầu mở sổ"),
        new Info("E13", "Kết quả mở sổ", "Duyệt hoặc không duyệt mở sổ"),
        new Info("E14", "Hóa đơn điện tử", "Hóa đơn đã phát hành"),
        new Info("E15", "Gia hạn gói", "Gói sắp hết hạn hoặc đã hết hạn"),
        new Info("E16", "Lời mời thành viên", "Chủ không gian mời thành viên"),
        new Info("E17", "Báo giá đổi gói", "Báo giá đã duyệt và gửi khách"),
        new Info("E18", "Giao dịch cần đối soát", "Đã thấy tiền nhưng cần kiểm tra"),
        new Info("E19", "Cần bổ sung hồ sơ mở sổ", "Pháp chế cần thêm thông tin trước khi mở sổ"),
        new Info("E20", "Được cấp quyền vào sổ", "Quản trị đơn vị cấp quyền cho người mới"),
        new Info("E21", "Quyền vào sổ đã thay đổi", "Đổi vai trò, thu hồi, chuyển quyền quản trị"),
        new Info("E22", "Mã xác nhận thao tác", "Chuyển quyền quản trị và các thao tác cần xác nhận"),
        new Info("I01", "Vận hành: việc chờ xử lý", "Gửi hộp thư vận hành, tối đa một thư mỗi giờ"),
        new Info("I02", "Vận hành: yêu cầu mở sổ mới", "Khách gửi yêu cầu mở sổ, gửi hộp thư vận hành"),
        new Info("I03", "Nội bộ: vai trò thay đổi", "Quản trị hệ thống thêm, đổi hoặc gỡ vai trò của nhân viên"),
        new Info("I04", "Nội bộ: mã gửi tới email khác", "Mã vào khu nội bộ được gửi tới email không phải email tài khoản"),
        new Info("G00", "Thông báo chung", "Thông báo dịch vụ khác"));
    public static final Set<String> CODES = CATALOG.stream().map(Info::code).collect(java.util.stream.Collectors.toUnmodifiableSet());

    private static final Pattern VAR = Pattern.compile("\\{([a-zA-Z]+)}");
    private final TemplateEngine html = engine(TemplateMode.HTML, ".html");
    private final TemplateEngine text = engine(TemplateMode.TEXT, ".txt");
    private final Properties subjects = new Properties();

    public MailTemplates() {
        try (var in = getClass().getResourceAsStream("/mail/subjects.properties")) {
            if (in == null) throw new IllegalStateException("mail/subjects.properties is missing");
            subjects.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static TemplateEngine engine(TemplateMode mode, String suffix) {
        var resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("mail/");
        resolver.setSuffix(suffix);
        resolver.setTemplateMode(mode);
        resolver.setCharacterEncoding("UTF-8");
        resolver.setCacheable(true);
        var engine = new TemplateEngine();
        engine.setTemplateResolver(resolver);
        return engine;
    }

    static String fill(String pattern, Map<?, ?> vars) {
        Matcher m = VAR.matcher(pattern);
        var out = new StringBuilder();
        while (m.find()) {
            Object value = vars == null ? null : vars.get(m.group(1));
            m.appendReplacement(out, Matcher.quoteReplacement(value == null ? "" : value.toString()));
        }
        m.appendTail(out);
        return out.toString();
    }

    public String line(String key, Map<?, ?> vars) {
        String pattern = subjects.getProperty(key);
        if (pattern == null) throw new IllegalArgumentException("No mail line " + key);
        return fill(pattern, vars).strip();
    }

    public Rendered render(String template, Map<String, Object> model) {
        if (!CODES.contains(template)) throw new IllegalArgumentException("Unknown mail template " + template);
        var vars = (Map<?, ?>) model.getOrDefault("vars", Map.of());
        // A template may pick a variant of its subject, for example E13 approved or declined.
        String variant = Objects.toString(model.get("variant"), "");
        String prefix = variant.isEmpty() || !subjects.containsKey(template + "." + variant + ".subject") ? template : template + "." + variant;
        String subject = line(prefix + ".subject", vars);
        String preheader = line(prefix + ".preheader", vars);
        var context = new Context(new Locale("vi", "VN"));
        context.setVariables(model);
        context.setVariable("subject", subject);
        context.setVariable("preheader", preheader);
        context.setVariable("body", template);
        String page = html.process("layout", context);
        String plain = "Chào " + model.get("name") + ",\n\n" + text.process(template, context).strip() + "\n\n" + text.process("footer", context).strip() + "\n";
        return new Rendered(subject, preheader, page, plain.replace("\r\n", "\n").replaceAll("\n{3,}", "\n\n"));
    }
}
