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
        String message=Objects.toString(error.getReason(),"Kiểm tra quyền truy cập và trạng thái hồ sơ.");
        if(error instanceof Coded coded)return ResponseEntity.status(error.getStatusCode()).body(Map.of("message",message,"code",coded.code));
        return ResponseEntity.status(error.getStatusCode()).body(Map.of("message",message));
    }
    /** An error the page reacts to by its code, for example asking to confirm a duplicate file. */
    static class Coded extends ResponseStatusException {
        final String code;
        Coded(org.springframework.http.HttpStatus status,String code,String message){super(status,message);this.code=code;}
    }
}
