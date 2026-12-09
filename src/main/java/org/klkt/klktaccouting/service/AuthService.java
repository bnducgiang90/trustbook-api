package org.klkt.klktaccouting.service;

import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.repository.AuthRepository;
import org.klkt.klktaccouting.security.JwtUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class AuthService {
    private static final Logger LOGGER = LoggerFactory.getLogger(AuthService.class);
    private final PasswordEncoder passwordEncoder;
    private final JwtUtils jwtUtils;
    private final AuthenticationManager authenticationManager;
    private final AuthRepository authRepository;

    public Map<String, Object> login(Map<String, Object> data) throws Exception {
        try {
            // Spec P9: one sign-in page takes a user name or the email of the account.
            String identifier = data.get("username").toString().strip();
            String username = authRepository.usernameForLogin(identifier);
            if (username == null) username = identifier;
            // Authenticate the user
            Authentication authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(username, data.get("password").toString())
            );
            // Get user details
            UserDetails userDetails = (UserDetails) authentication.getPrincipal();

            // Find user in database
            Map<String, Object> userDB = this.getUserByUsername(Map.of("username", username));

            if (userDB == null) {
                throw new RuntimeException("User not found!!!");
            }
            // The login form names the unit to open. Besides the home unit, accept a unit granted through
            // portal access (for example a buyer whose book was opened); the client then works in it via X-Portal-Unit.
            String home = String.valueOf(userDB.get("tax_code"));
            String unit = data.get("mst") == null || data.get("mst").toString().isBlank() ? home : data.get("mst").toString().trim();
            if (!unit.equals(home) && !authRepository.hasUnitAccess(userDB.get("u_id"), unit)) {
                throw new AccessDeniedException("Tài khoản chưa có quyền vào đơn vị có mã số thuế này.");
            }
            // Without a chosen year the session opens the latest fiscal year of the unit, or the current year.
            Object year = data.get("financialYear");
            if (year == null || year.toString().isBlank()) year = authRepository.latestYear(unit);
            if (year == null) year = java.time.Year.now().getValue();
            userDB.put("financialYear", year);
            SecurityContextHolder.getContext().setAuthentication(authentication);

            // Generate tokens
            String accessToken = jwtUtils.generateToken(userDetails, userDB);
            String refreshToken = jwtUtils.generateRefreshToken(userDetails, userDB.get("financialYear"));

            return Map.of(
                    "accessToken", accessToken,
                    "refreshToken", refreshToken,
                    "tokenType", "Bearer",
                    "expiresIn", jwtUtils.getJwtExpirationMs(),
                    "user", Map.of(
                            "uId", userDB.get("u_id"),
                            "orgId", userDB.get("org_u_id"),
                            "email", userDB.get("email"),
                            "taxCode", userDB.get("tax_code"),
                            "unit", unit,
                            "financialYear", year
                    )
            );
        } catch (BadCredentialsException e) {
            // Xử lý lỗi đăng nhập sai
//            return Map.of("error", "Invalid username or password");
            LOGGER.error("Invalid credentials: ", e);
            throw e;
        } catch (Exception e) {
            LOGGER.error("Login error: ", e);
//            // Xử lý lỗi khác (ví dụ: user không tồn tại trong DB)
//            return Map.of("error", e.getMessage());
            throw e;
        }

    }

    public Map<String, Object> refreshToken(Map<String, Object> data) throws Exception {
        if (!jwtUtils.validateToken(data.get("refreshToken").toString())) {
            throw new Exception("Invalid refresh token");
        }

        String username = jwtUtils.extractUsername(data.get("refreshToken").toString());
        data.put("username", username);
        UserDetails userDetails = this.getUserDetails(data);

        // Find user in database
        Map<String, Object> userDB = this.getUserByUsername(data);

        if (userDB == null) {
            throw new RuntimeException("User not found!!!");
        }


        // Generate new tokens
        Object financialYear = jwtUtils.extractClaim(data.get("refreshToken").toString(), claims -> claims.get("financialYear"));
        userDB.put("financialYear", financialYear);
        String newAccessToken = jwtUtils.generateToken(userDetails, userDB);
        String newRefreshToken = jwtUtils.generateRefreshToken(userDetails, financialYear);

        return Map.of(
                "accessToken", newAccessToken,
                "refreshToken", newRefreshToken,
                "tokenType", "Bearer",
                "expiresIn", jwtUtils.getJwtExpirationMs(),
                "user", Map.of(
                        "uId", userDB.get("u_id"),
                        "orgId", userDB.get("org_u_id"),
                        "email", userDB.get("email"),
                        "taxCode", userDB.get("tax_code")
                )
        );
    }

    public Map<String, Object> logout(Map<String, Object> data) throws Exception {
        try {
            return Map.of(
                    "accessToken", "",
                    "refreshToken", ""
            );
        } catch (BadCredentialsException e) {
            // Xử lý lỗi đăng nhập sai
//            return Map.of("error", "Invalid username or password");
            LOGGER.error("Invalid credentials: ", e);
            throw e;
        } catch (Exception e) {
            LOGGER.error("Login error: ", e);
//            // Xử lý lỗi khác (ví dụ: user không tồn tại trong DB)
//            return Map.of("error", e.getMessage());
            throw e;
        }

    }

    public void register(Map<String, Object> data) {

        // Hash the password
        String hashedPassword = passwordEncoder.encode(data.get("password").toString());
        data.put("hash_password", hashedPassword);
        try {
            authRepository.createUser(data);
        } catch (Exception e) {
            throw new RuntimeException("Error creating user: " + e.getMessage());
        }
    }

    public Map<String, Object> getUserByUsername(Map<String, Object> data) throws Exception {
        return authRepository.getUserByUsername(Map.of("username", data.get("username")));
    }

    //    @Override
    public UserDetails getUserDetails(Map<String, Object> data) throws Exception {
        Map<String, Object> user = this.getUserByUsername(data);
        if (user != null) {
            return new org.springframework.security.core.userdetails.User(
                    user.get("username").toString(),
                    user.get("hash_password").toString(),
                    Collections.emptyList()
            );
        }
        return null;
    }
}
