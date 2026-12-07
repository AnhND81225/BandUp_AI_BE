package com.bandup.practice.security;

import static org.junit.jupiter.api.Assertions.*;

import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.*;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import org.junit.jupiter.api.*;
import org.springframework.security.oauth2.jwt.JwtException;

class JwtValidationTest {
  static HttpServer server;
  static RSAKey key;
  static org.springframework.security.oauth2.jwt.JwtDecoder decoder;

  @BeforeAll
  static void start() throws Exception {
    key = new RSAKeyGenerator(2048).keyID("test-key").generate();
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    byte[] body = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
    server.createContext(
        "/jwks",
        e -> {
          e.getResponseHeaders().add("Content-Type", "application/json");
          e.sendResponseHeaders(200, body.length);
          e.getResponseBody().write(body);
          e.close();
        });
    server.start();
    decoder =
        new SecurityConfig()
            .decoder(
                "http://127.0.0.1:" + server.getAddress().getPort() + "/jwks",
                "https://issuer.example");
  }

  @AfterAll
  static void stop() {
    server.stop(0);
  }

  static String token(String issuer, String audience, Instant expiry, RSAKey signingKey)
      throws Exception {
    var jwt =
        new SignedJWT(
            new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test-key").build(),
            new JWTClaimsSet.Builder()
                .subject("learner")
                .issuer(issuer)
                .audience(audience)
                .issueTime(Date.from(Instant.now().minusSeconds(300)))
                .expirationTime(Date.from(expiry))
                .build());
    jwt.sign(new RSASSASigner(signingKey));
    return jwt.serialize();
  }

  @Test
  void validatesSignatureIssuerAudienceAndExpiration() throws Exception {
    var future = Instant.now().plusSeconds(300);
    assertEquals(
        "learner",
        decoder
            .decode(token("https://issuer.example", "bandup-practice", future, key))
            .getSubject());
    for (String bad :
        new String[] {
          token("https://evil.example", "bandup-practice", future, key),
          token("https://issuer.example", "other", future, key),
          token("https://issuer.example", "bandup-api", future, key),
          token("https://issuer.example", "bandup-content", future, key),
          token("https://issuer.example", "bandup-ai-tutor", future, key),
          token("https://issuer.example", "bandup-practice", Instant.now().minusSeconds(120), key),
          token(
              "https://issuer.example",
              "bandup-practice",
              future,
              new RSAKeyGenerator(2048).generate())
        }) assertThrows(JwtException.class, () -> decoder.decode(bad));
  }
}
