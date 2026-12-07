package com.bandup.content.knowledge;

import static org.junit.jupiter.api.Assertions.*;

import com.bandup.content.bank.BankController;
import com.bandup.content.curation.ContentController;
import com.bandup.content.exception.ContentProblem;
import com.bandup.content.rag.RagController;
import com.bandup.content.rag.RagOperationsController;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.font.*;
import org.junit.jupiter.api.Test;

class KnowledgeParserTest {
  private final KnowledgeParser parser = new KnowledgeParser();

  @Test
  void preservesUnicodeOffsetsAndConceptParagraphs() {
    String text =
        "# Agreement\n\n😀 Plural subjects take plural verbs.\n\nExample: students go.\n\n## Exception\n\nCollective nouns depend on context.";
    var parsed = parser.parse(text.getBytes(StandardCharsets.UTF_8), "md");
    assertEquals(2, parsed.chunks().size());
    for (var c : parsed.chunks())
      assertEquals(c.text(), parsed.text().substring(c.start(), c.end()));
    assertTrue(parsed.chunks().getFirst().text().contains("Example: students go."));
  }

  @Test
  void rejectsInvalidUtf8OversizeUnsupportedAndIndivisibleRules() {
    assertThrows(
        ContentProblem.class, () -> parser.parse(new byte[] {(byte) 0xC3, (byte) 0x28}, "txt"));
    assertThrows(ContentProblem.class, () -> parser.parse(new byte[5 * 1024 * 1024 + 1], "txt"));
    assertThrows(
        ContentProblem.class,
        () -> parser.parse("http://example.com".getBytes(StandardCharsets.UTF_8), "url"));
    assertThrows(
        ContentProblem.class,
        () -> parser.parse("x".repeat(8001).getBytes(StandardCharsets.UTF_8), "md"));
    assertThrows(ContentProblem.class, () -> parser.parse(new byte[] {1, 2, 3}, "pdf"));
  }

  @Test
  void extractsTextPdfInIsolatedBoundedChild() throws Exception {
    var out = new ByteArrayOutputStream();
    try (var doc = new PDDocument()) {
      var page = new PDPage();
      doc.addPage(page);
      try (var stream = new PDPageContentStream(doc, page)) {
        stream.beginText();
        stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
        stream.newLineAtOffset(50, 700);
        stream.showText("Plural subjects take plural verbs.");
        stream.endText();
      }
      doc.save(out);
    }
    var parsed = parser.parse(out.toByteArray(), "pdf");
    assertTrue(parsed.text().contains("Plural subjects"));
  }

  @Test
  void rejectsScannedEncryptedAndActivePdf() throws Exception {
    for (int kind = 0; kind < 3; kind++) {
      var out = new ByteArrayOutputStream();
      try (var doc = new PDDocument()) {
        doc.addPage(new PDPage());
        if (kind == 1)
          doc.protect(
              new org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy(
                  "owner", "reader", new org.apache.pdfbox.pdmodel.encryption.AccessPermission()));
        if (kind == 2)
          doc.getDocumentCatalog()
              .setOpenAction(
                  new org.apache.pdfbox.pdmodel.interactive.action.PDActionJavaScript(
                      "app.alert('untrusted')"));
        doc.save(out);
      }
      byte[] bytes = out.toByteArray();
      assertThrows(ContentProblem.class, () -> parser.parse(bytes, "pdf"));
    }
  }

  @Test
  void httpAdaptersDoNotDependOnOtherControllersOrJdbc() {
    for (var controller :
        new Class<?>[] {
          ContentController.class,
          BankController.class,
          RagController.class,
          KnowledgeController.class,
          RagOperationsController.class,
          KnowledgeGenerationController.class
        }) {
      for (var field : controller.getDeclaredFields()) {
        assertFalse(field.getType().getSimpleName().endsWith("Controller"));
        assertFalse(field.getType().getName().contains("jdbc"));
      }
    }
  }
}
