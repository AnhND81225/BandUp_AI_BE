package com.bandup.content.web;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Bounds JSON before Jackson allocation, including bodies without a Content-Length header. */
@Component
public class ImportRequestLimit extends OncePerRequestFilter {
  public static final int MAX_BODY = 7100000;

  static final class TooLarge extends IOException {
    TooLarge() {
      super("Import request size limit exceeded");
    }
  }

  private final ProblemHandler problems;

  ImportRequestLimit(ProblemHandler problems) {
    this.problems = problems;
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return !request.getMethod().equals("POST")
        || !java.util.Set.of(
                "/api/v1/admin/content/knowledge/imports",
                "/api/v1/admin/content/practice/imports",
                "/api/v1/admin/content/knowledge/uploads")
            .contains(request.getRequestURI());
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    if (request.getContentLengthLong() > MAX_BODY) {
      problems.security(request, response, 413);
      return;
    }
    var original = request.getInputStream();
    var bounded =
        new ServletInputStream() {
          private int count;

          public int read() throws IOException {
            int value = original.read();
            if (value >= 0) check(1);
            return value;
          }

          public int read(byte[] data, int offset, int length) throws IOException {
            int size = original.read(data, offset, Math.min(length, MAX_BODY - count + 1));
            if (size > 0) check(size);
            return size;
          }

          private void check(int size) throws IOException {
            count += size;
            if (count > MAX_BODY) throw new TooLarge();
          }

          public boolean isFinished() {
            return original.isFinished();
          }

          public boolean isReady() {
            return original.isReady();
          }

          public void setReadListener(ReadListener listener) {
            original.setReadListener(listener);
          }

          public void close() throws IOException {
            original.close();
          }
        };
    chain.doFilter(
        new HttpServletRequestWrapper(request) {
          @Override
          public ServletInputStream getInputStream() {
            return bounded;
          }

          @Override
          public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(bounded, StandardCharsets.UTF_8));
          }
        },
        response);
  }
}
