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
import java.net.http.HttpTimeoutException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ServerSocketFactory;
import javax.net.ssl.SSLServerSocket;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerSignal;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.internal.VariableCircuitBreakerSignal;
import com.axonivy.utils.smart.workflow.guardrails.input.AiPromptInjectionInputGuardrail;
import com.axonivy.utils.smart.workflow.model.ChatModelFactory.AiConf;
import com.axonivy.utils.smart.workflow.model.azureopenai.internal.AzureOpenAiServiceConnector;
import com.axonivy.utils.smart.workflow.model.azureopenai.internal.client.SmartAzureHttpClientProvider;
import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiServiceConnector.OpenAiConf;
import com.azure.core.http.HttpMethod;
import com.azure.core.http.HttpPipelineBuilder;
import com.azure.core.http.HttpRequest;
import com.azure.core.http.policy.RetryPolicy;
import com.azure.core.util.Context;

import ch.ivyteam.ivy.application.app.Application;
import ch.ivyteam.ivy.application.project.Project;
import ch.ivyteam.ivy.bpm.engine.client.BpmClient;
import ch.ivyteam.ivy.bpm.engine.client.element.BpmElement;
import ch.ivyteam.ivy.bpm.engine.client.element.BpmProcess;
import ch.ivyteam.ivy.bpm.exec.client.IvyProcessTest;
import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.environment.Ivy;
import ch.ivyteam.ivy.request.IRequest;
import ch.ivyteam.ivy.request.async.IvyAsyncExecutor;
import ch.ivyteam.ivy.request.async.IvyAsyncExecutor.ExecutorOptions;
import ch.ivyteam.ivy.rest.client.IRestClientContext;
import ch.ivyteam.ivy.security.ISession;
import ch.ivyteam.ivy.security.exec.Sudo;
import dev.langchain4j.exception.HttpException;
import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.client.ClientRequestFilter;

@IvyProcessTest
class TestInFlightCircuitBreaker {
  private static final BpmElement AGENT = BpmProcess.name("SelfContainedAgent").elementName("call(String)");

  private record RequestProbe(
      Thread thread,
      long appId,
      String projectName,
      ISession session,
      IRestClientContext restContext,
      IRequest request) {}

  @Test
  void connectorIsConfiguredAndRunsSynchronouslyOnCallerThread(AppFixture fixture) throws Exception {
    fixture.var("AI.CircuitBreaker.Enabled", "false");
    long callerAppId = Application.current().id();
    String callerProject = Project.current().name();
    ISession callerSession = ISession.current();

    var langChainTarget = Ivy.rest().client("langChain");
    assertThat(langChainTarget.getConfiguration().getProperty("jersey.client.connectorProvider"))
        .isEqualTo(JdkHttpConnectorProvider.class.getName());

    var guardedProbe = new AtomicReference<RequestProbe>();
    var callerRequest = new AtomicReference<IRequest>();
    var callerThread = new AtomicReference<Thread>();

    try (var server = new StalledServer(1, false)) {
      var target = Ivy.rest().client("langChain");
      target.register((ClientRequestFilter) _ -> guardedProbe.set(new RequestProbe(
          Thread.currentThread(),
          Application.current().id(),
          Project.current().name(),
          ISession.current(),
          IRestClientContext.current(),
          IRequest.current())));
      var client = new SmartHttpClient(target);
      var req = langChainRequest(server.url());

      var running = IvyAsyncExecutor.create().get(() -> {
        callerThread.set(Thread.currentThread());
        callerRequest.set(IRequest.current());
        return HttpCancellation.chat(callerAppId, () -> {
          String first = client.execute(req).body();
          // After turn 1 completes, zero stale cancellation callbacks remain attached.
          assertThat(HttpCancellation.pendingRequestCount()).isZero();
          String second = client.execute(req).body();
          assertThat(HttpCancellation.pendingRequestCount()).isZero();
          return first + second;
        });
      });
      try {
        assertThat(server.stalled.await(5, SECONDS)).isTrue();
        assertThat(running.isDone()).isFalse();

        server.release();
        assertThat(running.get(3, SECONDS)).contains("fresh");
      } finally {
        server.release();
      }

      var observed = guardedProbe.get();
      assertThat(observed).isNotNull();
      assertThat(observed.thread()).isSameAs(callerThread.get());
      assertThat(observed.appId()).isEqualTo(callerAppId);
      assertThat(observed.projectName()).isEqualTo(callerProject);
      assertThat(observed.session()).isSameAs(callerSession);
      assertThat(observed.restContext()).isNotNull();
      assertThat(observed.request()).isSameAs(callerRequest.get());

      // Repeated requests on the same SmartHttpClient do not accumulate UriOverrideFilter instances.
      long uriFilterCount = target.getConfiguration().getInstances().stream()
          .filter(UriOverrideFilter.class::isInstance)
          .count();
      assertThat(uriFilterCount).isOne();
      assertNoRetainedState();
    }
  }

