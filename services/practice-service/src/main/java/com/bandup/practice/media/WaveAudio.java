package com.bandup.practice.media;

import com.bandup.practice.exception.PracticeProblem;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpStatus;

/** Deliberately accepts one canonical browser-normalized format, never an arbitrary codec. */
public final class WaveAudio {
  public static final int MAX_BYTES = 15 * 1024 * 1024;

  private WaveAudio() {}

  public static double duration(byte[] bytes) {
    if (bytes.length > MAX_BYTES) throw problem("MEDIA_TOO_LARGE", "Audio must be at most15MB.");
    if (bytes.length < 44)
      throw problem("MEDIA_TYPE_UNSUPPORTED", "Record or convert to PCM16 mono16k WAV.");
    var b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    if (!tag(bytes, 0, "RIFF")
        || !tag(bytes, 8, "WAVE")
        || !tag(bytes, 12, "fmt ")
        || !tag(bytes, 36, "data")
        || b.getInt(4) != bytes.length - 8
        || b.getInt(16) != 16
        || b.getShort(20) != 1
        || b.getShort(22) != 1
        || b.getInt(24) != 16000
        || b.getInt(28) != 32000
        || b.getShort(32) != 2
        || b.getShort(34) != 16
        || b.getInt(40) != bytes.length - 44
        || (bytes.length - 44) % 2 != 0)
      throw problem(
          "MEDIA_TYPE_UNSUPPORTED", "Use canonical PCM16 mono16k WAV without extra chunks.");
    double seconds = (bytes.length - 44) / 32000.0;
    if (seconds < 1 || seconds > 180)
      throw problem("MEDIA_DURATION_INVALID", "Record between1 and180 seconds.");
    return seconds;
  }

  private static boolean tag(byte[] bytes, int at, String expected) {
    return new String(bytes, at, 4, StandardCharsets.US_ASCII).equals(expected);
  }

  static PracticeProblem problem(String code, String message) {
    return new PracticeProblem(HttpStatus.valueOf(422), code, message, null);
  }
}
