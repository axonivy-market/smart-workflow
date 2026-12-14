package com.axonivy.utils.smart.workflow.client;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.axonivy.utils.ai.ApplicationScopeData;
import com.axonivy.utils.smart.workflow.guardrails.GuardrailErrors;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerSignal;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.internal.AgentRunRegistry;
import com.axonivy.utils.smart.workflow.guardrails.input.AiPromptInjectionInputGuardrail;
import com.axonivy.utils.smart.workflow.model.ChatModelFactory.AiConf;
import com.axonivy.utils.smart.workflow.model.azureopenai.internal.AzureOpenAiConf;
import com.axonivy.utils.smart.workflow.model.azureopenai.internal.AzureOpenAiServiceConnector;
import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiServiceConnector.OpenAiConf;
import com.axonivy.utils.smart.workflow.observability.openinference.OpenInferenceTracing;
import com.axonivy.utils.smart.workflow.observability.openinference.span.AiSpan;
import com.axonivy.utils.smart.workflow.program.internal.IvyToolErrorHandler;
import com.axonivy.utils.smart.workflow.tools.adapter.JavaToolAdapter;
import com.axonivy.utils.smart.workflow.tools.internal.IvySubProcessToolExecutor;
import com.axonivy.utils.smart.workflow.tools.provider.SmartWorkflowTool;
import com.azure.core.http.HttpMethod;
import com.azure.core.http.HttpPipelineBuilder;
import com.azure.core.http.HttpRequest;
import com.azure.core.http.policy.RetryPolicy;
import com.azure.core.util.Context;

import ch.ivyteam.ivy.application.app.Application;
import ch.ivyteam.ivy.bpm.engine.client.BpmClient;
import ch.ivyteam.ivy.bpm.engine.client.element.BpmProcess;
import ch.ivyteam.ivy.bpm.error.BpmError;
import ch.ivyteam.ivy.bpm.exec.client.IvyProcessTest;
import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.environment.Ivy;
import ch.ivyteam.ivy.request.async.IvyAsyncExecutor;
import ch.ivyteam.ivy.security.exec.Sudo;
import ch.ivyteam.ivy.trace.Span;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.internal.RetryUtils;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.observability.api.event.AiServiceErrorEvent;
import dev.langchain4j.observability.api.event.AiServiceResponseReceivedEvent;
import dev.langchain4j.observability.api.event.AiServiceStartedEvent;
import dev.langchain4j.observability.api.listener.AiServiceErrorListener;
import dev.langchain4j.observability.api.listener.AiServiceResponseReceivedListener;
import dev.langchain4j.observability.api.listener.AiServiceStartedListener;
import dev.langchain4j.service.tool.ToolErrorContext;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
@IvyProcessTest
class TestCircuitBreakerRetries {
  private static LoopbackTls tls;

  @BeforeAll
  static void certificate(@TempDir Path directory) throws Exception {
    tls = LoopbackTls.create(directory);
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
    AgentRunRegistry.local().newExecution().execute(Application.current().id(), Optional::empty, () -> {
      CircuitBreakerSignal.stopAll();
      try {
        assertAzureVeto(new IllegalStateException(new IOException("socket closed")));
      } finally {
        CircuitBreakerSignal.resumeAll();
      }
    });
  }

  @Test
  void promptInjectionClassifierPropagatesStopWithoutFallback(AppFixture fixture) throws Exception {
    String previous = Ivy.var().get("AI.CircuitBreaker.Enabled");
    long appId = Application.current().id();
    try (var provider = new StalledProvider(false, tls.sockets())) {
      configure(fixture, "OpenAI", provider);
      fixture.var(AiPromptInjectionInputGuardrail.Var.MODEL, "custom-classifier");
      var task = IvyAsyncExecutor.create().run(() ->
          AgentRunRegistry.local().newExecution().execute(appId, Optional::empty,
              () -> new AiPromptInjectionInputGuardrail().evaluate("Check this prompt")));
      try {
        long setup = System.nanoTime() + SECONDS.toNanos(10);
        while (!provider.ready.isDone() && !task.isDone() && System.nanoTime() < setup) {
          Thread.sleep(10);
        }
        if (task.isDone()) {
          task.get();
        }
        provider.ready.get(1, SECONDS);
        CircuitBreakerSignal.stopAll();
        assertThatThrownBy(() -> task.get(3, SECONDS))
            .hasRootCauseInstanceOf(CircuitBreakerOpenException.class);
        assertThat(provider.requests.get()).as("classifier must not retry or fall back to default").isOne();
      } finally {
        provider.release();
        task.handle((_, _) -> null).get(5, SECONDS);
      }
    } finally {
      Ivy.var().set("AI.CircuitBreaker.Enabled", previous);
    }
  }

