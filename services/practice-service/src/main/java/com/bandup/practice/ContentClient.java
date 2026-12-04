package com.bandup.practice;
import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
@Component
class ContentClient {
    private final String base;
    private final ObjectMapper mapper;
    private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).followRedirects(HttpClient.Redirect.NEVER).build();
    ContentClient(@Value("${CONTENT_URL:http://content-service:8082}") String base,ObjectMapper mapper){this.base=base;this.mapper=mapper;}
    Map<String,Object> current(Jwt jwt,UUID id,UUID version){
        try {
            var request=HttpRequest.newBuilder(URI.create(base+"/api/v1/content/items/"+id+"?versionId="+version)).timeout(Duration.ofSeconds(4)).header("Authorization","Bearer "+jwt.getTokenValue()).GET().build();
            var response=client.send(request,HttpResponse.BodyHandlers.ofString());
            if(response.statusCode()==404)throw new PracticeProblem(HttpStatus.NOT_FOUND,"CONTENT_NOT_AVAILABLE","This exact content version is no longer available. Your draft is retained; return to the catalog to select an eligible task.",null);
            if(response.statusCode()!=200)throw new IllegalStateException("Content lookup unavailable");
            var data=mapper.readValue(response.body(),new tools.jackson.core.type.TypeReference<Map<String,Object>>(){});
            if(!id.toString().equals(data.get("id"))||!version.toString().equals(data.get("versionId"))||!(data.get("revision") instanceof Number)||!(data.get("prompt") instanceof String))throw new IllegalStateException("Content response mismatch");
            var snapshot=new LinkedHashMap<String,Object>();
            for(String field:List.of("id","versionId","revision","skillId","track","type","language","title","objective","prompt","minutes","minWords","contentHash"))
                if(data.containsKey(field))snapshot.put(field,data.get(field));
            if(data.get("source") instanceof Map<?,?> source){var safe=new LinkedHashMap<String,Object>();for(String field:List.of("id","label","attribution"))if(source.containsKey(field))safe.put(field,source.get(field));snapshot.put("source",safe);}
            return snapshot;
        } catch(PracticeProblem ex){throw ex;}
        catch(java.net.http.HttpTimeoutException ex){throw new PracticeProblem(HttpStatus.GATEWAY_TIMEOUT,"SERVICE_TIMEOUT","Content verification timed out. Keep your draft and check the current state before retrying.",null);}
        catch(Exception ex){if(ex instanceof InterruptedException)Thread.currentThread().interrupt();
            throw new PracticeProblem(HttpStatus.SERVICE_UNAVAILABLE,"SERVICE_TEMPORARILY_UNAVAILABLE","Content eligibility could not be verified. Your draft is retained; retry a read before submitting.",null);}
    }
}
