package com.bandup.practice.media;

import com.bandup.practice.exception.PracticeProblem;
import java.net.URI;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.*;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;

/** The bucket and object paths stay private; only Practice's authorized API releases audio. */
@Component
public class MediaStorage implements AutoCloseable {
  private final S3Client client;
  private final String bucket;

  MediaStorage(
      @Value("${MEDIA_ENABLED:false}") boolean enabled,
      @Value("${MEDIA_S3_ENDPOINT:http://objectstore:9000}") String endpoint,
      @Value("${MEDIA_S3_BUCKET:bandup-private-media}") String bucket,
      @Value("${MEDIA_S3_REGION:us-east-1}") String region,
      @Value("${MEDIA_S3_ACCESS_KEY:}") String access,
      @Value("${MEDIA_S3_SECRET_KEY:}") String secret) {
    this.bucket = bucket;
    if (!enabled) {
      client = null;
      return;
    }
    if (access.isBlank() || secret.isBlank() || !bucket.matches("[a-z0-9-]{3,63}"))
      throw new IllegalStateException("Private media storage credentials and bucket are required");
    client =
        S3Client.builder()
            .endpointOverride(URI.create(endpoint))
            .region(Region.of(region))
            .credentialsProvider(
                StaticCredentialsProvider.create(AwsBasicCredentials.create(access, secret)))
            .forcePathStyle(true)
            .httpClientBuilder(
                UrlConnectionHttpClient.builder()
                    .connectionTimeout(Duration.ofSeconds(2))
                    .socketTimeout(Duration.ofSeconds(8)))
            .overrideConfiguration(c ->
                c.apiCallTimeout(Duration.ofSeconds(12))
                    .retryStrategy(
                        software.amazon.awssdk.retries.StandardRetryStrategy.builder()
                            .maxAttempts(1)
                            .build()))
            .build();
  }

  public void put(String key, byte[] bytes) {
    require();
    try {
      // The bucket is created only when absent; no public policy or ACL is installed.
      try {
        client.headBucket(b -> b.bucket(bucket));
      } catch (S3Exception ex) {
        if (ex.statusCode() != 404) throw ex;
        try {
          client.createBucket(b -> b.bucket(bucket));
        } catch (S3Exception race) {
          if (race.statusCode() != 409) throw race;
        }
      }
      client.putObject(
          b -> b.bucket(bucket).key(key).contentType("audio/wav"), RequestBody.fromBytes(bytes));
    } catch (RuntimeException ex) {
      throw unavailable();
    }
  }

  public byte[] read(String key) {
    require();
    try {
      var response = client.getObject(b -> b.bucket(bucket).key(key));
      try (response) {
        if (response.response().contentLength() > WaveAudio.MAX_BYTES) throw unavailable();
        byte[] bytes = response.readNBytes(WaveAudio.MAX_BYTES + 1);
        if (bytes.length > WaveAudio.MAX_BYTES) throw unavailable();
        return bytes;
      }
    } catch (NoSuchKeyException ex) {
      throw new PracticeProblem(
          HttpStatus.CONFLICT,
          "MEDIA_UPLOAD_MISSING",
          "No saved audio exists for this upload yet. Retry the original upload or discard the slot.",
          null);
    } catch (Exception ex) {
      throw unavailable();
    }
  }

  public byte[] range(String key, int start, int end) {
    require();
    try (var input =
        client.getObject(b -> b.bucket(bucket).key(key).range("bytes=" + start + "-" + end))) {
      byte[] bytes = input.readNBytes(end - start + 2);
      if (bytes.length != end - start + 1) throw unavailable();
      return bytes;
    } catch (Exception ex) {
      throw unavailable();
    }
  }

  public void delete(String key) {
    require();
    try {
      client.deleteObject(b -> b.bucket(bucket).key(key));
    } catch (RuntimeException ex) {
      throw unavailable();
    }
  }

  public void require() {
    if (client == null) throw unavailable();
  }

  private PracticeProblem unavailable() {
    return new PracticeProblem(
        HttpStatus.SERVICE_UNAVAILABLE,
        "MEDIA_STORAGE_UNAVAILABLE",
        "Private media storage is unavailable. Your saved state is retained; retry after recovery.",
        null);
  }

  @Override
  public void close() {
    if (client != null) client.close();
  }
}
