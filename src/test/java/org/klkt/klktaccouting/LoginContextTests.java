package org.klkt.klktaccouting;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.klkt.klktaccouting.repository.auth.AuthRepository;
import org.klkt.klktaccouting.security.JwtUtils;
import org.klkt.klktaccouting.service.auth.AuthService;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class LoginContextTests {
    private final JwtUtils jwt = new JwtUtils();
    private final ObjectMapper mapper = new ObjectMapper();
    private AuthService service;
    private AuthRepository repo;

    @BeforeEach
    void setUp() throws Exception {
        jwt.setJwtSecret(Base64.getEncoder().encodeToString(new byte[32]));
        jwt.setJwtExpirationMs(60000);
        jwt.setRefreshTokenExpirationMs(120000);
        var manager = mock(AuthenticationManager.class);
        var principal = new User("tester", "fixture", List.of());
        when(manager.authenticate(any())).thenReturn(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
        repo = mock(AuthRepository.class);
        when(repo.identifier(any())).thenReturn(mapper.createArrayNode());
        when(repo.latest(any())).thenReturn(mapper.createArrayNode());
        when(repo.access(any())).thenReturn(mapper.createArrayNode());
        when(repo.identity(mapper.createObjectNode().put("username","tester"))).thenReturn(
                mapper.valueToTree(List.of(Map.of("username","tester","hash_password","fixture","u_id","u1",
                        "org_u_id","org1","email","test@example.invalid","tax_code","MST01"))));
        service = new AuthService(mapper, jwt, manager, repo);
    }

    @AfterEach
    void clearContext() { SecurityContextHolder.clearContext(); }

    @Test
    void keepsSessionYearThroughRenewal() throws Exception {
        var session = service.login(mapper.valueToTree(Map.of("username", "tester", "password", "fixture",
                "financialYear", 2025, "mst", "MST01")));
        var renewed = service.refreshToken(mapper.createObjectNode().set("refreshToken",session.get("refreshToken")));
        for (var result : List.of(session, renewed)) {
            var claims = jwt.extractUserDetails(result.required("accessToken").asText());
            assertEquals(2025, claims.get("financialYear"));
            assertEquals("MST01", claims.get("tax_code"));
        }
    }

    @Test
    void rejectsMismatchAndSupportsClientsWithoutSelection() throws Exception {
        assertThrows(AccessDeniedException.class, () -> service.login(mapper.valueToTree(Map.of(
                "username", "tester", "password", "fixture", "mst", "MST02"))));
        var session = service.login(mapper.valueToTree(Map.of("username", "tester", "password", "fixture")));
        assertEquals("MST01", jwt.extractUserDetails(session.required("accessToken").asText()).get("tax_code"));
    }

    @Test
    void opensGrantedUnitButKeepsHomeIdentity() throws Exception {
        when(repo.access(mapper.createObjectNode().put("mst","1111111111-111").put("uid","u1")))
                .thenReturn(mapper.valueToTree(List.of(Map.of("role","accountant"))));
        var session = service.login(mapper.valueToTree(Map.of("username", "tester", "password", "fixture",
                "financialYear", 2026, "mst", " 1111111111-111 ")));
        assertEquals("MST01", jwt.extractUserDetails(session.required("accessToken").asText()).get("tax_code"));
        var user = session.required("user");
        assertEquals("1111111111-111", user.required("unit").asText());
        assertEquals("MST01", user.required("taxCode").asText());
        assertThrows(AccessDeniedException.class, () -> service.login(mapper.valueToTree(Map.of(
                "username", "tester", "password", "fixture", "mst", "2222222222"))));
    }

    /** Spec P9: the email of the account signs in too, and a session without a chosen year opens the latest one. */
    @Test
    void signsInWithEmailAndLatestYear() throws Exception {
        when(repo.identifier(mapper.createObjectNode().put("identifier","test@example.invalid"))).thenReturn(mapper.valueToTree(List.of(Map.of("username","tester"))));
        when(repo.latest(mapper.createObjectNode().put("mst","MST01"))).thenReturn(mapper.valueToTree(List.of(Map.of("year",2026))));
        var session = service.login(mapper.valueToTree(Map.of("username", "test@example.invalid", "password", "fixture")));
        var claims = jwt.extractUserDetails(session.required("accessToken").asText());
        assertEquals("tester", claims.get("username"));
        assertEquals(2026, claims.get("financialYear"));
        var user = session.required("user");
        assertEquals(2026, user.required("financialYear").asInt());
    }
}
