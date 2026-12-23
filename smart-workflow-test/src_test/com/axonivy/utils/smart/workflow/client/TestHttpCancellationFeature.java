package com.axonivy.utils.smart.workflow.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URI;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.axonivy.utils.ai.mock.MockOpenAI;
import com.axonivy.utils.smart.workflow.client.HttpCancellationFeature.ApacheExecBridge;
import com.axonivy.utils.smart.workflow.execution.internal.AgentExecution;
import com.axonivy.utils.smart.workflow.execution.internal.AgentExecution.StopCause;
import com.axonivy.utils.smart.workflow.execution.internal.AgentExecutionRegistry;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;
import com.axonivy.utils.smart.workflow.support.HttpClientTestSupport;

import ch.ivyteam.ivy.application.app.Application;
import ch.ivyteam.ivy.environment.Ivy;
import ch.ivyteam.test.RestResourceTest;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.http.client.HttpMethod;
import dev.langchain4j.http.client.HttpRequest;
import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

@RestResourceTest
class TestHttpCancellationFeature {

  @Test
  void configureBuilderFailsExplicitlyWhenConnectorBuilderIsIncompatible() {
    assertThatThrownBy(() -> ApacheExecBridge.configureBuilder(new Object()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining(Object.class.getName())
        .hasCauseInstanceOf(NoSuchMethodException.class);
  }

  @Test
  void reusedTargetRoutesConcurrentRequestsWithoutAccumulatingFilters() throws Exception {
    var target = Ivy.rest().client("langChain");
    var firstClient = new SmartHttpClient(target);
    int filters = target.getConfiguration().getInstances().size();
    var secondClient = new SmartHttpClient(target);
    HttpClientTestSupport.verifyConcurrentRouting(
        url -> firstClient.execute(mockPost(url)).body(),
        url -> secondClient.execute(mockPost(url)).body());
    assertThat(target.getConfiguration().getInstances()).hasSize(filters);
  }

  @Test
  void failedAndNestedReadsReleaseOnlyTheirOwnHandles() {
    var target = Ivy.rest().client("langChain");
    var client = new SmartHttpClient(target);
    // Verifies custom header + non-JSON Content-Type forwarding and handle release on HTTP 429.
    MockOpenAI.defineHttp((headers, body) -> {
      boolean valid = "limited".equals(headers.getHeaderString("X-Route-Tag"))
          && MediaType.TEXT_PLAIN_TYPE.isCompatible(headers.getMediaType())
          && "hello".equals(body);
      return Response.status(valid ? 429 : 400).entity("rate limited").build();
    });
    String echoBase = MockOpenAI.echoBaseUrl();
    var run = AgentExecution.forApplication(1, "Read failure");

    AgentExecutionRegistry.runBound(run, () -> {
      assertThatThrownBy(() -> client.execute(HttpRequest.builder()
          .url(OpenAiTestClient.localMockApiUrl("http"))
          .method(HttpMethod.POST)
          .addHeader("X-Requested-By", "ivy")
          .addHeader("X-Route-Tag", "limited")
          .addHeader("Content-Type", "text/plain")
          .body("hello")
          .build()))
          .isInstanceOfSatisfying(HttpException.class, ex -> assertThat(ex.statusCode()).isEqualTo(429));
      assertThat(run.activeResourceCount()).isZero();

      assertThatThrownBy(() -> HttpCancellationFeature.execute(target, URI.create(echoBase + "/failure"),
          builder -> builder.get(), _ -> {
            assertThat(run.activeResourceCount()).isOne();
            assertThat(client.execute(mockPost(echoBase + "/nested")).body()).isEqualTo("/nested");
            assertThat(run.activeResourceCount()).isOne();
            throw new IllegalStateException("cannot read body");
          })).hasMessage("cannot read body");
      assertThat(run.activeResourceCount()).isZero();
    });
  }

  @Test
  void missingCancellationFeatureRejectsAgentRequestBeforeDispatch() {
    var calls = new AtomicInteger();
    MockOpenAI.defineChat(_ -> {
      calls.incrementAndGet();
      return Response.ok().entity("{}").build();
    });
    var client = new SmartHttpClient(Ivy.rest().client("mockClient"));
    String url = OpenAiTestClient.localMockApiUrl("blocked") + "/chat/completions";
    var run = AgentExecution.forApplication(Application.current().id(), "Agent");

    assertThatThrownBy(() -> AgentExecutionRegistry.runBound(run, () -> client.execute(mockPost(url))))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("HttpCancellationFeature");
    assertThat(calls.get()).isZero();
  }

  @Test
  void stopBeforeFirstDispatchPreventsAnyRequest() {
    var calls = new AtomicInteger();
    MockOpenAI.defineChat(_ -> {
      calls.incrementAndGet();
      return Response.ok().entity("{}").build();
    });
    var client = new SmartHttpClient(Ivy.rest().client("langChain"));
    String url = OpenAiTestClient.localMockApiUrl("blocked") + "/chat/completions";
    var run = AgentExecution.forApplication(Application.current().id(), "PreStopped");
    run.stop(StopCause.individual(run.runId()));

    AgentExecutionRegistry.runBound(run, () ->
        assertThatThrownBy(() -> client.execute(mockPost(url)))
            .isInstanceOf(CircuitBreakerOpenException.class)
            .hasMessageContaining(run.runId().toString()));

    assertThat(calls.get()).isZero();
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

  private static HttpRequest mockPost(String url) {
    return HttpRequest.builder()
        .url(url)
        .method(HttpMethod.POST)
        .addHeader("X-Requested-By", "ivy")
        .body("{}")
        .build();
  }
}
