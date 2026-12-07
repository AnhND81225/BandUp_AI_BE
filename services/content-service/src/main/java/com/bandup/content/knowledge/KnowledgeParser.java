package com.bandup.content.knowledge;

import com.bandup.content.exception.ContentProblem;
import com.bandup.content.persistence.ContentStore;
import java.nio.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;
import org.springframework.stereotype.Component;

@Component
public class KnowledgeParser {
  record Segment(String section, String text, int start, int end) {}

  record Parsed(String text, List<Segment> chunks) {}

  private final Semaphore pdfSlots = new Semaphore(2);
  private static final Pattern HEADING = Pattern.compile("(?m)^#{1,6}\\s+([^\\n]{1,200})$");

  Parsed parse(byte[] bytes, String format) {
    if (bytes.length == 0 || bytes.length > 5 * 1024 * 1024)
      throw invalid("File must be between 1 byte and 5MB.");
    String raw =
        switch (format) {
          case "txt", "md" -> utf8(bytes);
          case "pdf" -> pdf(bytes);
          default -> throw invalid("Supported formats: UTF-8 TXT, Markdown and text PDF.");
        };
    String text = raw.replace("\r\n", "\n").replace('\r', '\n').strip();
    if (text.isBlank() || text.length() > 80000 || text.indexOf('\0') >= 0)
      throw invalid("Extracted text must contain 1–80000 characters without NUL.");
    List<Segment> chunks = new ArrayList<>();
    var heading = HEADING.matcher(text);
    int start = 0;
    String section = "Content";
    while (heading.find()) {
      chunkSection(text, section, start, heading.start(), chunks);
      section = heading.group(1).strip();
      start = heading.end();
    }
    chunkSection(text, section, start, text.length(), chunks);
    if (chunks.isEmpty() || chunks.size() > 20)
      throw invalid(
          "Keep imports within 20 semantic chunks; split larger documents before import.");
    return new Parsed(text, List.copyOf(chunks));
  }

  private void chunkSection(
      String text, String section, int from, int until, List<Segment> chunks) {
    while (from < until && Character.isWhitespace(text.charAt(from))) from++;
    while (until > from && Character.isWhitespace(text.charAt(until - 1))) until--;
    while (from < until) {
      int end = Math.min(until, from + 8000);
      if (end < until) {
        // Keep rule/example/exception paragraphs intact; reject an indivisible oversized paragraph.
        int paragraph = text.lastIndexOf("\n\n", end);
        if (paragraph <= from)
          throw invalid(
              "A paragraph exceeds 8000 characters. Split it semantically before import.");
        end = paragraph;
      }
      chunks.add(new Segment(section, text.substring(from, end), from, end));
      from = end;
      while (from < until && Character.isWhitespace(text.charAt(from))) from++;
    }
  }

  private String utf8(byte[] bytes) {
    try {
      return StandardCharsets.UTF_8
          .newDecoder()
          .onMalformedInput(CodingErrorAction.REPORT)
          .decode(ByteBuffer.wrap(bytes))
          .toString()
          .replaceFirst("^\\uFEFF", "");
    } catch (CharacterCodingException ex) {
      throw invalid("TXT/Markdown must use valid UTF-8.");
    }
  }

  private String pdf(byte[] bytes) {
    if (bytes.length < 5 || !new String(bytes, 0, 5, StandardCharsets.US_ASCII).equals("%PDF-"))
      throw invalid("PDF signature is missing.");
    if (!pdfSlots.tryAcquire())
      throw ContentStore.problem(
          429, "UPLOAD_BUSY", "Two PDF imports are already running. Retry later.");
    Path dir = null;
    Process process = null;
    try {
      dir = Files.createTempDirectory("bandup-pdf-");
      Path input = dir.resolve("input.pdf"), output = dir.resolve("text.txt");
      Files.write(input, bytes);
      var command =
          new ArrayList<String>(
              List.of(
                  Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                  "-Xmx96m",
                  "-XX:+ExitOnOutOfMemoryError"));
      command.add("-Duser.home=" + dir);
      command.add("-Djava.awt.headless=true");
      String launcher = System.getProperty("sun.java.command", "").split(" ", 2)[0];
      if (executableServiceJar(launcher))
        command.addAll(List.of("-jar", Path.of(launcher).toAbsolutePath().toString()));
      else
        command.addAll(
            List.of(
                "-cp",
                System.getProperty("java.class.path"),
                "com.bandup.content.ContentApplication"));
      command.addAll(List.of("--pdf-extract", input.toString(), output.toString()));
      var builder =
          new ProcessBuilder(command)
              .redirectOutput(ProcessBuilder.Redirect.DISCARD)
              .redirectError(ProcessBuilder.Redirect.DISCARD);
      builder.environment().clear();
      process = builder.start();
      if (!process.waitFor(8, TimeUnit.SECONDS)
          || process.exitValue() != 0
          || !Files.exists(output)
          || Files.size(output) > 320000)
        throw invalid(
            "PDF must be unencrypted text, at most 20 pages, without active content; parsing exceeded a limit or failed.");
      return Files.readString(output);
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw invalid("PDF import interrupted.");
    } catch (java.io.IOException ex) {
      throw invalid("PDF parser unavailable or file unsupported.");
    } finally {
      if (process != null && process.isAlive()) process.destroyForcibly();
      if (dir != null) {
        try {
          try (var files = Files.walk(dir)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList())
              Files.deleteIfExists(file);
          }
        } catch (java.io.IOException ex) {
          org.slf4j.LoggerFactory.getLogger(getClass()).warn("PDF temporary file cleanup failed");
        }
      }
      pdfSlots.release();
    }
  }

  private boolean executableServiceJar(String launcher) {
    if (!launcher.endsWith(".jar") || !Files.isRegularFile(Path.of(launcher))) return false;
    try (var jar = new java.util.jar.JarFile(launcher)) {
      var manifest = jar.getManifest();
      return manifest != null
          && "org.springframework.boot.loader.launch.JarLauncher"
              .equals(manifest.getMainAttributes().getValue("Main-Class"));
    } catch (java.io.IOException ex) {
      return false;
    }
  }

  private ContentProblem invalid(String detail) {
    return ContentStore.problem(422, "KNOWLEDGE_IMPORT_INVALID", detail);
  }
}
