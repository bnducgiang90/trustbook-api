package org.klkt.klktaccouting.exception;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.HashMap;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {
    @ExceptionHandler(org.springframework.web.server.ResponseStatusException.class)
    public ResponseEntity<Map<String,String>> httpStatus(org.springframework.web.server.ResponseStatusException ex) {
        if (ex instanceof CodedStatusException coded)
            return ResponseEntity.status(ex.getStatusCode()).body(Map.of("message", java.util.Objects.toString(ex.getReason(), ""), "code", coded.code()));
        return ResponseEntity.status(ex.getStatusCode()).body(Map.of("message", java.util.Objects.toString(ex.getReason(), "Yêu cầu không hợp lệ.")));
    }

    @ExceptionHandler(UserAlreadyExistsException.class)
    public ResponseEntity<Map<String, String>> handleUserAlreadyExistsException(UserAlreadyExistsException ex) {
        Map<String, String> errorResponse = new HashMap<>();
        errorResponse.put("error", ex.getMessage());
        return new ResponseEntity<>(errorResponse, HttpStatus.CONFLICT);
    }

    @ExceptionHandler(UsernameNotFoundException.class)
    public ResponseEntity<Map<String, String>> handleUsernameNotFoundException(UsernameNotFoundException ex) {
        Map<String, String> errorResponse = new HashMap<>();
        errorResponse.put("error", ex.getMessage());
        return new ResponseEntity<>(errorResponse, HttpStatus.NOT_FOUND);
    }

    @ExceptionHandler(BadCredentialsException.class)
    public ResponseEntity<Map<String, String>> handleBadCredentialsException(BadCredentialsException ex) {
        Map<String, String> errorResponse = new HashMap<>();
        errorResponse.put("error", "Invalid username/email or password");
        return new ResponseEntity<>(errorResponse, HttpStatus.UNAUTHORIZED);
    }

    @ExceptionHandler(TokenRefreshException.class)
    public ResponseEntity<Map<String, String>> handleTokenRefreshException(TokenRefreshException ex) {
        Map<String, String> errorResponse = new HashMap<>();
        errorResponse.put("error", ex.getMessage());
        return new ResponseEntity<>(errorResponse, HttpStatus.FORBIDDEN);
    }

    /** SQLSTATE raised by the TrustBook guards in the database (spec P10, P12): a rule the user can act on, never a fault. */
    public static final String GUARD_STATE = "TBLCK";

    public static String guardMessage(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause())
            if (t instanceof java.sql.SQLException sql && GUARD_STATE.equals(sql.getSQLState())) {
                String m = java.util.Objects.toString(sql.getMessage(), "");
                int at = m.indexOf("ERROR: ");
                if (at >= 0) m = m.substring(at + 7);
                int end = m.indexOf('\n');
                return end >= 0 ? m.substring(0, end).strip() : m.strip();
            }
        return null;
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, String>> handleGlobalException(Exception ex) {
        String guard = guardMessage(ex);
        if (guard != null) return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", guard));
        Map<String, String> errorResponse = new HashMap<>();
        errorResponse.put("error", ex.getMessage());
        return new ResponseEntity<>(errorResponse, HttpStatus.INTERNAL_SERVER_ERROR);
    }
}
