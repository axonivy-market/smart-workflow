package com.axonivy.utils.smart.workflow.client;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.axonivy.utils.smart.workflow.execution.internal.AgentExecution;
import com.axonivy.utils.smart.workflow.execution.internal.AgentExecutionRegistry;
import com.axonivy.utils.smart.workflow.guardrails.GuardrailCollector;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerSignal;
import com.axonivy.utils.smart.workflow.guardrails.input.AiPromptInjectionInputGuardrail;
import com.axonivy.utils.smart.workflow.model.ChatModelFactory.AiConf;
import com.axonivy.utils.smart.workflow.model.azureopenai.internal.AzureOpenAiServiceConnector;
import com.axonivy.utils.smart.workflow.model.azureopenai.internal.client.SmartAzureHttpClientProvider;
import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiServiceConnector.OpenAiConf;
import com.axonivy.utils.smart.workflow.test.ExecutionLifecycleTestData;
import com.azure.core.http.HttpMethod;
import com.azure.core.http.HttpPipelineBuilder;
import com.azure.core.http.HttpRequest;
import com.azure.core.http.policy.RequestRetryCondition;
import com.azure.core.http.policy.RetryPolicy;
import com.azure.core.http.policy.RetryStrategy;
import com.azure.core.util.Context;

import ch.ivyteam.ivy.application.app.Application;
import ch.ivyteam.ivy.bpm.engine.client.BpmClient;
import ch.ivyteam.ivy.bpm.engine.client.element.BpmElement;
import ch.ivyteam.ivy.bpm.engine.client.element.BpmProcess;
import ch.ivyteam.ivy.bpm.error.BpmError;
import ch.ivyteam.ivy.bpm.exec.client.IvyProcessTest;
import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.environment.Ivy;
import ch.ivyteam.ivy.request.async.IvyAsyncExecutor;
import ch.ivyteam.ivy.security.exec.Sudo;
import jakarta.ws.rs.client.Entity;

@IvyProcessTest
class TestInFlightCircuitBreaker {
  private static final BpmElement AGENT = BpmProcess.name("SelfContainedAgent").elementName("call(String)");
  private static final BpmElement STOP_A_THEN_B = BpmProcess.name("ExecutionLifecycleTest").elementName("stopAThenRunB");
  private static final BpmElement TIMEOUT_AGENT = BpmProcess.name("ExecutionLifecycleTest").elementName("timeoutAgent");

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void stopAllCancelsInFlightAgentAndAllowsResume(boolean partialBody, BpmClient client, AppFixture fixture)
      throws Exception {
    long appId = Application.current().id();
    try (var server = StalledServer.stalled(1, partialBody)) {
      configureOpenAi(fixture, server);
      var req = client.start().subProcess(AGENT).withParam("invoiceContent", "Invoice").as().systemUser();
      var running = IvyAsyncExecutor.create().get(() -> Sudo.get(() -> req.execute().subResult()));
      try {
        assertThat(server.stalled.await(10, SECONDS)).isTrue();
        var active = AgentExecutionRegistry.shared().list(appId);
        assertThat(active).hasSize(1);
        assertThat(active.getFirst().elementName()).isEqualTo("Invoice Analyzer Agent");

        client.start().process(BpmProcess.name("ApplicationScope").elementName("stopApplicationAgents")).execute();

        assertThat(Ivy.var().get("AI.CircuitBreaker.Enabled")).isEqualTo("true");
        assertThat(server.aborted.await(3, SECONDS)).isTrue();
        var stopped = running.get(3, SECONDS);
        assertThat(stopped.param("isStopped", Boolean.class)).isTrue();
        assertThat(stopped.param("analysisResult", String.class)).isNullOrEmpty();
        assertThat(server.requests.get()).isOne();
        assertThat(AgentExecutionRegistry.shared().list(appId)).isEmpty();

        // While breaker is enabled, a new invocation cannot reach the provider
        var blocked = client.start().subProcess(AGENT).withParam("invoiceContent", "Blocked").as().systemUser()
            .execute().subResult();
        assertThat(blocked.param("isStopped", Boolean.class)).isTrue();
        assertThat(server.requests.get()).isOne();

        CircuitBreakerSignal.resumeAll();
        assertThat(Ivy.var().get("AI.CircuitBreaker.Enabled")).isEqualTo("false");
        var fresh = client.start().subProcess(AGENT).withParam("invoiceContent", "Invoice").as().systemUser()
            .execute().subResult();
        assertThat(fresh.param("isStopped", Boolean.class)).isFalse();
        assertThat(fresh.param("analysisResult", String.class)).isEqualTo("fresh");
        assertThat(server.requests.get()).isEqualTo(2);
      } finally {
        CircuitBreakerSignal.resumeAll();
      }
    }
  }

