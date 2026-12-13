package org.klkt.klktaccouting.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.klkt.klktaccouting.service.validation.ApiSchemaLoader;
import org.klkt.klktaccouting.service.validation.JsonSchemaValidator;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.filter.CorsFilter;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.http.HttpHeaders.*;

class SchemaValidationFilterCorsTests {
    private static final String WEB_ORIGIN = "http://localhost:9528";
    private final ObjectMapper mapper = new ObjectMapper();
    private final ApiSchemaLoader loader = mock(ApiSchemaLoader.class);
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private CorsFilter cors;
    private SchemaValidationFilter validation;

    @BeforeEach
    void setUp() throws Exception {
        var config = new SecurityConfig(null, null, null);
        ReflectionTestUtils.setField(config, "webOrigin", WEB_ORIGIN);
        var registration = config.corsFilterRegistration();
        assertEquals(Ordered.HIGHEST_PRECEDENCE, registration.getOrder());
        assertEquals(registration.getOrder() + 1, SchemaValidationFilter.class.getAnnotation(Order.class).value());
        cors = registration.getFilter();
        when(loader.findSchema(any())).thenReturn(mapper.readTree("""
                {"type":"object","required":["name"]}
                """));
        validation = new SchemaValidationFilter(loader, new JsonSchemaValidator(), mapper);
    }

    private void post(String origin, String body) throws Exception {
        var request = new MockHttpServletRequest("POST", "/api/example");
        request.addHeader(ORIGIN, origin);
        request.setContentType("application/json");
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        cors.doFilter(request, response, (req, res) ->
                validation.doFilter(req, res, (validated, output) -> {
                    assertArrayEquals(request.getContentAsByteArray(), validated.getInputStream().readAllBytes());
                    response.setStatus(204);
                }));
    }

    private void assertAllowed() {
        assertEquals(WEB_ORIGIN, response.getHeader(ACCESS_CONTROL_ALLOW_ORIGIN));
        assertEquals("true", response.getHeader(ACCESS_CONTROL_ALLOW_CREDENTIALS));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{", "{}"})
    void validationErrorsKeepCorsHeaders(String body) throws Exception {
        post(WEB_ORIGIN, body);
        assertEquals(400, response.getStatus());
        assertEquals(400, mapper.readTree(response.getContentAsByteArray()).path("status").asInt());
        assertAllowed();
    }

    @Test
    void rejectsUnknownOriginBeforeValidation() throws Exception {
        post("https://other.example", "{");
        assertEquals(403, response.getStatus());
        assertNull(response.getHeader(ACCESS_CONTROL_ALLOW_ORIGIN));
        verifyNoInteractions(loader);
    }

    @Test
    void answersPreflightBeforeValidation() throws Exception {
        var request = new MockHttpServletRequest("OPTIONS", "/api/example");
        request.addHeader(ORIGIN, WEB_ORIGIN);
        request.addHeader(ACCESS_CONTROL_REQUEST_METHOD, "POST");
        cors.doFilter(request, response, (req, res) -> fail("Preflight reached application"));
        assertEquals(200, response.getStatus());
        assertAllowed();
        assertTrue(response.getHeader(ACCESS_CONTROL_ALLOW_METHODS).contains("POST"));
    }

    @Test
    void passesValidBodyToNextFilter() throws Exception {
        post(WEB_ORIGIN, "{\"name\":\"test\"}");
        assertEquals(204, response.getStatus());
        assertAllowed();
        verify(loader).findSchema(any());
    }
}
