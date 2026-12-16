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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerSignal;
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
import ch.ivyteam.ivy.bpm.engine.client.BpmClient;
import ch.ivyteam.ivy.bpm.engine.client.element.BpmElement;
import ch.ivyteam.ivy.bpm.engine.client.element.BpmProcess;
import ch.ivyteam.ivy.bpm.exec.client.IvyProcessTest;
import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.environment.Ivy;
import ch.ivyteam.ivy.request.async.IvyAsyncExecutor;
import ch.ivyteam.ivy.security.exec.Sudo;

@IvyProcessTest
class TestInFlightCircuitBreaker {
  private static final BpmElement AGENT = BpmProcess.name("SelfContainedAgent").elementName("call(String)");

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void stopAllCancelsInFlightAgentAndAllowsResume(boolean partialBody, BpmClient client, AppFixture fixture)
      throws Exception {
    try (var server = new StalledServer(1, partialBody)) {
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
  }

  @Test
  void azurePipelineCancelsInFlightRequestWithoutRetrying(AppFixture fixture) throws Exception {
    fixture.var("AI.CircuitBreaker.Enabled", "false");
    long appId = Application.current().id();
    var pipeline = new HttpPipelineBuilder()
        .policies(new RetryPolicy(AzureOpenAiServiceConnector.retryOptions()))
        .httpClient(new SmartAzureHttpClientProvider().createInstance())
        .build();
    try (var server = new StalledServer(1, false)) {
      var request = new HttpRequest(HttpMethod.POST, server.url()).setBody("{}");
      var running = IvyAsyncExecutor.create().get(() ->
          HttpCancellationFeature.chat(appId, () -> pipeline.sendSync(request, Context.NONE)));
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
      var agentReq = dev.langchain4j.http.client.HttpRequest.builder()
          .url(agentServer.url()).method(dev.langchain4j.http.client.HttpMethod.POST).body("{}").build();
      var otherReq = dev.langchain4j.http.client.HttpRequest.builder()
          .url(otherServer.url()).method(dev.langchain4j.http.client.HttpMethod.POST).body("{}").build();

      var stoppedCall = workers.submit(() -> HttpCancellationFeature.chat(appId, () -> agentClient.execute(agentReq)));
      var unguardedCall = workers.submit(() -> otherClient.execute(otherReq).body());
      try {
        assertThat(agentServer.stalled.await(5, SECONDS)).isTrue();
        assertThat(otherServer.stalled.await(5, SECONDS)).isTrue();

        HttpCancellationFeature.stopAll(appId + 999, "other app");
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
  }

  @Test
  void promptInjectionClassifierPropagatesStopWithoutFallback(AppFixture fixture) throws Exception {
    long appId = Application.current().id();
    try (var server = new StalledServer(1, false)) {
      configureOpenAi(fixture, server);
      fixture.var(AiPromptInjectionInputGuardrail.Var.MODEL, "custom-classifier");
      var task = IvyAsyncExecutor.create().run(() ->
          HttpCancellationFeature.chat(appId, () -> new AiPromptInjectionInputGuardrail().evaluate("Check this prompt")));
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
    private final boolean partial;
    private final ServerSocket listener;
    private volatile boolean released;
    final CountDownLatch stalled;
    final CountDownLatch aborted;
    final AtomicInteger requests = new AtomicInteger();

    StalledServer(int stalls, boolean partial) throws IOException {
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
        var in = new DataInputStream(socket.getInputStream());
        var headers = new StringBuilder();
        while (!headers.toString().endsWith("\r\n\r\n")) {
          headers.append((char) in.readUnsignedByte());
        }
        int contentLength = headers.toString().lines().map(String::toLowerCase)
            .filter(l -> l.startsWith("content-length:"))
            .mapToInt(l -> Integer.parseInt(l.split(":")[1].trim())).findFirst().orElse(0);
        in.skipNBytes(contentLength);

        var response = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nConnection: close\r\nContent-Length: "
            + BODY.length() + "\r\n\r\n" + BODY;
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

    @Override
    public void close() throws IOException {
      release();
      listener.close();
    }
  }
}