  @ParameterizedTest
  @CsvSource({"OpenAI,false", "OpenAI,true", "Azure,false", "Azure,true"})
  void completedTurnsReleaseHandlesAndOnlyTheLastRequestIsCancelled(
      String provider, boolean partialBody, AppFixture fixture) throws Exception {
    fixture.var("AI.CircuitBreaker.Enabled", "false");
    long appId = Application.current().id();
    var run = AgentExecution.forApplication(appId, provider);
    var registry = AgentExecutionRegistry.shared();
    var send = dispatcher(provider);
    try (var fast = StalledServer.stalled(0, false);
        var last = StalledServer.stalled(1, partialBody)) {
      var task = IvyAsyncExecutor.create().run(() -> AgentExecutionRegistry.runBound(run, () -> {
        for (int i = 0; i < 12; i++) {
          send.apply(fast.url());
          assertThat(run.activeResourceCount()).as("after turn %d", i + 1).isZero();
          assertThat(registry.list(appId)).containsExactly(run.snapshot());
        }
        send.apply(last.url());
      }));

      assertThat(last.stalled.await(10, SECONDS)).isTrue();
      assertThat(run.activeResourceCount()).isOne();
      CircuitBreakerSignal.stopAll();
      assertThat(last.aborted.await(3, SECONDS)).isTrue();
      assertThatThrownBy(() -> task.get(3, SECONDS)).hasRootCauseInstanceOf(CircuitBreakerOpenException.class);
      assertThat(last.requests.get()).isOne();
      assertThat(run.activeResourceCount()).isZero();
      assertThat(registry.list(appId)).isEmpty();
    } finally {
      CircuitBreakerSignal.resumeAll();
    }
  }

  private static Function<String, ?> dispatcher(String provider) {
    if ("Azure".equals(provider)) {
      var pipeline = new HttpPipelineBuilder()
          .policies(new RetryPolicy(AzureOpenAiServiceConnector.retryOptions()))
          .httpClient(new SmartAzureHttpClientProvider().createInstance())
          .build();
      return url -> pipeline.sendSync(azurePost(url), Context.NONE);
    }
    var client = new SmartHttpClient(Ivy.rest().client("langChain"));
    return url -> client.execute(openAiPost(url));
  }

  @Test
  void stopBeforeFirstDispatchPreventsAnyProviderRequest(AppFixture fixture) throws Exception {
    fixture.var("AI.CircuitBreaker.Enabled", "false");
    long appId = Application.current().id();
    var openAiClient = new SmartHttpClient(Ivy.rest().client("langChain"));
    var azureClient = new SmartAzureHttpClientProvider().createInstance();

    try (var server = StalledServer.stalled(0, false)) {
      var run = AgentExecution.forApplication(appId, "PreStopped");
      run.stop(AgentExecution.StopCause.individual(run.runId()));

      AgentExecutionRegistry.runBound(run, () -> {
        assertThatThrownBy(() -> openAiClient.execute(openAiPost(server.url())))
            .isInstanceOf(CircuitBreakerOpenException.class)
            .hasMessageContaining(run.runId().toString());

        assertThatThrownBy(() -> azureClient.sendSync(azurePost(server.url()), Context.NONE))
            .isInstanceOf(CircuitBreakerOpenException.class)
            .hasMessageContaining(run.runId().toString());
      });

      assertThat(server.requests.get()).isZero();
    }
  }

