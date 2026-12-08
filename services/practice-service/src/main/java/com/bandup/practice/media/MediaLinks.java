package com.bandup.practice.media;

import com.bandup.practice.exception.PracticeProblem;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Short leases complement JWT ownership, rather than granting anonymous bucket access. */
@Component
class MediaLinks {
  private final byte[] secret;

  MediaLinks(@Value("${MEDIA_SIGNING_KEY:}") String secret) {
    this.secret = secret.getBytes(StandardCharsets.UTF_8);
  }

  String link(UUID id, String owner, String purpose) {
    long expires = Instant.now().plusSeconds(300).getEpochSecond();
    return "/api/v1/practice/media/"
        + id
        + "/content?expires="
        + expires
        + "&signature="
        + sign(id, owner, purpose, expires);
  }

  void verify(UUID id, String owner, String purpose, long expires, String signature) {
    long now = Instant.now().getEpochSecond();
    if (expires < now
        || expires > now + 300
        || signature == null
        || signature.length() != 64
        || !MessageDigest.isEqual(
            sign(id, owner, purpose, expires).getBytes(StandardCharsets.US_ASCII),
            signature.getBytes(StandardCharsets.US_ASCII)))
      throw new PracticeProblem(
          HttpStatus.FORBIDDEN,
          "MEDIA_LINK_EXPIRED",
          "This audio link is invalid or expired. Refresh the saved recording for a new link.",
          null);
  }

  private String sign(UUID id, String owner, String purpose, long expires) {
    if (secret.length < 32)
      throw new PracticeProblem(
          HttpStatus.SERVICE_UNAVAILABLE,
          "MEDIA_NOT_CONFIGURED",
          "Private audio links require runtime configuration.",
          null);
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(secret, "HmacSHA256"));
      return HexFormat.of()
          .formatHex(
              mac.doFinal(
                  (id + "\n" + owner + "\n" + purpose + "\n" + expires)
                      .getBytes(StandardCharsets.UTF_8)));
    } catch (java.security.GeneralSecurityException ex) {
      throw new IllegalStateException("Audio link signing unavailable");
    }
  }
}