  @ParameterizedTest
  @CsvSource({
      "false, false",
      "true, false",
      "false, true",
      "true, true"
  })
  void stopAllCancelsInFlightAgentAndAllowsResume(
      boolean partialBody, boolean https, BpmClient client, AppFixture fixture, @TempDir Path tempDir)
      throws Exception {
    ServerSocketFactory sockets = ServerSocketFactory.getDefault();
    LoopbackTls tls = null;
    if (https) {
      tls = LoopbackTls.create(tempDir);
      sockets = tls.sockets();
    }
    try (var server = new StalledServer(1, partialBody, sockets)) {
      if (tls != null) {
        tls.configure(fixture, server.url());
      }
      configureOpenAi(fixture, server);
      var req = client.start().subProcess(AGENT).withParam("invoiceContent", "Invoice").as().systemUser();
      var running = IvyAsyncExecutor.create().get(() -> Sudo.get(() -> req.execute().subResult()));
      try {
        assertThat(server.stalled.await(10, SECONDS)).isTrue();
        client.start().process(BpmProcess.name("ApplicationScope").elementName("stopApplicationAgents")).execute();

        assertThat(server.aborted.await(3, SECONDS)).isTrue();
        var stopped = running.get(3, SECONDS);
        assertThat(stopped.param("isStopped", Boolean.class)).isTrue();
        assertThat(stopped.param("analysisResult", String.class)).isNullOrEmpty();
        assertThat(server.requests.get()).isOne();

        CircuitBreakerSignal.resumeAll();
        var fresh = client.start().subProcess(AGENT).withParam("invoiceContent", "Invoice").as().systemUser()
            .execute().subResult();
        assertThat(fresh.param("isStopped", Boolean.class)).isFalse();
        assertThat(fresh.param("analysisResult", String.class)).isEqualTo("fresh");
        assertThat(server.requests.get()).isEqualTo(2);
      } finally {
        CircuitBreakerSignal.resumeAll();
        server.release();
      }
    }
    assertNoRetainedState();
  }

  @ParameterizedTest
  @CsvSource({
      "false, false",
      "true, false",
      "false, true",
      "true, true"
  })
  void azurePipelineCancelsInFlightRequestWithoutRetrying(
      boolean partialBody, boolean https, AppFixture fixture, @TempDir Path tempDir) throws Exception {
    fixture.var("AI.CircuitBreaker.Enabled", "false");
    long appId = Application.current().id();
    ServerSocketFactory sockets = ServerSocketFactory.getDefault();
    LoopbackTls tls = null;
    if (https) {
      tls = LoopbackTls.create(tempDir);
      sockets = tls.sockets();
    }
    try (var server = new StalledServer(1, partialBody, sockets)) {
      if (tls != null) {
        tls.configure(fixture, server.url());
      }
      var pipeline = new HttpPipelineBuilder()
          .policies(new RetryPolicy(AzureOpenAiServiceConnector.retryOptions()))
          .httpClient(new SmartAzureHttpClientProvider().createInstance())
          .build();
      var request = new HttpRequest(HttpMethod.POST, server.url()).setBody("{}");
      var running = IvyAsyncExecutor.create().get(() ->
          HttpCancellation.chat(appId, () -> pipeline.sendSync(request, Context.NONE)));
      try {
        assertThat(server.stalled.await(5, SECONDS)).isTrue();
        CircuitBreakerSignal.stopAll();
        assertThat(server.aborted.await(3, SECONDS)).isTrue();
        assertThatThrownBy(() -> running.get(3, SECONDS)).hasRootCauseInstanceOf(CircuitBreakerOpenException.class);
        assertThat(server.requests.get()).isOne();
      } finally {
        CircuitBreakerSignal.resumeAll();
        server.release();
      }
    }
    assertNoRetainedState();
  }

