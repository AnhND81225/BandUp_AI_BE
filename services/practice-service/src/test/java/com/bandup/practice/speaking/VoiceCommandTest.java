package com.bandup.practice.speaking;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class VoiceCommandTest {
  @Test
  void replayFingerprintDoesNotDependOnMapOrderButStillBindsActionAndEvidence() {
    var json = new ObjectMapper();
    var first = new LinkedHashMap<String, Object>();
    first.put("media", UUID.fromString("00000000-0000-0000-0000-000000000001"));
    first.put("version", 1L);
    first.put("transcript", "Exact reviewed text.");
    var reordered = new LinkedHashMap<String, Object>();
    reordered.put("transcript", first.get("transcript"));
    reordered.put("version", 1L);
    reordered.put("media", first.get("media"));
    String receipt = VoiceService.fingerprint(json, "confirm", first);
    assertEquals(receipt, VoiceService.fingerprint(json, "confirm", reordered));
    assertNotEquals(receipt, VoiceService.fingerprint(json, "freeze", reordered));
    reordered.put("transcript", "Different reviewed text.");
    assertNotEquals(receipt, VoiceService.fingerprint(json, "confirm", reordered));
  }
}
