package com.axonivy.utils.smart.workflow.client;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.ws.rs.client.Entity;
import jakarta.ws.rs.client.WebTarget;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.MultivaluedHashMap;
import jakarta.ws.rs.core.Response.Status.Family;

import dev.langchain4j.exception.HttpException;
import dev.langchain4j.http.client.HttpClient;
import dev.langchain4j.http.client.HttpRequest;
import dev.langchain4j.http.client.SuccessfulHttpResponse;
import dev.langchain4j.http.client.sse.ServerSentEventListener;
import dev.langchain4j.http.client.sse.ServerSentEventParser;

public class SmartHttpClient implements HttpClient {

  private final WebTarget target;

  public SmartHttpClient(WebTarget target) {
    this.target = HttpAttempt.prepare(target);
  }

  @SuppressWarnings("unchecked")
  @Override
  public SuccessfulHttpResponse execute(HttpRequest request) throws HttpException, RuntimeException {
    var headers = new MultivaluedHashMap<String, Object>();
    headers.putAll((Map<? extends String, ? extends List<Object>>) request.headers());
    var content = contentType(headers);

    try (var attempt = HttpAttempt.open(target, request.url());
        var response = attempt.request().headers(headers)
            .method(request.method().name(), Entity.entity(request.body(), content))) {
      if (Family.SUCCESSFUL.equals(response.getStatusInfo().getFamily())) {
        return SuccessfulHttpResponse.builder()
            .statusCode(response.getStatus())
            .body(response.readEntity(String.class))
            .headers(response.getStringHeaders())
            .build();
      }
      throw new HttpException(response.getStatus(), response.readEntity(String.class));
    } catch (RuntimeException ex) {
      throw HttpAttempt.failure(ex);
    }
  }

  private static String contentType(MultivaluedHashMap<String, Object> headers) {
    List<Object> ct = headers.remove("Content-Type");
    return Optional.ofNullable(ct)
        .map(List::getFirst)
        .filter(String.class::isInstance)
        .map(String.class::cast)
        .orElse(MediaType.APPLICATION_JSON);
  }

  @Override
  public void execute(HttpRequest request, ServerSentEventParser parser, ServerSentEventListener listener) {
    throw new RuntimeException("not implemented");
  }
}