  @Test
  void stopDuringRetryBackoffFollowedByImmediateResumeSendsNoFurtherRetry(AppFixture fixture) throws Exception {
    fixture.var("AI.CircuitBreaker.Enabled", "false");
    long appId = Application.current().id();
    var baseRetry = AzureOpenAiServiceConnector.retryOptions();
    var enteredBackoff = new CountDownLatch(1);
    var releaseBackoff = new CountDownLatch(1);
    var lastRetryDecision = new AtomicBoolean(true);

    var controlledStrategy = new RetryStrategy() {
      @Override
      public int getMaxRetries() {
        return baseRetry.getExponentialBackoffOptions().getMaxRetries();
      }

      @Override
      public Duration calculateRetryDelay(int retryAttempts) {
        enteredBackoff.countDown();
        awaitQuietly(releaseBackoff);
        return Duration.ZERO;
      }

      @Override
      public boolean shouldRetryCondition(RequestRetryCondition condition) {
        boolean shouldRetry = baseRetry.getShouldRetryCondition().test(condition);
        lastRetryDecision.set(shouldRetry);
        return shouldRetry;
      }
    };

    var pipeline = new HttpPipelineBuilder()
        .policies(new RetryPolicy(controlledStrategy))
        .httpClient(new SmartAzureHttpClientProvider().createInstance())
        .build();

    try (var server = StalledServer.status(502)) {
      var running = IvyAsyncExecutor.create().run(() ->
          runInRegistry(appId, "AzureRetryBackoff", () -> pipeline.sendSync(azurePost(server.url()), Context.NONE)));
      try {
        // Wait deterministically until Azure's RetryPolicy has decided to retry and entered backoff
        assertThat(enteredBackoff.await(5, SECONDS)).isTrue();
        assertThat(server.requests.get()).isOne();

        CircuitBreakerSignal.stopAll();
        // Immediately resume while Azure's retry backoff is still waiting
        CircuitBreakerSignal.resumeAll();
        releaseBackoff.countDown();

        assertThatThrownBy(() -> running.get(5, SECONDS))
            .hasRootCauseInstanceOf(CircuitBreakerOpenException.class);
        assertThat(lastRetryDecision.get()).isFalse();
        assertThat(server.requests.get()).isOne();
      } finally {
        releaseBackoff.countDown();
        CircuitBreakerSignal.resumeAll();
        try {
          running.get(5, SECONDS);
        } catch (Exception ignored) {
          // Ensure worker finishes unregistering before next test
        }
      }
    }
  }

  @Test
  void individualStopCancelsAgentAAndNextAgentBCompletesInSameWorkflowWithoutResume(
      BpmClient client, AppFixture fixture) throws Exception {
    long appId = Application.current().id();
    try (var server = StalledServer.stalled(1, false)) {
      configureOpenAi(fixture, server);
      var req = client.start().process(STOP_A_THEN_B).as().systemUser();
      var running = IvyAsyncExecutor.create().get(() -> Sudo.get(() -> req.execute()));
      assertThat(server.stalled.await(10, SECONDS)).isTrue();
      var active = AgentExecutionRegistry.shared().list(appId);
      assertThat(active).hasSize(1);
      var snapA = active.getFirst();
      assertThat(snapA.elementName()).isEqualTo("Agent A");
      assertThat(snapA.caseId()).isPresent();
      assertThat(snapA.taskId()).isPresent();
      assertThat(snapA.requestId()).isPresent();
      assertThat(snapA.caseStartElementId()).isPresent();

      assertThat(AgentExecutionRegistry.shared().stop(snapA.runId())).isTrue();
      assertThat(server.aborted.await(3, SECONDS)).isTrue();

      var result = running.get(5, SECONDS);
      ExecutionLifecycleTestData data = result.data().last();
      assertThat(data.getStoppedA()).isTrue();
      assertThat(data.getResultA()).isNullOrEmpty();
      assertThat(data.getErrorCode()).isEqualTo("smartworkflow:stop");
      assertThat(data.getErrorMessage()).contains(snapA.runId().toString());
      assertThat(data.getStoppedB()).isNotEqualTo(Boolean.TRUE);
      assertThat(data.getResultB()).isEqualTo("fresh");
      assertThat(server.requests.get()).isEqualTo(2);
      assertThat(Ivy.var().get("AI.CircuitBreaker.Enabled")).isEqualTo("false");
      assertThat(AgentExecutionRegistry.shared().list(appId)).isEmpty();
    }
  }

  @Test
  void ivyProgramTimeoutCallsAbortWithoutTrippingCircuitBreakerOrStopBoundary(BpmClient client, AppFixture fixture)
      throws Exception {
    long appId = Application.current().id();
    try (var server = StalledServer.stalled(1, false)) {
      configureOpenAi(fixture, server);
      var req = client.start().process(TIMEOUT_AGENT).as().systemUser();
      var running = IvyAsyncExecutor.create().get(() -> Sudo.get(() -> req.execute()));
      assertThat(server.stalled.await(10, SECONDS)).isTrue();
      // Ivy's 1-second timeout must invoke AgentProgramExecution.abort() and close the socket
      assertThat(server.aborted.await(5, SECONDS)).isTrue();
      assertThatThrownBy(() -> running.get(5, SECONDS))
          .hasCauseInstanceOf(BpmError.class)
          .satisfies(ex -> {
            var bpm = (BpmError) ex.getCause();
            assertThat(bpm.getErrorCode()).isEqualTo("ivy:error:program:timeout");
          });
      assertThat(Ivy.var().get("AI.CircuitBreaker.Enabled")).isEqualTo("false");
      assertThat(AgentExecutionRegistry.shared().list(appId)).isEmpty();
    }
  }

