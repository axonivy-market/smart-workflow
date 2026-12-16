package com.axonivy.utils.smart.workflow.client;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerSignal;
import com.axonivy.utils.smart.workflow.guardrails.input.AiPromptInjectionInputGuardrail;
import com.axonivy.utils.smart.workflow.model.ChatModelFactory.AiConf;
import com.axonivy.utils.smart.workflow.model.azureopenai.internal.AzureOpenAiConf;
import com.axonivy.utils.smart.workflow.model.azureopenai.internal.AzureOpenAiServiceConnector;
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
import ch.ivyteam.ivy.bpm.engine.client.sub.SubProcessCallResult;
import ch.ivyteam.ivy.bpm.engine.client.sub.SubRequestBuilder;
import ch.ivyteam.ivy.bpm.exec.client.IvyProcessTest;
import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.request.async.IvyAsyncExecutor;
import ch.ivyteam.ivy.security.exec.Sudo;
import dev.langchain4j.internal.RetryUtils;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
@IvyProcessTest
class TestInFlightCircuitBreaker {
  private static final BpmElement AGENT = BpmProcess.name("SelfContainedAgent").elementName("call(String)");
  private static LoopbackTls tls;

  @BeforeAll
  static void certificate(@TempDir Path directory) throws Exception {
    tls = LoopbackTls.create(directory);
  }

  private static void configure(AppFixture fixture, String sdk, StalledProvider server) {
    tls.configure(fixture, server.url());
    fixture.var("AI.CircuitBreaker.Enabled", "false");
    fixture.var(AiConf.DEFAULT_PROVIDER, sdk);
    fixture.var(OpenAiConf.BASE_URL, server.url());
    fixture.var(OpenAiConf.API_KEY, "local");
    fixture.var(AzureOpenAiConf.ENDPOINT, server.url());
    fixture.var(AzureOpenAiConf.DEFAULT_DEPLOYMENT, "");
  }

  private static SubRequestBuilder agent(BpmClient client) {
    return client.start().subProcess(AGENT).withParam("invoiceContent", "Invoice").as().systemUser();
  }

  private static CompletableFuture<SubProcessCallResult> startAgent(BpmClient client) {
    var request = agent(client);
    return IvyAsyncExecutor.create().get(() -> Sudo.get(() -> request.execute().subResult()));
  }

  private static void assertStopped(SubProcessCallResult result) {
    // The demo sets this flag only on its smartworkflow:stop boundary.
    assertThat(result.param("isStopped", Boolean.class)).isTrue();
    assertThat(result.param("analysisResult", String.class)).isNullOrEmpty();
  }

  private static void assertSuccess(BpmClient client) {
    var result = agent(client).execute().subResult();
    assertThat(result.param("isStopped", Boolean.class)).isFalse();
    assertThat(result.param("analysisResult", String.class)).isEqualTo("fresh");
  }

  @ParameterizedTest
  @CsvSource({"OpenAI,false", "OpenAI,true", "AzureOpenAI,false", "AzureOpenAI,true"})
  void stopDuringHeadersOrBody(String sdk, boolean partial, BpmClient client, AppFixture fixture) throws Exception {
    try (var provider = new StalledProvider(partial, tls.sockets())) {
      configure(fixture, sdk, provider);
      var result = startAgent(client);
      try {
        CompletableFuture.anyOf(provider.ready, result).get(15, SECONDS);
        if (partial) {
          awaitBody(sdk);
        }
        long start = System.nanoTime();
        client.start().process(BpmProcess.name("ApplicationScope").elementName("stopApplicationAgents")).execute();
        assertThat(provider.aborted.await(3, SECONDS)).isTrue();
        assertStopped(result.get(3, SECONDS));
        assertThat(System.nanoTime() - start).as("disconnect and fallback").isLessThan(SECONDS.toNanos(3));
        assertStopped(agent(client).execute().subResult());
        assertThat(provider.requests.get()).isOne();
        CircuitBreakerSignal.resumeAll();
        assertSuccess(client);
        assertThat(provider.requests.get()).isEqualTo(2);
      } finally {
        CircuitBreakerSignal.resumeAll();
        provider.release();
        result.handle((_, _) -> null).get(5, SECONDS);
      }
    }
  }

  private static void awaitBody(String sdk) throws Exception {
    // Ivy delegates the agent to its background pool. Match the SDK and the entity
    // stream on the same stack so a blocked BPM caller cannot satisfy this check.
    String client = sdk.equals("OpenAI") ? "SmartHttpClient" : "SmartAzureHttpClient";
    long deadline = System.nanoTime() + SECONDS.toNanos(5);
    String last = "No client stack";
    do {
      for (var trace : Thread.getAllStackTraces().values()) {
        var stack = Arrays.asList(trace);
        if (stack.stream().anyMatch(frame -> frame.getClassName().endsWith("." + client))) {
          if (stack.stream().anyMatch(frame -> frame.getClassName().endsWith("ContentLengthInputStream"))) {
            return;
          }
          last = stack.toString();
        }
      }
      Thread.sleep(10);
    } while (System.nanoTime() < deadline);
    throw new AssertionError(last);
  }

