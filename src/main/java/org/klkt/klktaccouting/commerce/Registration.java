package org.klkt.klktaccouting.commerce;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

@RestController
@RequestMapping("/api/commerce/registration")
public class Registration {
    private final JdbcTemplate db;
    private final JavaMailSender mail;
    private final String from;
    private final PasswordEncoder encoder;
    public Registration(DataSource source, ObjectProvider<JavaMailSender> mail, PasswordEncoder encoder,
                        @Value("${TRUSTBOOK_MAIL_FROM:}") String from) {
        db=new JdbcTemplate(source); this.mail=mail.getIfAvailable(); this.from=from; this.encoder=encoder;
    }
    public record Start(String email) {}
    public record Confirm(String email,String code,String name,String password,Boolean marketing) {}
    static String email(String input) {
        String value=CommerceService.field(input,80).toLowerCase(Locale.ROOT);
        if(!value.matches("[a-z0-9_.+%-]+@[a-z0-9.-]+\\.[a-z]{2,}")) throw CommerceService.bad("Email không hợp lệ.");
        return value;
    }
    static String digest(String token) {
        try {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    @GetMapping public Object availability(){return Map.of("available",mail!=null && !from.isBlank());}
    @Transactional
    @PostMapping("/code")
    public void start(@RequestBody Start input){
        if(mail==null || from.isBlank())throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Chưa kết nối email xác thực.");
        String address=email(input.email()),token=UUID.randomUUID().toString();
        if(db.update("""
            insert into commerce.email_challenge(email,digest) values(?,?)
            on conflict(email) do update set digest=excluded.digest,sent_at=now(),expires=excluded.expires
            where commerce.email_challenge.sent_at<now()-interval '1 minute'
            """,address,digest(token))==0)return;
        var message=new SimpleMailMessage();
        message.setTo(address);message.setFrom(from);message.setSubject("Xác thực tài khoản TrustBook");
        message.setText("Mã xác thực của bạn có hiệu lực trong 15 phút.\n"+token);
        mail.send(message);
    }
    @Transactional
    @PostMapping("/confirm")
    public void confirm(@RequestBody Confirm input) {
        String address=email(input.email()),name=CommerceService.field(input.name(),100);
        String password=input.password();
        if(password==null || password.length()<12 || password.getBytes(StandardCharsets.UTF_8).length>72)
            throw CommerceService.bad("Mật khẩu cần ít nhất 12 ký tự và tối đa 72 byte.");
        if(db.update("delete from commerce.email_challenge where email=? and digest=? and expires>now()",
            address,digest(CommerceService.field(input.code(),100)))!=1)throw CommerceService.bad("Mã xác thực không đúng hoặc hết hạn.");
        String hash=encoder.encode(password);
        var known=db.queryForList("select user_id from commerce.identity where email=? for update",address);
        if(!known.isEmpty()){
            db.update("update public.k_users set hash_password=? where u_id=?",hash,known.get(0).get("user_id"));
            marketing(address,input.marketing());
            return;
        }
        if(!db.queryForList("select 1 from public.k_users where lower(email)=? or lower(username)=?",address,address).isEmpty())
            throw CommerceService.conflict("Email đã thuộc tài khoản kế toán. Dùng tài khoản hiện có.");
        if(db.update("insert into portal_v2.provisioned_login(username) values(?) on conflict do nothing",address)==0)
            throw CommerceService.conflict("Tên đăng nhập đã tồn tại.");
        // Legacy login requires an organization. Its private non-tax identifier cannot match a customer MST.
        String holding="TBUSR-"+UUID.randomUUID().toString().replace("-","").substring(0,24);
        var org=db.queryForMap("insert into public.k_orgs(tax_code,k_name,email) values(?,?,?) returning id,u_id",holding,name,address);
        var uid=db.queryForObject("""
            insert into public.k_users(username,email,hash_password,password,fullname,org_id,org_u_id)
            values(?,?,?,'',?,?,?) returning u_id
            """,String.class,address,address,hash,name,org.get("id"),org.get("u_id"));
        db.update("insert into commerce.identity(email,user_id) values(?,?)",address,uid);
        marketing(address,input.marketing());
    }
    // Only an explicit opt-in changes the flag; a password reset never withdraws an earlier choice silently.
    private void marketing(String address,Boolean optIn){
        if(Boolean.TRUE.equals(optIn))
            db.update("update commerce.identity set marketing=true,marketing_at=coalesce(marketing_at,now()) where email=?",address);
    }
}
