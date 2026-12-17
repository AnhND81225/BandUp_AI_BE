package com.bandup.practice.media;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.io.IOException;
import java.util.*;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
class MediaController {
  private final MediaService media;

  MediaController(MediaService media) {
    this.media = media;
  }

  record Initiate(
      @NotNull UUID sessionId,
      @Min(44) @Max(15728640) int bytes,
      @NotBlank @Pattern(regexp = "[a-f0-9]{64}") String sha256,
      @NotBlank String consentVersion) {}

  @PostMapping("/api/v1/practice/media")
  Map<String, Object> initiate(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader("Idempotency-Key") UUID key,
      @Valid @RequestBody Initiate input) {
    return media.initiate(
        jwt.getSubject(),
        input.sessionId(),
        key,
        input.bytes(),
        input.sha256(),
        input.consentVersion());
  }

  @GetMapping("/api/v1/practice/media/{id}")
  Map<String, Object> get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
    return media.view(jwt.getSubject(), id);
  }

  @PutMapping(value = "/api/v1/practice/media/{id}/content", consumes = "audio/wav")
  Map<String, Object> upload(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestParam long expires,
      @RequestParam String signature,
      HttpServletRequest request)
      throws IOException {
    if (request.getContentLengthLong() > WaveAudio.MAX_BYTES)
      throw MediaService.problem(413, "MEDIA_TOO_LARGE", "Audio must be at most15MB.");
    byte[] bytes = request.getInputStream().readNBytes(WaveAudio.MAX_BYTES + 1);
    return media.upload(jwt.getSubject(), id, expires, signature, bytes);
  }

  @PostMapping("/api/v1/practice/media/{id}/complete")
  Map<String, Object> complete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
    return media.complete(jwt.getSubject(), id);
  }

  @GetMapping(value = "/api/v1/practice/media/{id}/content", produces = "audio/wav")
  ResponseEntity<byte[]> playback(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestParam long expires,
      @RequestParam String signature) {
    return ResponseEntity.ok()
        .header("Cache-Control", "private, no-store")
        .header("Content-Disposition", "inline; filename=recording.wav")
        .body(media.playback(jwt.getSubject(), id, expires, signature));
  }

  @DeleteMapping("/api/v1/practice/media/{id}")
  ResponseEntity<Void> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
    media.delete(jwt, id);
    return ResponseEntity.noContent().build();
  }

  @GetMapping("/internal/practice/media/{id}")
  Map<String, Object> metadata(@PathVariable UUID id, @RequestParam String ownerId) {
    var m = media.processable(ownerId, id);
    if (!m.get("state").equals("READY"))
      throw MediaService.problem(410, "MEDIA_UNAVAILABLE", "This recording is unavailable.");
    return Map.of(
        "id",
        id,
        "ownerId",
        ownerId,
        "bytes",
        m.get("bytes"),
        "sha256",
        m.get("sha256"),
        "durationSeconds",
        m.get("duration_seconds"));
  }

  @GetMapping(value = "/internal/practice/media/{id}/content", produces = "audio/wav")
  ResponseEntity<byte[]> internal(@PathVariable UUID id, @RequestParam String ownerId) {
    media.processable(ownerId, id);
    return ResponseEntity.ok().header("Cache-Control", "no-store").body(media.bytes(ownerId, id));
  }

  @GetMapping("/internal/practice/media/{id}/relations")
  Map<String, Object> relations(@PathVariable UUID id, @RequestParam String ownerId) {
    return media.relations(ownerId, id);
  }
}
