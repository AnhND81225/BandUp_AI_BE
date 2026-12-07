package com.bandup.profile.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public final class ProfileProblem extends ResponseStatusException {
  public final String code;
  public final String field;

  public ProfileProblem(HttpStatus status, String code, String detail, String field) {
    super(status, detail);
    this.code = code;
    this.field = field;
  }
}
