package com.bandup.practice;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import static org.junit.jupiter.api.Assertions.*;
class ContentClientTest {
    @Test void exactVersionAndDelegatedTokenAreRequiredAndDependencyFailsClosed() throws Exception{
        UUID id=UUID.randomUUID(),version=UUID.randomUUID();var mode=new AtomicInteger(200);
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/api/v1/content/items/"+id,exchange->{
            assertEquals("Bearer test-delegated-token",exchange.getRequestHeaders().getFirst("Authorization"));assertEquals("versionId="+version,exchange.getRequestURI().getQuery());
            String body="{\"id\":\""+id+"\",\"versionId\":\""+version+"\",\"revision\":1,\"prompt\":\"Synthetic\",\"answer_key\":\"PRIVATE_KEY\"}";
            exchange.sendResponseHeaders(mode.get(),body.length());exchange.getResponseBody().write(body.getBytes(java.nio.charset.StandardCharsets.UTF_8));exchange.close();});server.start();
        try{
            var client=new ContentClient("http://127.0.0.1:"+server.getAddress().getPort(),new tools.jackson.databind.ObjectMapper());
            var jwt=Jwt.withTokenValue("test-delegated-token").header("alg","RS256").subject("learner").build();assertEquals(id.toString(),client.current(jwt,id,version).get("id"));assertFalse(client.current(jwt,id,version).containsKey("answer_key"));
            mode.set(404);var absent=assertThrows(PracticeProblem.class,()->client.current(jwt,id,version));assertEquals(404,absent.getStatusCode().value());
            mode.set(503);assertEquals(503,assertThrows(PracticeProblem.class,()->client.current(jwt,id,version)).getStatusCode().value());
        }finally{server.stop(0);}
    }
}