  @Test
  void interruptingCallerClosesSocketAndPreservesInterruptFlag(AppFixture fixture) throws Exception {
    fixture.var("AI.CircuitBreaker.Enabled", "false");
    long appId = Application.current().id();
    var callerThread = new AtomicReference<Thread>();
    var callerInterruptedAfterFailure = new AtomicBoolean();
    var callerFailure = new AtomicReference<Throwable>();
    var callerDone = new CountDownLatch(1);
    var options = ExecutorOptions.builder().shutdownAutomatically(false).build();

    try (var server = new StalledServer(1, false);
        var callerPool = Executors.newSingleThreadExecutor()) {
      var client = new SmartHttpClient(Ivy.rest().client("langChain"));
      var req = langChainRequest(server.url());

      IvyAsyncExecutor.create().executor(callerPool, options).run(() -> {
        callerThread.set(Thread.currentThread());
        try {
          HttpCancellation.chat(appId, () -> client.execute(req));
        } catch (Throwable ex) {
          callerFailure.set(ex);
          callerInterruptedAfterFailure.set(Thread.currentThread().isInterrupted());
        } finally {
          callerDone.countDown();
        }
      });

      try {
        assertThat(server.stalled.await(5, SECONDS)).isTrue();
        assertThat(callerThread.get()).isNotNull();
        callerThread.get().interrupt();

        assertThat(server.aborted.await(3, SECONDS)).isTrue();
        assertThat(callerDone.await(3, SECONDS)).isTrue();
        assertThat(callerInterruptedAfterFailure.get()).isTrue();
        assertThat(callerFailure.get())
            .isInstanceOf(ProcessingException.class)
            .isNotInstanceOf(CircuitBreakerOpenException.class)
            .hasCauseInstanceOf(InterruptedException.class);
      } finally {
        server.release();
      }
    }
    assertNoRetainedState();
  }

