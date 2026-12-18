package com.axonivy.utils.smart.workflow.client;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.ws.rs.client.Entity;
import jakarta.ws.rs.client.WebTarget;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.MultivaluedHashMap;
import jakarta.ws.rs.core.Response;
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
    this.target = UriOverrideFilter.register(target);
  }

  @SuppressWarnings("unchecked")
  @Override
  public SuccessfulHttpResponse execute(HttpRequest request) throws HttpException, RuntimeException {
    var headers = new MultivaluedHashMap<String, Object>();
    headers.putAll((Map<? extends String, ? extends List<Object>>) request.headers());
    var content = contentType(headers);
    return HttpCancellationFeature.execute(target, URI.create(request.url()),
        builder -> builder.headers(headers).method(request.method().name(), Entity.entity(request.body(), content)),
        SmartHttpClient::readResponse);
  }

  private static SuccessfulHttpResponse readResponse(Response response) {
    if (response.getStatusInfo().getFamily() != Family.SUCCESSFUL) {
      throw new HttpException(response.getStatus(), response.readEntity(String.class));
    }
    return SuccessfulHttpResponse.builder()
        .statusCode(response.getStatus())
        .body(response.readEntity(String.class))
        .headers(response.getStringHeaders())
        .build();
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
