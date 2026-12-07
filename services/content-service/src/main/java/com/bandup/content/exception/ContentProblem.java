package com.bandup.content.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public final class ContentProblem extends ResponseStatusException {
  public final String code;
  public final String field;

  public ContentProblem(HttpStatus status, String code, String detail, String field) {
    super(status, detail);
    this.code = code;
    this.field = field;
  }
}
