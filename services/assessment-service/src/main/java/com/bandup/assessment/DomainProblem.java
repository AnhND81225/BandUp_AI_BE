package com.bandup.assessment;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class DomainProblem extends ResponseStatusException {
    final String code;
    final String field;

    DomainProblem(HttpStatus status, String code, String detail, String field) {
        super(status, detail);
        this.code = code;
        this.field = field;
    }
}