  @Test
  void stopBeforeSubmissionDuringBackoffTwiceAndFailedVariableWrite(AppFixture fixture) throws Exception {
    fixture.var("AI.CircuitBreaker.Enabled", "false");
    long appId = Application.current().id();

    // 1. Stop before submission: no request reaches the server.
    try (var server = new StalledServer(0, false)) {
      var client = new SmartHttpClient(Ivy.rest().client("langChain"));
      var req = langChainRequest(server.url());
      assertThatThrownBy(() -> HttpCancellation.chat(appId, () -> {
        HttpCancellation.stopAll(appId, "pre-stopped");
        return client.execute(req);
      })).isInstanceOf(CircuitBreakerOpenException.class);
      assertThat(server.requests.get()).isZero();
    }

    // 2. Stop during Azure retry backoff, stop twice, and resume immediately:
    // stopped chat sends no second request while a fresh chat succeeds.
    try (var server = new StalledServer(0, false, ServerSocketFactory.getDefault(), 500, 200)) {
      var pipeline = new HttpPipelineBuilder()
          .policies(new RetryPolicy(AzureOpenAiServiceConnector.retryOptions()))
          .httpClient(new SmartAzureHttpClientProvider().createInstance())
          .build();
      var req = new HttpRequest(HttpMethod.POST, server.url()).setBody("{}");
      var running = IvyAsyncExecutor.create().get(() ->
          HttpCancellation.chat(appId, () -> pipeline.sendSync(req, Context.NONE)));
      try {
        assertThat(server.firstResponseSent.await(5, SECONDS)).isTrue();
        CircuitBreakerSignal.stopAll();
        CircuitBreakerSignal.stopAll();
        CircuitBreakerSignal.resumeAll();

        assertThatThrownBy(() -> running.get(3, SECONDS)).hasRootCauseInstanceOf(CircuitBreakerOpenException.class);
        assertThat(server.requests.get()).isOne();

        var fresh = HttpCancellation.chat(appId, () -> pipeline.sendSync(req, Context.NONE));
        assertThat(fresh.getStatusCode()).isEqualTo(200);
        assertThat(server.requests.get()).isEqualTo(2);
      } finally {
        CircuitBreakerSignal.resumeAll();
      }
    }

    // 3. A failed variable write leaves active exchanges untouched.
    try (var server = new StalledServer(1, false);
        var noIvyPool = Executors.newVirtualThreadPerTaskExecutor()) {
      var client = new SmartHttpClient(Ivy.rest().client("langChain"));
      var req = langChainRequest(server.url());
      var running = IvyAsyncExecutor.create().get(() ->
          HttpCancellation.chat(appId, () -> client.execute(req).body()));
      try {
        assertThat(server.stalled.await(5, SECONDS)).isTrue();
        var failedWrite = noIvyPool.submit(() -> VariableCircuitBreakerSignal.setStopAll(true));
        assertThatThrownBy(() -> failedWrite.get(3, SECONDS)).hasCauseInstanceOf(RuntimeException.class);
        assertThat(running.isDone()).isFalse();

        server.release();
        assertThat(running.get(3, SECONDS)).contains("fresh");
      } finally {
        server.release();
      }
    }
    assertNoRetainedState();
  }

  @Test
  void concurrentChatsStopCleanlyWithoutDisturbingSiblingsOrOtherApps(AppFixture fixture) throws Exception {
    fixture.var("AI.CircuitBreaker.Enabled", "false");
    long appId = Application.current().id();
    int minStalled = 5;
    int matchingChats = 25;
    var options = ExecutorOptions.builder().shutdownAutomatically(false).build();

    for (int round = 0; round < 2; round++) {
      try (var callerPool = Executors.newVirtualThreadPerTaskExecutor();
          var stalledServer = new StalledServer(minStalled, true, false);
          var unguardedServer = new StalledServer(1, false);
          var otherAppServer = new StalledServer(1, false)) {
        var matchingFutures = new ArrayList<CompletableFuture<String>>();
        for (int i = 0; i < matchingChats; i++) {
          var client = new SmartHttpClient(Ivy.rest().client("langChain"));
          var req = langChainRequest(stalledServer.url());
          matchingFutures.add(IvyAsyncExecutor.create().executor(callerPool, options).get(() ->
              HttpCancellation.chat(appId, () -> client.execute(req).body())));
        }
        var unguardedClient = new SmartHttpClient(Ivy.rest().client("langChain"));
        var unguardedReq = langChainRequest(unguardedServer.url());
        var unguardedFuture = IvyAsyncExecutor.create().executor(callerPool, options)
            .get(() -> unguardedClient.execute(unguardedReq).body());

        var otherAppClient = new SmartHttpClient(Ivy.rest().client("langChain"));
        var otherAppReq = langChainRequest(otherAppServer.url());
        var otherAppFuture = IvyAsyncExecutor.create().executor(callerPool, options).get(() ->
            HttpCancellation.chat(appId + 999, () -> otherAppClient.execute(otherAppReq).body()));

        try {
          assertThat(stalledServer.stalled.await(5, SECONDS)).isTrue();
          assertThat(unguardedServer.stalled.await(5, SECONDS)).isTrue();
          assertThat(otherAppServer.stalled.await(5, SECONDS)).isTrue();
          awaitPendingRequests(matchingChats + 1);

          CircuitBreakerSignal.stopAll();
          CircuitBreakerSignal.resumeAll();

          assertThat(stalledServer.aborted.await(3, SECONDS)).isTrue();
          for (var future : matchingFutures) {
            assertThatThrownBy(() -> future.get(3, SECONDS))
                .hasRootCauseInstanceOf(CircuitBreakerOpenException.class);
          }

          assertThat(unguardedFuture.isDone()).isFalse();
          assertThat(otherAppFuture.isDone()).isFalse();

          unguardedServer.release();
          otherAppServer.release();
          assertThat(unguardedFuture.get(3, SECONDS)).contains("fresh");
          assertThat(otherAppFuture.get(3, SECONDS)).contains("fresh");

          // Verify the client pool is healthy and reusable for fresh chats.
          stalledServer.release();
          var freshFutures = new ArrayList<CompletableFuture<String>>();
          for (int i = 0; i < matchingChats; i++) {
            var client = new SmartHttpClient(Ivy.rest().client("langChain"));
            var req = langChainRequest(stalledServer.url());
            freshFutures.add(IvyAsyncExecutor.create().executor(callerPool, options).get(() ->
                HttpCancellation.chat(appId, () -> client.execute(req).body())));
          }
          for (var future : freshFutures) {
            assertThat(future.get(5, SECONDS)).contains("fresh");
          }
        } finally {
          CircuitBreakerSignal.resumeAll();
          stalledServer.release();
          unguardedServer.release();
          otherAppServer.release();
        }
      }
      assertNoRetainedState();
    }
  }

