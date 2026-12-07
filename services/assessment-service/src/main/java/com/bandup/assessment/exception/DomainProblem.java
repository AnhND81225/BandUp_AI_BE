package com.bandup.assessment.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public final class DomainProblem extends ResponseStatusException {
  public final String code;
  public final String field;

  public DomainProblem(HttpStatus status, String code, String detail, String field) {
    super(status, detail);
    this.code = code;
    this.field = field;
  }
}
