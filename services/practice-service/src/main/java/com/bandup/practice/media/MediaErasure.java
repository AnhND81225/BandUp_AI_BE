package com.bandup.practice.media;

import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Controlled deletion receipts survive crashes; never an age-based retention purge. */
@Component
class MediaErasure {
  private final JdbcClient db;
  private final MediaStorage storage;
  private final TransactionTemplate tx;

  MediaErasure(
      JdbcClient db,
      MediaStorage storage,
      org.springframework.transaction.PlatformTransactionManager manager) {
    this.db = db;
    this.storage = storage;
    tx = new TransactionTemplate(manager);
  }

  @Scheduled(fixedDelay = 30000)
  void runOne() {
    try {
      tx.executeWithoutResult(status -> {
        var pending =
            db.sql(
                    "SELECT object_key FROM media_erasure_queue WHERE state='PENDING' ORDER BY updated_at LIMIT 1 FOR UPDATE SKIP LOCKED")
                .query(String.class)
                .optional();
        if (pending.isEmpty()) return;
        storage.delete(pending.get());
        db.sql(
                "UPDATE media_erasure_queue SET state='ERASED',updated_at=now() WHERE object_key=:key")
            .param("key", pending.get())
            .update();
      });
    } catch (RuntimeException ex) {
      org.slf4j.LoggerFactory.getLogger(MediaErasure.class)
          .warn("Private object erasure remains pending: type={}", ex.getClass().getSimpleName());
    }
  }
}
