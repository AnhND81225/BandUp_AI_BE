package com.bandup.content;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class ContentProblem extends ResponseStatusException {
    final String code;
    final String field;

    ContentProblem(HttpStatus status, String code, String detail, String field) {
        super(status, detail);
        this.code = code;
        this.field = field;
    }
}
