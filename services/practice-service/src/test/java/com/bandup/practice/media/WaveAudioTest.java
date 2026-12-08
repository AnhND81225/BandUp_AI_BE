package com.bandup.practice.media;

import static org.junit.jupiter.api.Assertions.*;

import com.bandup.practice.exception.PracticeProblem;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class WaveAudioTest {
  static byte[] wave(int frames) {
    byte[] bytes = new byte[44 + frames * 2];
    var b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    b.put("RIFF".getBytes(StandardCharsets.US_ASCII))
        .putInt(bytes.length - 8)
        .put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII))
        .putInt(16)
        .putShort((short) 1)
        .putShort((short) 1)
        .putInt(16000)
        .putInt(32000)
        .putShort((short) 2)
        .putShort((short) 16)
        .put("data".getBytes(StandardCharsets.US_ASCII))
        .putInt(frames * 2);
    for (int i = 0; i < frames; i++)
      b.putShort((short) (Math.sin(i * 2 * Math.PI * 440 / 16000) * 2000));
    return bytes;
  }

  @Test
  void canonicalFramesDetermineActualDuration() {
    assertEquals(2, WaveAudio.duration(wave(32000)));
    assertThrows(PracticeProblem.class, () -> WaveAudio.duration(wave(15999)));
    assertThrows(PracticeProblem.class, () -> WaveAudio.duration(wave(2880001)));
  }

  @Test
  void rejectsForgedLengthAndCodecInsteadOfTrustingMime() {
    byte[] b = wave(32000);
    b[4]++;
    byte[] header = b;
    assertThrows(PracticeProblem.class, () -> WaveAudio.duration(header));
    b = wave(32000);
    b[20] = 3;
    byte[] codec = b;
    assertThrows(PracticeProblem.class, () -> WaveAudio.duration(codec));
    b = wave(32000);
    b[40]--;
    byte[] length = b;
    assertThrows(PracticeProblem.class, () -> WaveAudio.duration(length));
    assertThrows(
        PracticeProblem.class,
        () -> WaveAudio.duration("not audio".getBytes(StandardCharsets.UTF_8)));
  }
}
