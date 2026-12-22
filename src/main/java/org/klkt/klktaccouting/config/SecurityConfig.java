package org.klkt.klktaccouting.config;


import jakarta.servlet.DispatcherType;
import lombok.RequiredArgsConstructor;
import org.klkt.klktaccouting.security.JwtAuthEntryPoint;
import org.klkt.klktaccouting.security.JwtAuthFilter;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

import java.util.List;

@Configuration
@EnableWebSecurity
//@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    @org.springframework.beans.factory.annotation.Value("${KLKT_V2_WEB_ORIGIN:http://localhost:9528}")
    private String webOrigin;

    private final JwtAuthEntryPoint unauthorizedHandler;
    private final JwtAuthFilter jwtAuthenticationFilter;
    private final UserDetailsService userDetailsService;


    @Bean
    public DaoAuthenticationProvider authenticationProvider() {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider();
        provider.setUserDetailsService(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder());
        return provider;
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration authConfig) throws Exception {
        return authConfig.getAuthenticationManager();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        String[] webAssets = JwtAuthFilter.WEB_ASSETS.toArray(String[]::new);
        http.cors(cors -> cors.configurationSource(corsConfigurationSource())) // dùng style mới
                .csrf(csrf -> csrf.disable())
                .exceptionHandling(exception -> exception.authenticationEntryPoint(unauthorizedHandler))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth ->
                        // Only the container's own forward to /error, so a failed request keeps its status
                        // instead of turning into 401. A direct call to /error is still refused.
                        auth.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                                .requestMatchers(HttpMethod.GET, webAssets).permitAll()
                                .requestMatchers(HttpMethod.HEAD, webAssets).permitAll()
                                .requestMatchers(
                                        "/api/commerce/invoice-feed", "/api/commerce/invoice-feed/*", "/api/commerce/consultation",
                                        "/api/commerce/book-reviews/*",
                                        "/api/commerce/registration", "/api/commerce/registration/code", "/api/commerce/registration/confirm",
                                        "/api/commerce/catalog", "/api/commerce/company", "/api/commerce/plan-copy", "/api/commerce/terms/*", "/api/commerce/settlements", "/api/auth/login", "/api/auth/years", "/api/auth/logout", "/api/auth/refresh-token", "/api/integrations/invoices",
                                        "/swagger-ui/**",
                                        "/swagger-ui**",
                                        "/api/swagger-ui**",
                                        "/v3/api-docs/**"
                                )
                                .permitAll()
                                .anyRequest().authenticated()
                );

        http.authenticationProvider(authenticationProvider());
        http.addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    // Schema validation can return 400 before the security chain runs.
    @Bean
    public FilterRegistrationBean<CorsFilter> corsFilterRegistration() {
        var registration = new FilterRegistrationBean<>(new CorsFilter(corsConfigurationSource()));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(List.of(webOrigin)); // frontend port đúng
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }


}
