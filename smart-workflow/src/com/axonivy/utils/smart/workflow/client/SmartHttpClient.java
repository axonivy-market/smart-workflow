package com.axonivy.utils.smart.workflow.client;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.client.ClientRequestContext;
import jakarta.ws.rs.client.ClientRequestFilter;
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
  private final boolean fixedEndpoint;

  public SmartHttpClient(WebTarget target) {
    this(target, false);
  }

  SmartHttpClient(WebTarget target, boolean fixedEndpoint) {
    this.target = target;
    this.fixedEndpoint = fixedEndpoint;
  }

  @Override
  public SuccessfulHttpResponse execute(HttpRequest request) throws HttpException, RuntimeException {
    try (var response = send(request)) {
      if (Family.SUCCESSFUL.equals(response.getStatusInfo().getFamily())) {
        return SuccessfulHttpResponse.builder()
            .statusCode(response.getStatus())
            .body(response.readEntity(String.class))
            .headers(response.getStringHeaders())
            .build();
      }

      throw new HttpException(response.getStatus(), response.readEntity(String.class));
    }
  }

  private Response send(HttpRequest request) {
    if (fixedEndpoint) {
      return target.request(MediaType.APPLICATION_JSON)
          .method(request.method().name(), Entity.json(request.body()));
    }

    var headers = new MultivaluedHashMap<String, Object>();
    request.headers().forEach((name, values) -> headers.put(name, new ArrayList<>(values)));
    var content = contentType(headers);
    target.register(new UriFilter(request), Priorities.AUTHENTICATION);
    return target.request()
        .headers(headers)
        .method(request.method().name(), Entity.entity(request.body(), content));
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

  /**
   * Override default resolved URI from rest-clients.yaml configuration by LangChain URI.
   */
  private static class UriFilter implements ClientRequestFilter {

    private final HttpRequest request;

    private UriFilter(HttpRequest request) {
      this.request = request;
    }

    @Override
    public void filter(ClientRequestContext context) throws IOException {
      context.setUri(URI.create(request.url()));
    }
  }

}
