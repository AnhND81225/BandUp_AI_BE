package com.bandup.profile;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class ProfileProblem extends ResponseStatusException {
    final String code;
    final String field;

    ProfileProblem(HttpStatus status, String code, String detail, String field) {
        super(status, detail);
        this.code = code;
        this.field = field;
    }
}
