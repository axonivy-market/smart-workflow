package com.axonivy.utils.smart.workflow.client;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.axonivy.utils.smart.workflow.execution.internal.AgentExecution;
import com.axonivy.utils.smart.workflow.execution.internal.AgentExecutionRegistry;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerSignal;
import com.axonivy.utils.smart.workflow.support.HttpClientTestSupport;
import com.axonivy.utils.smart.workflow.support.StalledHttpServer;

import ch.ivyteam.ivy.application.app.Application;
import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.environment.Ivy;
import ch.ivyteam.test.RestResourceTest;
import dev.langchain4j.http.client.HttpMethod;
import dev.langchain4j.http.client.HttpRequest;
import jakarta.ws.rs.client.Entity;

@RestResourceTest
class TestHttpClientCancellation {

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void completedTurnsReleaseHandlesAndOnlyTheLastRequestIsCancelled(boolean partialBody) throws Exception {
    var run = AgentExecution.forApplication(Application.current().id(), "OpenAI");
    var client = new SmartHttpClient(Ivy.rest().client("langChain"));
    HttpClientTestSupport.verifyOnlyLastRequestCancelled(run, partialBody,
        url -> client.execute(mockPost(url)).body());
  }

  @Test
  void unrelatedRestCallsDuringActiveExecutionAndOtherApplicationsStayRunning(AppFixture fixture) throws Exception {
    fixture.var("AI.CircuitBreaker.Enabled", "false");
    long appId = Application.current().id();
    try (var workers = Executors.newVirtualThreadPerTaskExecutor();
        var agentServer = new StalledHttpServer(false);
        var toolRestServer = new StalledHttpServer(false);
        var otherServer = new StalledHttpServer(false)) {
      var agentClient = new SmartHttpClient(Ivy.rest().client("langChain"));
      var otherClient = new SmartHttpClient(Ivy.rest().client("langChain"));
      var rawLangChainTarget = UriOverrideFilter.register(Ivy.rest().client("langChain"));

      // A raw Ivy REST call inside an agent is independent of the model request.
      var unrelatedDuringRun = workers.submit(() -> runInRegistry(appId, "ToolCaller", () -> {
        try (var resp = rawLangChainTarget.request()
            .property(UriOverrideFilter.URI_PROPERTY, URI.create(toolRestServer.url()))
            .post(Entity.json("{}"))) {
          assertThat(resp.readEntity(String.class)).contains("fresh");
        }
      }));
      var stoppedCall = workers.submit(() ->
          runInRegistry(appId, "StoppedAgent", () -> agentClient.execute(mockPost(agentServer.url()))));
      var unguardedCall = workers.submit(() -> otherClient.execute(mockPost(otherServer.url())).body());
      try {
        assertThat(agentServer.awaitStalled(5, SECONDS)).isTrue();
        assertThat(toolRestServer.awaitStalled(5, SECONDS)).isTrue();
        assertThat(otherServer.awaitStalled(5, SECONDS)).isTrue();

        AgentExecutionRegistry.shared().stopAll(appId + 999, "other app");
        assertThat(stoppedCall.isDone()).isFalse();

        CircuitBreakerSignal.stopAll();
        CircuitBreakerSignal.resumeAll();
        assertThat(agentServer.awaitAborted(3, SECONDS)).isTrue();
        assertThatThrownBy(() -> stoppedCall.get(3, SECONDS)).hasCauseInstanceOf(CircuitBreakerOpenException.class);
        assertThat(unguardedCall.isDone()).isFalse();
        assertThat(unrelatedDuringRun.isDone()).isFalse();
        assertThat(toolRestServer.isAborted()).isFalse();

        toolRestServer.release();
        otherServer.release();
        unrelatedDuringRun.get(3, SECONDS);
        assertThat(unguardedCall.get(3, SECONDS)).contains("fresh");
      } finally {
        CircuitBreakerSignal.resumeAll();
      }
    }
  }

  private static HttpRequest mockPost(String url) {
    return HttpRequest.builder()
        .url(url)
        .method(HttpMethod.POST)
        .addHeader("X-Requested-By", "ivy")
        .body("{}")
        .build();
  }

  private static void runInRegistry(long appId, String name, Runnable action) {
    AgentExecutionRegistry.runBound(AgentExecution.forApplication(appId, name), action);
  }
}