  @Test
  void ordinaryErrorsTimeoutsAndFatalErrorsPreserveOriginalBehavior(AppFixture fixture) throws Exception {
    fixture.var("AI.CircuitBreaker.Enabled", "false");
    long appId = Application.current().id();

    // 1. LangChain4j HttpException survives for non-2xx responses.
    try (var server = new StalledServer(0, false, ServerSocketFactory.getDefault(), 500)) {
      var client = new SmartHttpClient(Ivy.rest().client("langChain"));
      var req = langChainRequest(server.url());
      assertThatThrownBy(() -> HttpCancellation.chat(appId, () -> client.execute(req)))
          .isInstanceOf(HttpException.class)
          .extracting(ex -> ((HttpException) ex).statusCode())
          .isEqualTo(500);
    }

    // 2. Ordinary Azure retry succeeds on transient 500 -> 200.
    try (var server = new StalledServer(0, false, ServerSocketFactory.getDefault(), 500, 200)) {
      var pipeline = new HttpPipelineBuilder()
          .policies(new RetryPolicy(AzureOpenAiServiceConnector.retryOptions()))
          .httpClient(new SmartAzureHttpClientProvider().createInstance())
          .build();
      var req = new HttpRequest(HttpMethod.POST, server.url()).setBody("{}");
      var response = HttpCancellation.chat(appId, () -> pipeline.sendSync(req, Context.NONE));
      assertThat(response.getStatusCode()).isEqualTo(200);
      assertThat(server.requests.get()).isEqualTo(2);
    }

    // 3. Per-target read timeout surfaces as ProcessingException caused by HttpTimeoutException,
    // both before headers and mid-body.
    for (boolean partialBody : new boolean[] {false, true}) {
      try (var server = new StalledServer(1, partialBody)) {
        var target = Ivy.rest().client("langChain")
            .property("jersey.config.client.connectTimeout", 2000L)
            .property("jersey.config.client.readTimeout", 200L);
        var client = new SmartHttpClient(target);
        var req = langChainRequest(server.url());
        try {
          assertThatThrownBy(() -> HttpCancellation.chat(appId, () -> client.execute(req)))
              .isInstanceOf(ProcessingException.class)
              .isNotInstanceOf(CircuitBreakerOpenException.class)
              .hasRootCauseInstanceOf(HttpTimeoutException.class);
        } finally {
          server.release();
        }
      }
    }

    // 4. Fatal Errors propagate untouched.
    assertThatThrownBy(() -> HttpCancellation.chat(appId, () -> {
      throw new AssertionError("fatal");
    })).isInstanceOf(AssertionError.class).hasMessage("fatal");

    assertNoRetainedState();
  }

