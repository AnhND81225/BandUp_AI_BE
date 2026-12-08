package com.bandup.practice.media;

import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Private export is paged in bounded base64 segments; large exports remain operator-controlled. */
@Component
public class MediaExport {
  private static final int CHUNK = 256 * 1024;
  private final JdbcClient db;
  private final MediaStorage storage;

  MediaExport(JdbcClient db, MediaStorage storage) {
    this.db = db;
    this.storage = storage;
  }

  public Map<String, Object> page(String owner, String cursor) {
    String after = "";
    UUID current = null;
    int offset = 0;
    if (cursor != null) {
      String[] parts = cursor.split(":", -1);
      if (parts.length != 2)
        throw MediaService.problem(422, "VALIDATION_FAILED", "Invalid audio export cursor.");
      try {
        current = UUID.fromString(parts[0]);
        offset = Integer.parseInt(parts[1]);
      } catch (IllegalArgumentException ex) {
        throw MediaService.problem(422, "VALIDATION_FAILED", "Invalid audio export cursor.");
      }
      if (offset < 0 || offset > WaveAudio.MAX_BYTES || offset % CHUNK != 0)
        throw MediaService.problem(422, "VALIDATION_FAILED", "Invalid audio export offset.");
      after = current.toString();
    }
    var query =
        db.sql(
                "SELECT id,object_key,bytes,sha256 FROM media_upload WHERE owner_id=:owner AND state='READY' AND id::text>=:after ORDER BY id::text LIMIT 2")
            .param("owner", owner)
            .param("after", after)
            .query((r, n) ->
                Map.<String, Object>of(
                    "id",
                    r.getString(1),
                    "key",
                    r.getString(2),
                    "bytes",
                    r.getInt(3),
                    "sha",
                    r.getString(4)))
            .list();
    var out = new LinkedHashMap<String, Object>();
    out.put("items", List.of());
    out.put("nextCursor", null);
    if (query.isEmpty()) return out;
    var row = query.getFirst();
    if (current != null && !row.get("id").equals(current.toString())) offset = 0;
    int total = ((Number) row.get("bytes")).intValue();
    if (offset >= total)
      throw MediaService.problem(422, "VALIDATION_FAILED", "Invalid audio export offset.");
    byte[] bytes =
        storage.range(row.get("key").toString(), offset, Math.min(total - 1, offset + CHUNK - 1));
    out.put(
        "items",
        List.of(
            Map.of(
                "mediaId",
                row.get("id"),
                "encoding",
                "base64",
                "offset",
                offset,
                "totalBytes",
                total,
                "sha256",
                row.get("sha"),
                "audio",
                Base64.getEncoder().encodeToString(bytes))));
    if (offset + CHUNK < total) out.put("nextCursor", row.get("id") + ":" + (offset + CHUNK));
    else if (query.size() > 1) out.put("nextCursor", query.get(1).get("id") + ":0");
    return out;
  }
}
