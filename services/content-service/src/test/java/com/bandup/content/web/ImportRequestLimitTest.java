package com.bandup.content.web;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.*;

class ImportRequestLimitTest {
  @Test
  void chunkedBodyCannotBypassTheStreamLimit() throws Exception {
    for (String path :
        java.util.List.of(
            "/api/v1/admin/content/knowledge/imports",
            "/api/v1/admin/content/knowledge/uploads",
            "/api/v1/admin/content/practice/imports")) {
      var request =
          new MockHttpServletRequest("POST", path) {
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
}