  @Test
  void unrelatedClientsAndOtherApplicationsStayRunning(AppFixture fixture) throws Exception {
    fixture.var("AI.CircuitBreaker.Enabled", "false");
    long appId = Application.current().id();
    try (var workers = Executors.newVirtualThreadPerTaskExecutor();
        var agentServer = new StalledServer(1, false);
        var otherServer = new StalledServer(1, false)) {
      var agentClient = new SmartHttpClient(Ivy.rest().client("langChain"));
      var otherClient = new SmartHttpClient(Ivy.rest().client("langChain"));
      var agentReq = langChainRequest(agentServer.url());
      var otherReq = langChainRequest(otherServer.url());

      var stoppedCall = workers.submit(() -> HttpCancellation.chat(appId, () -> agentClient.execute(agentReq)));
      var unguardedCall = workers.submit(() -> otherClient.execute(otherReq).body());
      try {
        assertThat(agentServer.stalled.await(5, SECONDS)).isTrue();
        assertThat(otherServer.stalled.await(5, SECONDS)).isTrue();

        HttpCancellation.stopAll(appId + 999, "other app");
        assertThat(stoppedCall.isDone()).isFalse();

        CircuitBreakerSignal.stopAll();
        CircuitBreakerSignal.resumeAll();
        assertThat(agentServer.aborted.await(3, SECONDS)).isTrue();
        assertThatThrownBy(() -> stoppedCall.get(3, SECONDS)).hasCauseInstanceOf(CircuitBreakerOpenException.class);
        assertThat(unguardedCall.isDone()).isFalse();

        otherServer.release();
        assertThat(unguardedCall.get(3, SECONDS)).contains("fresh");
      } finally {
        CircuitBreakerSignal.resumeAll();
        agentServer.release();
        otherServer.release();
      }
    }
    assertNoRetainedState();
  }

  @Test
  void promptInjectionClassifierPropagatesStopWithoutFallback(AppFixture fixture) throws Exception {
    long appId = Application.current().id();
    try (var server = new StalledServer(1, false)) {
      configureOpenAi(fixture, server);
      fixture.var(AiPromptInjectionInputGuardrail.Var.MODEL, "custom-classifier");
      var task = IvyAsyncExecutor.create().run(() ->
          HttpCancellation.chat(appId, () -> new AiPromptInjectionInputGuardrail().evaluate("Check this prompt")));
      try {
        assertThat(server.stalled.await(10, SECONDS)).isTrue();
        CircuitBreakerSignal.stopAll();
        assertThatThrownBy(() -> task.get(3, SECONDS)).hasRootCauseInstanceOf(CircuitBreakerOpenException.class);
        assertThat(server.requests.get()).isOne();
      } finally {
        CircuitBreakerSignal.resumeAll();
        server.release();
      }
    }
    assertNoRetainedState();
  }

  private static dev.langchain4j.http.client.HttpRequest langChainRequest(String url) {
    return dev.langchain4j.http.client.HttpRequest.builder()
        .url(url)
        .method(dev.langchain4j.http.client.HttpMethod.POST)
        .body("{}")
        .build();
  }

  private static void awaitPendingRequests(int expected) throws InterruptedException {
    long deadline = System.nanoTime() + SECONDS.toNanos(5);
    while (HttpCancellation.pendingRequestCount() < expected && System.nanoTime() < deadline) {
      Thread.sleep(10);
    }
    assertThat(HttpCancellation.pendingRequestCount()).isEqualTo(expected);
  }

  private static void assertNoRetainedState() {
    assertThat(HttpCancellation.activeChatCount()).isZero();
    assertThat(HttpCancellation.pendingRequestCount()).isZero();
  }