  @Test
  void toolErrorHandlerAndExecutorsPreserveStopWithoutSuspensionEnrichment() {
    var handler = new IvyToolErrorHandler();
    var req = ToolExecutionRequest.builder().id("t1").name("nested").arguments("{}").build();
    var ctx = ToolErrorContext.builder()
        .toolExecutionRequest(req)
        .invocationContext(InvocationContext.builder().invocationId(UUID.randomUUID()).build())
        .build();

    var stop = new CircuitBreakerOpenException("stopped");
    assertThatThrownBy(() -> handler.handle(stop, ctx)).isSameAs(stop);
    assertThatThrownBy(() -> handler.handle(new RuntimeException("wrapped", stop), ctx)).isSameAs(stop);

    var abort = new CancellationException("aborted");
    assertThatThrownBy(() -> handler.handle(abort, ctx)).isSameAs(abort);

    var stopBpm = BpmError.create(GuardrailErrors.STOP).withMessage("stop").build();
    assertThatThrownBy(() -> handler.handle(stopBpm, ctx))
        .isSameAs(stopBpm)
        .satisfies(ex -> assertThat(((BpmError) ex).getAttribute("ai.invocationId")).isNull());

    var otherBpm = BpmError.create("custom:suspend").withMessage("wait").build();
    assertThatThrownBy(() -> handler.handle(otherBpm, ctx))
        .isInstanceOf(BpmError.class)
        .satisfies(ex -> assertThat(((BpmError) ex).getAttribute("ai.invocationId")).isNotNull());

    assertThat(handler.handle(new IllegalArgumentException("bad arg"), ctx).text()).isEqualTo("bad arg");

    // Stopped run prevents dispatching Ivy subprocess tools and Java tools.
    var javaToolCalled = new AtomicInteger();
    var javaExecutor = new JavaToolAdapter(new SmartWorkflowTool() {
      @Override public String name() { return "noop"; }
      @Override public String description() { return "noop"; }
      @Override public List<ToolParameter> parameters() { return List.of(); }
      @Override public Object execute(Map<String, Object> args) {
        javaToolCalled.incrementAndGet();
        return "ok";
      }
    }).toToolExecutor();
    AgentRunRegistry.local().newExecution().execute(Application.current().id(), Optional::empty, () -> {
      CircuitBreakerSignal.stopAll();
      try {
        assertThatThrownBy(() -> IvySubProcessToolExecutor.execute(req))
            .isInstanceOf(CircuitBreakerOpenException.class);
        assertThatThrownBy(() -> javaExecutor.execute(req, "mem"))
            .isInstanceOf(CircuitBreakerOpenException.class);
      } finally {
        CircuitBreakerSignal.resumeAll();
      }
    });
    assertThat(javaToolCalled).hasValue(0);
  }

