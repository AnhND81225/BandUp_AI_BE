package com.bandup.assessment.privacy;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

@Component
@Order(Ordered.LOWEST_PRECEDENCE)
public class PrivacyGuard extends OncePerRequestFilter {
  private final JdbcClient db;
  private final ObjectMapper json;

  PrivacyGuard(JdbcClient db, ObjectMapper json) {
    this.db = db;
    this.json = json;
  }

  public static boolean erased(JdbcClient db, String owner) {
    return db.sql(
            "SELECT EXISTS(SELECT FROM privacy_tombstone WHERE owner_hash=CAST(encode(sha256(convert_to(:owner,'UTF8')),'hex') AS char(64)))")
        .param("owner", owner)
        .query(Boolean.class)
        .single();
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    var auth = SecurityContextHolder.getContext().getAuthentication();
    if (request.getRequestURI().startsWith("/api/v1/")
        && auth instanceof JwtAuthenticationToken jwt) {
      int status = 0;
      try {
        if (erased(db, jwt.getToken().getSubject())) status = 403;
      } catch (org.springframework.dao.DataAccessException failure) {
        status = 503;
      }
      if (status != 0) {
        boolean read = Set.of("GET", "HEAD", "OPTIONS").contains(request.getMethod());
        response.setStatus(status);
        response.setContentType("application/problem+json");
        response.setHeader("Cache-Control", "no-store");
        String reference =
            Objects.toString(request.getAttribute("requestId"), UUID.randomUUID().toString());
        json.writeValue(
            response.getOutputStream(),
            Map.of(
                "type",
                "urn:bandup:error:"
                    + (status == 403 ? "account-deleting" : "service-temporarily-unavailable"),
                "title",
                "Account data access unavailable",
                "status",
                status,
                "code",
                status == 403 ? "ACCOUNT_DELETING" : "SERVICE_TEMPORARILY_UNAVAILABLE",
                "detail",
                status == 403
                    ? "This account is under a controlled deletion process. Contact support with the request reference."
                    : "The account state could not be verified. Check saved state after recovery.",
                "traceId",
                reference,
                "instance",
                request.getRequestURI(),
                "retryable",
                status == 503 && read,
                "action",
                status == 403
                    ? "CONTACT_SUPPORT"
                    : read ? "RETRY_REQUEST" : "CHECK_CURRENT_STATE"));
        return;
      }
    }
    chain.doFilter(request, response);
  }
}