  @Test
  void unrelatedRestCallsDuringActiveExecutionAndOtherApplicationsStayRunning(AppFixture fixture) throws Exception {
    fixture.var("AI.CircuitBreaker.Enabled", "false");
    long appId = Application.current().id();
    try (var workers = Executors.newVirtualThreadPerTaskExecutor();
        var agentServer = StalledServer.stalled(1, false);
        var toolRestServer = StalledServer.stalled(1, false);
        var otherServer = StalledServer.stalled(1, false)) {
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
          runInRegistry(appId, "StoppedAgent", () -> agentClient.execute(openAiPost(agentServer.url()))));
      var unguardedCall = workers.submit(() -> otherClient.execute(openAiPost(otherServer.url())).body());
      try {
        assertThat(agentServer.stalled.await(5, SECONDS)).isTrue();
        assertThat(toolRestServer.stalled.await(5, SECONDS)).isTrue();
        assertThat(otherServer.stalled.await(5, SECONDS)).isTrue();

        AgentExecutionRegistry.shared().stopAll(appId + 999, "other app");
        assertThat(stoppedCall.isDone()).isFalse();

        CircuitBreakerSignal.stopAll();
        CircuitBreakerSignal.resumeAll();
        assertThat(agentServer.aborted.await(3, SECONDS)).isTrue();
        assertThatThrownBy(() -> stoppedCall.get(3, SECONDS)).hasCauseInstanceOf(CircuitBreakerOpenException.class);
        assertThat(unguardedCall.isDone()).isFalse();
        assertThat(unrelatedDuringRun.isDone()).isFalse();
        assertThat(toolRestServer.aborted.getCount()).isOne();

        toolRestServer.release();
        otherServer.release();
        unrelatedDuringRun.get(3, SECONDS);
        assertThat(unguardedCall.get(3, SECONDS)).contains("fresh");
      } finally {
        CircuitBreakerSignal.resumeAll();
      }
    }
  }

  @Test
  void openBreakerSkipsClassifierAndModel(BpmClient client, AppFixture fixture) throws Exception {
    try (var server = StalledServer.stalled(0, false)) {
      configureOpenAi(fixture, server);
      fixture.var(GuardrailCollector.DEFAULT_INPUT_GUARDRAILS, AiPromptInjectionInputGuardrail.class.getSimpleName());
      fixture.var("AI.CircuitBreaker.Enabled", "true");

      var result = client.start().subProcess(AGENT).withParam("invoiceContent", "Blocked").as().systemUser()
          .execute().subResult();

      assertThat(result.param("isStopped", Boolean.class)).isTrue();
      assertThat(server.requests.get()).isZero();
    }
  }

  @Test
  void missingCancellationFeatureRejectsAgentRequestBeforeDispatch() throws Exception {
    var client = new SmartHttpClient(Ivy.rest().client("mockClient"));
    try (var server = StalledServer.stalled(0, false)) {
      assertThatThrownBy(() -> runInRegistry(Application.current().id(), "Agent",
          () -> client.execute(openAiPost(server.url()))))
          .isInstanceOf(IllegalStateException.class).hasMessageContaining("HttpCancellationFeature");
      assertThat(server.requests.get()).isZero();
    }
  }

  @Test
  void promptInjectionClassifierPropagatesStopWithoutFallback(AppFixture fixture) throws Exception {
    long appId = Application.current().id();
    try (var server = StalledServer.stalled(1, false)) {
      configureOpenAi(fixture, server);
      fixture.var(AiPromptInjectionInputGuardrail.Var.MODEL, "custom-classifier");
      var task = IvyAsyncExecutor.create().run(() ->
          runInRegistry(appId, "Classifier", () -> new AiPromptInjectionInputGuardrail().evaluate("Check this prompt")));
      try {
        assertThat(server.stalled.await(10, SECONDS)).isTrue();
        CircuitBreakerSignal.stopAll();
        assertThatThrownBy(() -> task.get(3, SECONDS)).hasRootCauseInstanceOf(CircuitBreakerOpenException.class);
        assertThat(server.requests.get()).isOne();
      } finally {
        CircuitBreakerSignal.resumeAll();
      }
    }
  }

  private static dev.langchain4j.http.client.HttpRequest openAiPost(String url) {
    return dev.langchain4j.http.client.HttpRequest.builder()
        .url(url).method(dev.langchain4j.http.client.HttpMethod.POST).body("{}").build();
  }

  private static HttpRequest azurePost(String url) {
    return new HttpRequest(HttpMethod.POST, url).setBody("{}");
  }

  private static void runInRegistry(long appId, String name, Runnable action) {
    AgentExecutionRegistry.runBound(AgentExecution.forApplication(appId, name), action);
  }

  private static void awaitQuietly(CountDownLatch latch) {
    try {
      latch.await(5, SECONDS);
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
    }
  }

  private static void configureOpenAi(AppFixture fixture, StalledServer server) {
    fixture.var("AI.CircuitBreaker.Enabled", "false");
    fixture.var(AiConf.DEFAULT_PROVIDER, "OpenAI");
    fixture.var(OpenAiConf.BASE_URL, server.url());
    fixture.var(OpenAiConf.API_KEY, "local");
  }

  private static final class StalledServer implements AutoCloseable {
    private static final String OK_BODY = """
        {"id":"1","object":"chat.completion","created":1,"model":"gpt-4.1-mini",
         "choices":[{"index":0,"message":{"role":"assistant","content":"fresh"},"finish_reason":"stop"}],
         "usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}
        """;
    private final int status;
    private final String body;
    private final int stalls;
    private final boolean partial;
    private final ServerSocket listener;
    private volatile boolean released;
    final CountDownLatch stalled;
    final CountDownLatch aborted;
    final AtomicInteger requests = new AtomicInteger();

    static StalledServer stalled(int stalls, boolean partial) throws IOException {
      return new StalledServer(200, OK_BODY, stalls, partial);
    }

    static StalledServer status(int status) throws IOException {
      return new StalledServer(status, "{\"error\":\"retryable\"}", 0, false);
    }

    private StalledServer(int status, String body, int stalls, boolean partial) throws IOException {
      this.status = status;
      this.body = body;
      this.stalls = stalls;
      this.partial = partial;
      this.stalled = new CountDownLatch(stalls);
      this.aborted = new CountDownLatch(stalls);
      this.listener = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
      Thread.ofVirtual().start(() -> {
        while (!listener.isClosed()) {
          try {
            var socket = listener.accept();
            Thread.ofVirtual().start(() -> handle(socket));
          } catch (IOException ignored) {
            break;
          }
        }
      });
    }

    String url() {
      return "http://127.0.0.1:" + listener.getLocalPort();
    }

    void release() {
      released = true;
    }

    private void handle(Socket socket) {
      try (socket) {
        socket.setSoTimeout(3000);
        var in = readHttpRequest(socket);
        String reason = status == 200 ? "OK" : "Service Unavailable";
        var response = "HTTP/1.1 " + status + " " + reason
            + "\r\nContent-Type: application/json\r\nConnection: close\r\nContent-Length: "
            + body.length() + "\r\n\r\n" + body;
        var out = socket.getOutputStream();
        if (requests.incrementAndGet() <= stalls) {
          int split = partial ? response.indexOf("\r\n\r\n") + 20 : 0;
          out.write(response.substring(0, split).getBytes(US_ASCII));
          out.flush();
          response = response.substring(split);
          socket.setSoTimeout(100);
          stalled.countDown();
          while (!released) {
            try {
              if (in.read() == -1) {
                aborted.countDown();
                return;
              }
            } catch (SocketTimeoutException waiting) {
              continue;
            } catch (SocketException reset) {
              aborted.countDown();
              return;
            }
          }
        }
        out.write(response.getBytes(US_ASCII));
        out.flush();
      } catch (IOException ignored) {
      }
    }

    private static DataInputStream readHttpRequest(Socket socket) throws IOException {
      var in = new DataInputStream(socket.getInputStream());
      var headers = new StringBuilder();
      while (!headers.toString().endsWith("\r\n\r\n")) {
        headers.append((char) in.readUnsignedByte());
      }
      int contentLength = headers.toString().lines().map(String::toLowerCase)
          .filter(l -> l.startsWith("content-length:"))
          .mapToInt(l -> Integer.parseInt(l.split(":")[1].trim())).findFirst().orElse(0);
      in.skipNBytes(contentLength);
      return in;
    }

    @Override
    public void close() throws IOException {
      release();
      listener.close();
    }
  }
}
