package com.bandup.content.web;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.*;

class ImportRequestLimitTest {
  @Test
  void chunkedBodyCannotBypassTheStreamLimit() throws Exception {
    var request =
        new MockHttpServletRequest("POST", "/api/v1/admin/content/knowledge/imports") {
          @Override
          public long getContentLengthLong() {
            return -1;
          }
        };
    request.setContent(new byte[ImportRequestLimit.MAX_BODY + 1]);
    var filter = new ImportRequestLimit(mock(ProblemHandler.class));
    assertThrows(
        IOException.class,
        () ->
            filter.doFilter(
                request,
                new MockHttpServletResponse(),
                (req, res) -> {
                  req.getInputStream().transferTo(java.io.OutputStream.nullOutputStream());
                }));
  }
}
