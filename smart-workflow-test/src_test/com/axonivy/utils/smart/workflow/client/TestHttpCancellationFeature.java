package com.axonivy.utils.smart.workflow.client;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.axonivy.utils.smart.workflow.client.HttpCancellationFeature.ApacheExecBridge;
import com.axonivy.utils.smart.workflow.execution.internal.AgentExecution;
import com.axonivy.utils.smart.workflow.execution.internal.AgentExecution.StopCause;
import com.axonivy.utils.smart.workflow.execution.internal.AgentExecutionRegistry;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;
import com.axonivy.utils.smart.workflow.model.azureopenai.internal.client.SmartAzureHttpClient;
import com.azure.core.util.Context;
import com.sun.net.httpserver.HttpServer;

import ch.ivyteam.ivy.environment.Ivy;
import ch.ivyteam.ivy.environment.IvyTest;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.http.client.HttpMethod;
import dev.langchain4j.http.client.HttpRequest;
import jakarta.ws.rs.ProcessingException;

@IvyTest
class TestHttpCancellationFeature {

  @Test
  void configureBuilderFailsExplicitlyWhenConnectorBuilderIsIncompatible() {
    assertThatThrownBy(() -> ApacheExecBridge.configureBuilder(new Object()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining(Object.class.getName())
        .hasCauseInstanceOf(NoSuchMethodException.class);
  }

  @Test
  void reusedTargetRoutesBothClientsWithoutAccumulatingFilters() throws Exception {
    var target = Ivy.rest().client("langChain");
    var client = new SmartHttpClient(target);
    int filters = target.getConfiguration().getInstances().size();
    var azure = new SmartAzureHttpClient(target);
    var server = startEchoServer();
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      String base = "http://127.0.0.1:" + server.getAddress().getPort();
      Function<String, String> openAiPost = path -> client.execute(HttpRequest.builder()
          .url(base + path).method(HttpMethod.POST).body("{}").build()).body();
      Function<String, String> azurePost = path -> azure.sendSync(new com.azure.core.http.HttpRequest(
          com.azure.core.http.HttpMethod.POST, base + path).setBody("{}"), Context.NONE).getBodyAsString().block();

      for (var post : List.of(openAiPost, azurePost)) {
        assertThat(post.apply("/one?a=1")).isEqualTo("/one?a=1");
        assertThat(post.apply("/two?b=2")).isEqualTo("/two?b=2");
      }
      var requests = new ArrayList<Future<?>>();
      for (int i = 0; i < 16; i++) {
        String path = "/route?index=" + i;
        var post = i % 2 == 0 ? openAiPost : azurePost;
        requests.add(pool.submit(() -> assertThat(post.apply(path)).isEqualTo(path)));
      }
      for (var request : requests) {
        request.get(5, SECONDS);
      }
      assertThat(target.getConfiguration().getInstances()).hasSize(filters);
    } finally {
      server.stop(0);
    }
  }

  @Test
  void failedAndNestedReadsReleaseOnlyTheirOwnHandles() throws Exception {
    var target = Ivy.rest().client("langChain");
    var client = new SmartHttpClient(target);
    var server = startEchoServer();
    try {
      String base = "http://127.0.0.1:" + server.getAddress().getPort();
      var run = AgentExecution.forApplication(1, "Read failure");
      AgentExecutionRegistry.runBound(run, () -> {
        assertThatThrownBy(() -> client.execute(HttpRequest.builder().url(base + "/limit")
            .method(HttpMethod.POST).addHeader("X-Route-Tag", "limited")
            .addHeader("Content-Type", "text/plain").body("hello").build()))
            .isInstanceOfSatisfying(HttpException.class, ex -> assertThat(ex.statusCode()).isEqualTo(429));
        assertThat(run.activeResourceCount()).isZero();

        assertThatThrownBy(() -> HttpCancellationFeature.execute(target, URI.create(base + "/failure"),
            builder -> builder.get(), _ -> {
              assertThat(run.activeResourceCount()).isOne();
              assertThat(client.execute(HttpRequest.builder().url(base + "/nested")
                  .method(HttpMethod.POST).body("{}").build()).body()).isEqualTo("/nested");
              assertThat(run.activeResourceCount()).isOne();
              throw new IllegalStateException("cannot read body");
            })).hasMessage("cannot read body");
        assertThat(run.activeResourceCount()).isZero();
      });
    } finally {
      server.stop(0);
    }
  }

  private static HttpServer startEchoServer() throws IOException {
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/", exchange -> {
      try (exchange) {
        exchange.getRequestBody().readAllBytes();
        var body = exchange.getRequestURI().toString().getBytes(UTF_8);
        var headers = exchange.getRequestHeaders();
        boolean limited = "limited".equals(headers.getFirst("X-Route-Tag"))
            && headers.getFirst("Content-Type").startsWith("text/plain");
        exchange.sendResponseHeaders(limited ? 429 : 200, body.length);
        exchange.getResponseBody().write(body);
      }
    });
    server.start();
    return server;
  }

  @Test
  void unwrapPreservesNormalFailureAndTranslatesStoppedExecution() {
    var ordinary = new ProcessingException(new IOException("timeout"));
    assertThat(HttpCancellationFeature.unwrap(ordinary)).isSameAs(ordinary);

    var wrappedStop = new ProcessingException(new CircuitBreakerOpenException("stopped"));
    assertThat(HttpCancellationFeature.unwrap(wrappedStop))
        .isInstanceOf(CircuitBreakerOpenException.class)
        .hasMessage("stopped");

    var wrappedAbort = new ProcessingException(new AgentExecution.Aborted("aborted"));
    assertThat(HttpCancellationFeature.unwrap(wrappedAbort))
        .isInstanceOf(AgentExecution.Aborted.class)
        .hasMessage("aborted");

    var run = AgentExecution.forApplication(1L, "Stopped");
    run.stop(StopCause.circuitBreaker("breaker"));
    AgentExecutionRegistry.runBound(run, () ->
        assertThat(HttpCancellationFeature.unwrap(ordinary))
            .isInstanceOf(CircuitBreakerOpenException.class)
            .hasMessage("breaker"));
  }
}
