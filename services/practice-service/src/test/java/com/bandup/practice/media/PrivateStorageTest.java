package com.bandup.practice.media;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.*;

@Testcontainers
class PrivateStorageTest {
  static final String ACCESS = "test-only-access",
      SECRET = "test-only-secret-not-a-real-credential";

  @Container
  static GenericContainer<?> objectstore =
      new GenericContainer<>("rustfs/rustfs:1.0.7")
          .withEnv("RUSTFS_ACCESS_KEY", ACCESS)
          .withEnv("RUSTFS_SECRET_KEY", SECRET)
          .withEnv("RUSTFS_CONSOLE_ENABLE", "false")
          .withExposedPorts(9000)
          .withCommand("/data")
          .waitingFor(
              Wait.forHttp("/health")
                  .forStatusCode(200)
                  .withStartupTimeout(Duration.ofSeconds(120)));

  @Test
  void privateS3RoundTripRangeAndDeletion() throws Exception {
    String endpoint = "http://" + objectstore.getHost() + ":" + objectstore.getMappedPort(9000);
    try (var store =
        new MediaStorage(true, endpoint, "private-audio-test", "us-east-1", ACCESS, SECRET)) {
      byte[] bytes = WaveAudioTest.wave(32000);
      String key = "recordings/" + UUID.randomUUID() + ".wav";
      store.put(key, bytes);
      assertArrayEquals(bytes, store.read(key));
      assertArrayEquals(Arrays.copyOfRange(bytes, 10, 31), store.range(key, 10, 30));
      var response =
          HttpClient.newHttpClient()
              .send(
                  HttpRequest.newBuilder(URI.create(endpoint + "/private-audio-test/" + key))
                      .GET()
                      .build(),
                  HttpResponse.BodyHandlers.discarding());
      assertEquals(403, response.statusCode());
      store.delete(key);
      store.delete(key);
      assertThrows(RuntimeException.class, () -> store.read(key));
    }
  }
}
