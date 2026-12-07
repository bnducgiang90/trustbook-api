package org.klkt.klktaccouting.commerce;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;
import java.util.Map;
import java.util.Objects;

@RestControllerAdvice(basePackageClasses=CommerceController.class)
class CommerceErrors {
    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<?> status(ResponseStatusException error){
        return ResponseEntity.status(error.getStatusCode()).body(Map.of("message",
            Objects.toString(error.getReason(),"Kiểm tra quyền truy cập và trạng thái hồ sơ.")));
    }
}
