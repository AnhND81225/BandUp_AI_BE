package com.bandup.content.knowledge;

import java.io.*;
import java.nio.file.*;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;

/** Runs only in a disposable 96MB child VM, without service environment or network clients. */
public final class PdfTextExtractor {
  private PdfTextExtractor() {}

  public static void extract(String input, String output) {
    try (var document = Loader.loadPDF(Path.of(input).toFile())) {
      if (document.isEncrypted()
          || document.getNumberOfPages() < 1
          || document.getNumberOfPages() > 20) throw new IOException("unsupported");
      var catalog = document.getDocumentCatalog();
      if (catalog.getOpenAction() != null
          || catalog.getCOSObject().containsKey(org.apache.pdfbox.cos.COSName.AA)
          || catalog.getAcroForm() != null
          || catalog.getNames() != null
          || !catalog.getThreads().isEmpty()) throw new IOException("active content");
      for (var page : document.getPages()) {
        if (page.getCOSObject().containsKey(org.apache.pdfbox.cos.COSName.AA)
            || !page.getAnnotations().isEmpty()) throw new IOException("active content");
      }
      StringBuilder text = new StringBuilder();
      Writer bounded =
          new Writer() {
            public void write(char[] value, int start, int length) throws IOException {
              if (text.length() + length > 80000) throw new IOException("text limit");
              text.append(value, start, length);
            }

            public void flush() {}

            public void close() {}
          };
      new PDFTextStripper().writeText(document, bounded);
      if (text.toString().isBlank()) throw new IOException("scanned PDF unsupported");
      Files.writeString(Path.of(output), text);
    } catch (Exception ex) {
      System.exit(2);
    }
  }
}
