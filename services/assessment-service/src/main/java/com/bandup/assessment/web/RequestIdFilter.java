package com.bandup.assessment.web;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@org.springframework.core.annotation.Order(org.springframework.core.Ordered.HIGHEST_PRECEDENCE)
class RequestIdFilter extends OncePerRequestFilter {
  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String id = request.getHeader("X-Request-Id");
    try {
      id = UUID.fromString(id).toString();
    } catch (RuntimeException ex) {
      id = UUID.randomUUID().toString();
    }
    request.setAttribute("requestId", id);
    response.setHeader("X-Request-Id", id);
    try (var ignored = org.slf4j.MDC.putCloseable("requestId", id)) {
      chain.doFilter(request, response);
    }
  }
}
