package org.klkt.klktaccouting.exception;

import org.springframework.http.HttpStatusCode;
import org.springframework.web.server.ResponseStatusException;

/** An error whose JSON body carries a code the web app reacts to, next to the message people read. */
public class CodedStatusException extends ResponseStatusException {
    private final String code;

    public CodedStatusException(HttpStatusCode status, String code, String message) {
        super(status, message);
        this.code = code;
    }

    public String code() { return code; }
}
