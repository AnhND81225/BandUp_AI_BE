package com.bandup.practice;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class PracticeProblem extends ResponseStatusException {
    final String code;
    final String field;

    PracticeProblem(HttpStatus status, String code, String detail, String field) {
        super(status, detail);
        this.code = code;
        this.field = field;
    }
}
