package org.klkt.klktaccouting.security;

import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.service.auth.LoginService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Component;

import java.util.Collections;


@Component
@RequiredArgsConstructor
public class SpringUserDetailsAdapter implements UserDetailsService {

    private final LoginService service;

    @Override
    public UserDetails loadUserByUsername(String usernameOrEmail) {
        JsonNode user;
        try {
            // Gọi repository để tìm user theo username hoặc email
            user = service.identity(JsonNodeFactory.instance.objectNode().put("username",usernameOrEmail));
        } catch (Exception e) {
            throw new UsernameNotFoundException("User not found with username/email: " + usernameOrEmail, e);
        }

        // Kiểm tra nếu user không tồn tại
        if (user == null || user.isEmpty()) {
            throw new UsernameNotFoundException("User not found with username/email: " + usernameOrEmail);
        }

        // Trả về UserDetails
        return new org.springframework.security.core.userdetails.User(
                user.required("username").asText(),
                user.required("hash_password").asText(),
                Collections.emptyList() // Thay bằng roles nếu có
        );
    }
}