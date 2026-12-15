package com.bandup.content.bank;

import static com.bandup.content.persistence.ContentStore.problem;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.nio.*;
import java.util.*;

record Listening(
    @NotBlank @Size(max = 853392) String wave,
    @NotEmpty @Size(max = 80) List<@Valid @NotNull Cue> transcript,
    @NotEmpty @Size(max = 30) Map<String, @NotNull @Min(0) Integer> evidence) {
  record Cue(
      @NotNull @Min(0) Integer startMs,
      @NotNull @Positive Integer endMs,
      @NotBlank @Size(max = 500) String text) {}

  // The same canonical PCM layout as Speaking. Reject extra chunks, including embedded text.
  byte[] verify(List<BankService.Item> questions) {
    byte[] bytes;
    try {
      bytes = Base64.getDecoder().decode(wave);
    } catch (IllegalArgumentException bad) {
      throw invalid();
    }
    int size = bytes.length - 44;
    if (size < 32000 || size > 640000 || size % 2 != 0) throw invalid();
    var b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    if (b.getInt() != 0x46464952
        || b.getInt() != size + 36
        || b.getInt() != 0x45564157
        || b.getInt() != 0x20746d66
        || b.getInt() != 16
        || b.getShort() != 1
        || b.getShort() != 1
        || b.getInt() != 16000
        || b.getInt() != 32000
        || b.getShort() != 2
        || b.getShort() != 16
        || b.getInt() != 0x61746164
        || b.getInt() != size) throw invalid();
    int end = 0;
    for (var cue : transcript) {
      if (cue.startMs() < end || cue.endMs() <= cue.startMs() || cue.endMs() > size / 32)
        throw invalid();
      end = cue.endMs();
    }
    if (evidence.size() != questions.size()) throw invalid();
    for (var q : questions) {
      if (!"listening".equals(q.skillId())
          || evidence.getOrDefault(q.id(), -1) < 0
          || evidence.get(q.id()) >= transcript.size()
          || q.choices().stream().map(v -> v.strip().toLowerCase(Locale.ROOT)).distinct().count()
              != q.choices().size()) throw invalid();
    }
    return bytes;
  }

  private static RuntimeException invalid() {
    return problem(
        422,
        "VALIDATION_FAILED",
        "Use a 1–20 second mono 16 kHz PCM WAV, ordered transcript intervals and one matching cue per question.");
  }
}