  @Test
  void openInferenceTracingDoesNotDoubleCloseLlmSpanOnToolStop(AppFixture fixture) throws Exception {
    fixture.var(OpenInferenceTracing.Var.ENABLED, "true");
    var tracing = new OpenInferenceTracing("OpenAI", "gpt-4.1-mini");
    var listeners = tracing.provide();
    var inv = InvocationContext.builder().invocationId(UUID.randomUUID()).build();
    var userMsg = dev.langchain4j.data.message.UserMessage.from("hi");
    var chatReq = ChatRequest.builder().messages(List.of(userMsg)).build();
    var chatResp = ChatResponse.builder().aiMessage(AiMessage.from("ok")).build();
    listeners.stream().filter(AiServiceStartedListener.class::isInstance)
        .forEach(l -> ((AiServiceStartedListener) l).onEvent(
            AiServiceStartedEvent.builder().invocationContext(inv).userMessage(userMsg).build()));
    var llmField = OpenInferenceTracing.class.getDeclaredField("llmSpan");
    llmField.setAccessible(true);
    llmField.set(tracing, Span.open().instance(() -> new AiSpan("AI Assistant", List::of)));
    var agentField = OpenInferenceTracing.class.getDeclaredField("agentSpan");
    agentField.setAccessible(true);
    listeners.stream().filter(AiServiceResponseReceivedListener.class::isInstance)
        .forEach(l -> ((AiServiceResponseReceivedListener) l).onEvent(
            AiServiceResponseReceivedEvent.builder().invocationContext(inv).request(chatReq).response(chatResp).build()));
    assertThat(llmField.get(tracing)).as("llmSpan cleared after response closes it").isNull();
    listeners.stream().filter(AiServiceErrorListener.class::isInstance)
        .forEach(l -> ((AiServiceErrorListener) l).onEvent(
            AiServiceErrorEvent.builder().invocationContext(inv).error(new CircuitBreakerOpenException("stop")).build()));
    assertThat(agentField.get(tracing)).as("agentSpan cleared after error closes it").isNull();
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

  private static void configure(AppFixture fixture, String sdk, StalledProvider server) {
    tls.configure(fixture, server.url());
    fixture.var("AI.CircuitBreaker.Enabled", "false");
    fixture.var(AiConf.DEFAULT_PROVIDER, sdk);
    fixture.var(OpenAiConf.BASE_URL, server.url());
    fixture.var(OpenAiConf.API_KEY, "local");
    fixture.var(AzureOpenAiConf.ENDPOINT, server.url());
    fixture.var(AzureOpenAiConf.DEFAULT_DEPLOYMENT, "");
  }

  private static ApplicationScopeData invoke(BpmClient client) {
    return client.start().process(BpmProcess.name("InFlight").elementName("invoke")).execute().data().last();
  }

  @ParameterizedTest
  @ValueSource(strings = {"OpenAI", "AzureOpenAI"})
  void normalSuccessRetryableStatusesAndExhaustion(String sdk, BpmClient client, AppFixture fixture) throws Exception {
    try (var server = new StalledProvider(false, tls.sockets(), 0,
        200, 429, 429, 200, 500, 500, 500, 503, 503, 503, 503, 503, 503)) {
      configure(fixture, sdk, server);
      for (int expected : new int[] {1, 4}) {
        var data = invoke(client);
        assertThat(data.getInvoiceContent()).isEqualTo("fresh");
        assertThat(data.getError()).isNull();
        assertThat(data.getAnalysisResult()).isEmpty();
        assertThat(server.requests.get()).isEqualTo(expected);
      }
      assertThatThrownBy(() -> invoke(client)).hasStackTraceContaining("500")
          .satisfies(ex -> assertThat(ExceptionUtils.getStackTrace(ex)).doesNotContain("smartworkflow:stop"));
      assertThat(server.requests.get()).isEqualTo(7);
      // Apache5 retries 503 once internally on each of the three SDK attempts.
      assertThatThrownBy(() -> invoke(client)).hasStackTraceContaining("503")
          .satisfies(ex -> assertThat(ExceptionUtils.getStackTrace(ex)).doesNotContain("smartworkflow:stop"));
      assertThat(server.requests.get()).isEqualTo(13);
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"OpenAI", "AzureOpenAI"})
  void existingSdkSleepMayFinishButCannotSendAgain(String sdk, BpmClient client, AppFixture fixture) throws Exception {
    try (var server = new StalledProvider(false, tls.sockets(), 0, 500)) {
      configure(fixture, sdk, server);
      var request = client.start().process(BpmProcess.name("InFlight").elementName("invoke")).as().session(Ivy.session());
      var result = new FutureTask<ApplicationScopeData>(() -> Sudo.get(() -> request.execute().data().last()));
      var worker = Thread.ofPlatform().start(result);
      try {
        server.ready.get(10, SECONDS);
        awaitRetrySleep(sdk);
        long start = System.nanoTime();
        CircuitBreakerSignal.stopAll();
        CircuitBreakerSignal.resumeAll();
        var stopped = result.get(10, SECONDS);
        System.out.printf("%s stop during backoff to fallback=%d ms%n", sdk, (System.nanoTime() - start) / 1000000);
        assertThat(stopped.getInvoiceContent()).isEqualTo("original");
        assertThat(stopped.getAnalysisResult()).isEqualTo("fallback");
        assertThat(stopped.getError().getErrorCode()).isEqualTo("smartworkflow:stop");
        assertThat(server.requests.get()).isOne();
        assertThat(invoke(client).getInvoiceContent()).isEqualTo("fresh");
        assertThat(server.requests.get()).isEqualTo(2);
      } finally {
        CircuitBreakerSignal.resumeAll();
        worker.join(10000);
        assertThat(worker.isAlive()).isFalse();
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