  @Test
  void directAndWrappedStopsVetoBothSdkRetryLoops() {
    var stop = new CircuitBreakerOpenException("stop");
    for (var failure : new RuntimeException[] {stop, new IllegalStateException(stop)}) {
      var attempts = new AtomicInteger();
      assertThatThrownBy(() -> RetryUtils.withRetryMappingExceptions(() -> {
        attempts.incrementAndGet();
        throw HttpAttempt.failure(failure);
      }, 2)).isSameAs(stop);
      assertThat(attempts).hasValue(1);
      assertAzureVeto(failure);
    }
  }

  @Test
  void azureVetoIncludesNormallyRetryableNestedSocketCause() {
    assertThatThrownBy(() -> HttpAttempt.chat(Application.current().id(), () -> {
      CircuitBreakerSignal.stopAll();
      try {
        assertAzureVeto(new IllegalStateException(new IOException("socket closed")));
        return null;
      } finally {
        CircuitBreakerSignal.resumeAll();
      }
    })).isInstanceOf(CircuitBreakerOpenException.class);
  }

  @Test
  void promptInjectionClassifierPropagatesStopWithoutFallback(AppFixture fixture) throws Exception {
    long appId = Application.current().id();
    try (var provider = new StalledProvider(false, tls.sockets())) {
      configure(fixture, "OpenAI", provider);
      fixture.var(AiPromptInjectionInputGuardrail.Var.MODEL, "custom-classifier");
      var task = IvyAsyncExecutor.create().run(() ->
          HttpAttempt.chat(appId,
              () -> new AiPromptInjectionInputGuardrail().evaluate("Check this prompt")));
      try {
        CompletableFuture.anyOf(provider.ready, task).get(10, SECONDS);
        CircuitBreakerSignal.stopAll();
        assertThatThrownBy(() -> task.get(3, SECONDS))
            .hasRootCauseInstanceOf(CircuitBreakerOpenException.class);
        assertThat(provider.requests.get()).as("classifier must not retry or fall back to default").isOne();
      } finally {
        CircuitBreakerSignal.resumeAll();
        provider.release();
        task.handle((_, _) -> null).get(5, SECONDS);
      }
    }
  }

  private static void assertAzureVeto(RuntimeException error) {
    var attempts = new AtomicInteger();
    var pipeline = new HttpPipelineBuilder()
        .policies(new RetryPolicy(AzureOpenAiServiceConnector.retryOptions()))
        .httpClient(_ -> {
          attempts.incrementAndGet();
          throw error;
        }).build();
    var request = new HttpRequest(HttpMethod.GET, "https://localhost/fixture");
    assertThatThrownBy(() -> pipeline.sendSync(request, Context.NONE)).isSameAs(error);
    assertThat(attempts).hasValue(1);
  }

  @ParameterizedTest
  @ValueSource(strings = {"OpenAI", "AzureOpenAI"})
  void normalSuccessRetryableStatusesAndExhaustion(String sdk, BpmClient client, AppFixture fixture) throws Exception {
    try (var server = new StalledProvider(false, tls.sockets(), 0,
        200, 429, 429, 200, 500, 500, 500, 503, 503, 503, 503, 503, 503)) {
      configure(fixture, sdk, server);
      for (int expected : new int[] {1, 4}) {
        assertSuccess(client);
        assertThat(server.requests.get()).isEqualTo(expected);
      }
      assertThatThrownBy(() -> agent(client).execute()).hasStackTraceContaining("500")
          .satisfies(ex -> assertThat(ExceptionUtils.getStackTrace(ex)).doesNotContain("smartworkflow:stop"));
      assertThat(server.requests.get()).isEqualTo(7);
      // Apache5 retries 503 once internally on each of the three SDK attempts.
      assertThatThrownBy(() -> agent(client).execute()).hasStackTraceContaining("503")
          .satisfies(ex -> assertThat(ExceptionUtils.getStackTrace(ex)).doesNotContain("smartworkflow:stop"));
      assertThat(server.requests.get()).isEqualTo(13);
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"OpenAI", "AzureOpenAI"})
  void existingSdkSleepMayFinishButCannotSendAgain(String sdk, BpmClient client, AppFixture fixture) throws Exception {
    try (var server = new StalledProvider(false, tls.sockets(), 0, 500)) {
      configure(fixture, sdk, server);
      var result = startAgent(client);
      try {
        CompletableFuture.anyOf(server.ready, result).get(10, SECONDS);
        awaitRetrySleep(sdk);
        CircuitBreakerSignal.stopAll();
        CircuitBreakerSignal.resumeAll();
        assertStopped(result.get(10, SECONDS));
        assertThat(server.requests.get()).isOne();
        assertSuccess(client);
        assertThat(server.requests.get()).isEqualTo(2);
      } finally {
        CircuitBreakerSignal.resumeAll();
        result.handle((_, _) -> null).get(5, SECONDS);
      }
    }
  }

  private static void awaitRetrySleep(String sdk) throws InterruptedException {
    String policy = sdk.equals("OpenAI") ? "dev.langchain4j.internal.RetryUtils$RetryPolicy"
        : "com.azure.core.http.policy.RetryPolicy";
    long deadline = System.nanoTime() + SECONDS.toNanos(4);
    do {
      for (var stack : Thread.getAllStackTraces().values()) {
        if (Arrays.stream(stack).anyMatch(f -> f.getClassName().equals(policy))
            && Arrays.stream(stack).anyMatch(f -> f.getMethodName().equals("sleep"))) {
          return;
        }
      }
      Thread.sleep(5);
    } while (System.nanoTime() < deadline);
    throw new AssertionError("No SDK retry sleep observed for " + sdk);
  }
}
