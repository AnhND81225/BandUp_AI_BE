package com.bandup.aitutor.job;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CoachAgreementTest {
  private static Map<String, Object> focus(String language) {
    return Map.of("responseLanguage", language, "agreementFactor", "DESTINATION");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "Yes, changing the destination can change the agreement because the subject's number and form might change depending on the new destination.",
        "The destination does not affect agreement. However, changing it may change agreement.",
        "The destination does not always affect agreement.",
        "Changing the destination alone changes subject-verb agreement because the subject stays the same.",
        "The destination changes but the subject does not."
      })
  void rejectsIncorrectOrConflictingReasoning(String answer) {
    assertFalse(accepted(focus("en"), answer));
  }

  @Test
  void sameRuleAcrossLanguages() {
    assertTrue(
        accepted(
            focus("en"),
            "Changing the destination alone does not change subject-verb agreement because the subject stays the same."));
    assertTrue(
        accepted(
            focus("vi"),
            "Đổi điểm đến không làm thay đổi cách chia động từ vì chủ ngữ không đổi."));
    assertFalse(
        accepted(focus("vi"), "Đổi điểm đến làm thay đổi cách chia động từ vì chủ ngữ không đổi."));
    assertFalse(
        accepted(focus("vi"), "Điểm đến không quyết định cách chia động từ nhưng đôi khi có thể."));
    assertFalse(accepted(focus("vi"), "The destination does not determine verb agreement."));
    assertTrue(accepted(Map.of(), "Changing the subject can change agreement."));
  }

  private static boolean accepted(Map<String, Object> input, String reply) {
    return CoachAgreement.evaluate(input, reply) == CoachAgreement.Verdict.ACCEPT;
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "Vì chủ ngữ không đổi, việc thay đổi điểm đến không ảnh hưởng đến cách chia động từ.",
        "Nếu chủ ngữ vẫn giữ nguyên thì đổi nơi đến không làm thay đổi dạng động từ.",
        "Khi chỉ đổi điểm đến, cách chia động từ vẫn như cũ.",
        "Cách chia động từ phụ thuộc vào chủ ngữ, chứ không phải vào điểm đến.",
        "Thay đổi điểm đến không ảnh hưởng đến sự hòa hợp giữa chủ ngữ và động từ vì sự hòa hợp phụ thuộc vào số lượng và loại chủ ngữ, không phải điểm đến.",
        "KHÔNG, việc đổi địa điểm không hề ảnh hưởng tới sự hoà hợp chủ ngữ – động từ."
      })
  void supportsVietnameseParaphrases(String text) {
    String decomposed =
        java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD).replace(" ", "  ");
    assertTrue(CoachReferences.aligned(focus("vi"), decomposed));
    assertTrue(accepted(focus("vi"), decomposed));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "Đổi điểm đến không phải là không ảnh hưởng đến cách chia động từ.",
        "Đổi điểm đến không làm thay đổi cách chia động từ. Nhưng có thể thay đổi.",
        "Điểm đến có lẽ không ảnh hưởng đến cách chia động từ.",
        "Đổi điểm đến không ảnh hưởng đến cách chia động từ vì chủ ngữ thay đổi.",
        "Đổi điểm đến không phải lúc nào cũng ảnh hưởng đến cách chia động từ."
      })
  void unknownIsNotAConfirmedConflict(String text) {
    assertEquals(CoachAgreement.Verdict.UNVERIFIED, CoachAgreement.evaluate(focus("vi"), text));
  }

  @Test
  void directReversalIsConflict() {
    assertEquals(
        CoachAgreement.Verdict.CONFLICT,
        CoachAgreement.evaluate(
            focus("vi"), "Việc đổi điểm đến có thể làm thay đổi cách chia động từ."));
  }
}