  private static void configureOpenAi(AppFixture fixture, StalledServer server) {
    fixture.var("AI.CircuitBreaker.Enabled", "false");
    fixture.var(AiConf.DEFAULT_PROVIDER, "OpenAI");
    fixture.var(OpenAiConf.BASE_URL, server.url());
    fixture.var(OpenAiConf.API_KEY, "local");
  }

  private static final class StalledServer implements AutoCloseable {
    private static final String BODY = """
        {"id":"1","object":"chat.completion","created":1,"model":"gpt-4.1-mini",
         "choices":[{"index":0,"message":{"role":"assistant","content":"fresh"},"finish_reason":"stop"}],
         "usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}
        """;
    private final int stalls;
    private final boolean stallUntilReleased;
    private final boolean partial;
    private final int[] statuses;
    private final ServerSocket listener;
    private final ExecutorService handlers = Executors.newVirtualThreadPerTaskExecutor();
    private volatile boolean released;
    final CountDownLatch stalled;
    final CountDownLatch aborted;
    final CountDownLatch firstResponseSent = new CountDownLatch(1);
    final AtomicInteger requests = new AtomicInteger();

    StalledServer(int stalls, boolean partial) throws IOException {
      this(stalls, false, partial, ServerSocketFactory.getDefault());
    }

    StalledServer(int expectedStalls, boolean stallUntilReleased, boolean partial) throws IOException {
      this(expectedStalls, stallUntilReleased, partial, ServerSocketFactory.getDefault());
    }

    StalledServer(int stalls, boolean partial, ServerSocketFactory sockets, int... statuses) throws IOException {
      this(stalls, false, partial, sockets, statuses);
    }

    StalledServer(int stalls, boolean stallUntilReleased, boolean partial, ServerSocketFactory sockets, int... statuses)
        throws IOException {
      this.stalls = stalls;
      this.stallUntilReleased = stallUntilReleased;
      this.partial = partial;
      this.statuses = statuses.clone();
      this.stalled = new CountDownLatch(stalls);
      this.aborted = new CountDownLatch(stalls);
      this.listener = sockets.createServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
      Thread.ofVirtual().start(() -> {
        while (!listener.isClosed()) {
          try {
            var socket = listener.accept();
            handlers.execute(() -> handle(socket));
          } catch (IOException ignored) {
            break;
          }
        }
      });
    }

    String url() {
      return (listener instanceof SSLServerSocket ? "https" : "http") + "://127.0.0.1:" + listener.getLocalPort();
    }

    void release() {
      released = true;
    }

    private void handle(Socket socket) {
      try (socket) {
        socket.setSoTimeout(3000);
        var in = new DataInputStream(socket.getInputStream());
        var headers = new StringBuilder();
        while (!headers.toString().endsWith("\r\n\r\n")) {
          headers.append((char) in.readUnsignedByte());
        }
        int contentLength = headers.toString().lines().map(String::toLowerCase)
            .filter(l -> l.startsWith("content-length:"))
            .mapToInt(l -> Integer.parseInt(l.split(":")[1].trim())).findFirst().orElse(0);
        in.skipNBytes(contentLength);

        int number = requests.incrementAndGet();
        int status = number <= statuses.length ? statuses[number - 1] : 200;
        String body = status == 200 ? BODY : "{\"error\":{\"message\":\"status " + status + "\"}}";
        var response = "HTTP/1.1 " + status + " Fixture\r\nContent-Type: application/json\r\nConnection: close\r\n"
            + "Content-Length: " + body.length() + "\r\n\r\n" + body;
        var out = socket.getOutputStream();
        if ((stallUntilReleased && !released) || number <= stalls) {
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
        if (number == 1) {
          firstResponseSent.countDown();
        }
      } catch (IOException ignored) {
      }
    }

    @Override
    public void close() throws IOException {
      release();
      listener.close();
      handlers.close();
    }
  }
}
