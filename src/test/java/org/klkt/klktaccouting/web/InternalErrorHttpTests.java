package org.klkt.klktaccouting.web;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.klkt.klktaccouting.exception.CommerceProblem;
import org.klkt.klktaccouting.security.JwtUtils;
import org.klkt.klktaccouting.security.SessionGuard;
import org.klkt.klktaccouting.service.commerce.ExportService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

/** UAT-9 BUG-09: an internal fault answers 500 with a general message; it never looks like a lost session. */
@EnabledIfEnvironmentVariable(named = "TB_TEST_JDBC_URL", matches = ".+/(trustbook_test|trustbook_agent_test)")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "database.connections[0].name=businessdb", "database.connections[0].initializePool=true",
        "database.connections[0].url=${TB_TEST_JDBC_URL}", "database.connections[0].username=${TB_TEST_DB_USER}",
        "database.connections[0].password=${TB_TEST_DB_PASSWORD}", "trustbook.service-mail=false"})
@Import(InternalErrorHttpTests.Fault.class)
class InternalErrorHttpTests {
    private static final String GENERAL = "Hệ thống gặp lỗi. Vui lòng thử lại sau.";
    private static final String SECRET = "relation internal_table does not exist";

    @TestConfiguration
    static class Fault {
        // Fails outside every exception handler, so the container dispatches to /error.
        @Bean
        FilterRegistrationBean<Filter> faultFilter() {
            var bean = new FilterRegistrationBean<Filter>((request, response, chain) -> {
                if (((HttpServletRequest) request).getHeader("X-Test-Fault") != null) throw new IllegalStateException(SECRET);
                chain.doFilter(request, response);
            });
            bean.addUrlPatterns("/api/commerce/company");
            return bean;
        }
    }

    @Autowired TestRestTemplate http;
    @Autowired JwtUtils jwt;
    @MockBean ExportService export;
    @MockBean UserDetailsService users;
    @MockBean SessionGuard sessions;

    private final String url = "/api/commerce/workspaces/" + UUID.randomUUID() + "/units/0101234567/export";

    private HttpHeaders signedIn() {
        UserDetails user = new User("uat9-owner", "unused", List.of());
        when(users.loadUserByUsername("uat9-owner")).thenReturn(user);
        var headers = new HttpHeaders();
        headers.setBearerAuth(jwt.generateToken(user, Map.of("u_id", "uat9-owner", "username", "uat9-owner",
                "tax_code", "0101234567", "financialYear", 2026)));
        return headers;
    }

    private ResponseEntity<JsonNode> get(String path, HttpHeaders headers) {
        return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
    }

    private ResponseEntity<JsonNode> failingWith(Exception failure) throws Exception {
        doThrow(failure).when(export).authorize(any());
        return get(url, signedIn());
    }

    @Test
    void unmappedDatabaseErrorIs500WithoutInternalDetail() throws Exception {
        var response = failingWith(new SQLException(SECRET, "42P01"));
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertEquals(GENERAL, response.getBody().path("message").asText());
        assertFalse(response.getBody().toString().contains("internal_table"));
    }

    @Test
    void unexpectedRuntimeErrorIs500WithoutInternalDetail() throws Exception {
        var response = failingWith(new IllegalStateException(SECRET));
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertEquals(GENERAL, response.getBody().path("message").asText());
        assertFalse(response.getBody().toString().contains("internal_table"));
    }

    @Test
    void errorOutsideTheHandlersStays500() {
        var headers = new HttpHeaders();
        headers.set("X-Test-Fault", "1");
        var response = get("/api/commerce/company", headers);
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertFalse(String.valueOf(response.getBody()).contains("internal_table"));
    }

    @Test
    void periodGuardStaysAConflictTheUserCanRead() throws Exception {
        var response = failingWith(new SQLException("Kỳ đã khóa.", "TBLCK"));
        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        assertEquals("Kỳ đã khóa.", response.getBody().path("message").asText());
    }

    @Test
    void notSignedInStays401() {
        assertEquals(HttpStatus.UNAUTHORIZED, get(url, new HttpHeaders()).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, get("/error", new HttpHeaders()).getStatusCode());
    }

    @Test
    void missingPermissionStays403() throws Exception {
        assertEquals(HttpStatus.FORBIDDEN, failingWith(new SQLException("Forbidden book", "TB403")).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, failingWith(new CommerceProblem(CommerceProblem.Reason.FORBIDDEN,
                "Không có quyền.")).getStatusCode());
    }
}
