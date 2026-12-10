package com.bandup.aitutor.operations;

import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
class IdentityAuditController {
  private final IdentityAudit audit;

  IdentityAuditController(IdentityAudit audit) {
    this.audit = audit;
  }

  @PostMapping("/api/v1/admin/identity-audit")
  @PreAuthorize("hasAuthority('PERM_SECURITY_ADMIN')")
  Map<String, Object> append(
      @AuthenticationPrincipal Jwt actor, @Valid @RequestBody IdentityAudit.Receipt input) {
    return audit.append(actor, input);
  }
}
