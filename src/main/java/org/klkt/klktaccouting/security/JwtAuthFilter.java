package org.klkt.klktaccouting.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@Component
@RequiredArgsConstructor
public class JwtAuthFilter extends OncePerRequestFilter {

    private final JwtUtils jwtUtils;
    private final UserDetailsService userDetailsService;
    private final SessionGuard sessions;

    public static final List<String> WEB_ASSETS = List.of("/", "/index.html", "/favicon.ico", "/static/**", "/brand/**");
    private static final AntPathMatcher PATH_MATCHER = new AntPathMatcher();

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String method = request.getMethod();
        if (!method.equals("GET") && !method.equals("HEAD")) return false;
        String path = request.getServletPath();
        return WEB_ASSETS.stream().anyMatch(pattern -> PATH_MATCHER.match(pattern, path));
    }


    // Danh sách các endpoint công khai (không cần token)
    private static final List<String> PUBLIC_ENDPOINTS = List.of(
            "/api/commerce/invoice-feed", "/api/commerce/invoice-feed/*", "/api/commerce/consultation",
            "/api/commerce/book-reviews/*",
            "/api/commerce/registration", "/api/commerce/registration/code", "/api/commerce/registration/confirm",
            // Keep in step with SecurityConfig.permitAll: both lists decide whether a request needs a token.
            "/api/commerce/catalog", "/api/commerce/company", "/api/commerce/plan-copy", "/api/commerce/terms/*", "/api/commerce/settlements", "/api/auth/login", "/api/auth/years", "/api/auth/logout", "/api/auth/refresh-token", "/api/integrations/invoices",
            "/swagger-ui/**",
            "/swagger-ui**",
            "/api/swagger-ui**",
            "/v3/api-docs/**"
    );
    // Kiểm tra xem URI có thuộc danh sách công khai không
    private boolean isPublicEndpoint(String requestURI) {
        return PUBLIC_ENDPOINTS.stream()
                .anyMatch(pattern -> PATH_MATCHER.match(pattern, requestURI));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException{

        String requestURI = request.getRequestURI();

        // Bỏ qua filter nếu request đến endpoint công khai
        if (isPublicEndpoint(requestURI)) {
            System.out.println("Not Need Authen!!!!");
            filterChain.doFilter(request, response);
            return;
        }


        try {
            String token = jwtUtils.getTokenFromRequest(request);
//            System.out.println("TOKEN: " + token);

            // 1. Kiểm tra token có tồn tại không
            if (token == null || token.isBlank()) {
                sendErrorResponse(response, HttpStatus.UNAUTHORIZED.value(), "Token is missing");
                return;
            }

            // 2. Validate token
            if (!jwtUtils.validateToken(token)) {
                sendErrorResponse(response, HttpStatus.UNAUTHORIZED.value(), "Invalid token");
                return;
            }

            // 3. Lấy thông tin user từ token
            String username = jwtUtils.extractUsername(token);
            UserDetails userDetails = userDetailsService.loadUserByUsername(username);

            // 4. Kiểm tra token có hợp lệ với user không
            if (!jwtUtils.validateToken(token, userDetails)) {
                sendErrorResponse(response, HttpStatus.UNAUTHORIZED.value(), "Token is invalid for user");
                return;
            }

            // 5. Thiết lập authentication
            UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                    userDetails, null, userDetails.getAuthorities());
            authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
            SecurityContextHolder.getContext().setAuthentication(authentication);

            // Sau khi validate token:
            Map<String, Object> userInfo = jwtUtils.extractUserDetails(token);
            // Spec P8, P15: a password change or "log out all devices" ends sessions issued before it.
            if (sessions.revoked(userInfo.get("uid"), jwtUtils.extractClaim(token, Claims::getIssuedAt))) {
                sendErrorResponse(response, HttpStatus.UNAUTHORIZED.value(), "Session ended");
                return;
            }
            // A buyer's placeholder home unit opens no books. Allow commerce, unit discovery, and requests scoped to
            // a granted unit on the paths PortalUnitInterceptor checks (portal and catalogs).
            boolean scopedPath = requestURI.startsWith("/api/portal/") || requestURI.startsWith("/api/dm/");
            if (String.valueOf(userInfo.get("tax_code")).startsWith("TBUSR-")
                    && !requestURI.startsWith("/api/commerce/") && !requestURI.startsWith("/api/account/")
                    && !requestURI.equals("/api/purchases") && !requestURI.startsWith("/api/purchases/")
                    && !requestURI.equals("/api/portal/access/units") && !requestURI.equals("/api/portal/access/workload")
                    && !requestURI.equals("/api/portal/notices") && !requestURI.startsWith("/api/portal/notices/")
                    && !(request.getHeader("X-Portal-Unit") != null && scopedPath)) {
                sendErrorResponse(response, HttpStatus.FORBIDDEN.value(), java.util.ResourceBundle.getBundle("auth-errors", java.util.Locale.ROOT).getString("unit.required"));
                return;
            }
            // Lưu claims vào request attribute để sử dụng ở các lớp sau
            request.setAttribute("user", userInfo);


        } catch (ExpiredJwtException e) {
            sendErrorResponse(response, HttpStatus.UNAUTHORIZED.value(), "Token expired");
            return;
        } catch (Exception e) {
            sendErrorResponse(response, HttpStatus.INTERNAL_SERVER_ERROR.value(), "Authentication failed");
            return;
        }


        filterChain.doFilter(request, response);
    }

    private void sendErrorResponse(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getWriter().write("{\"error\": \"" + message + "\"}");
    }
}
