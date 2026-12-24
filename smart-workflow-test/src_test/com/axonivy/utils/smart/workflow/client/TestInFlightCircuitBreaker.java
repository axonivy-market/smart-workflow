package com.axonivy.utils.smart.workflow.client;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.axonivy.utils.smart.workflow.execution.internal.AgentExecutionRegistry;
import com.axonivy.utils.smart.workflow.guardrails.GuardrailCollector;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerSignal;
import com.axonivy.utils.smart.workflow.guardrails.input.AiPromptInjectionInputGuardrail;
import com.axonivy.utils.smart.workflow.model.ChatModelFactory.AiConf;
import com.axonivy.utils.smart.workflow.model.dummy.DummyChatModelProvider;
import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiServiceConnector.OpenAiConf;
import com.axonivy.utils.smart.workflow.support.StalledHttpServer;
import com.axonivy.utils.smart.workflow.test.ExecutionLifecycleTestData;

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
    try (var server = new StalledHttpServer(partialBody)) {
      configureOpenAi(fixture, server);
      var req = client.start().subProcess(AGENT).withParam("invoiceContent", "Invoice").as().systemUser();
      var running = IvyAsyncExecutor.create().get(() -> Sudo.get(() -> req.execute().subResult()));
      try {
        assertThat(server.awaitStalled(10, SECONDS)).isTrue();
        var active = AgentExecutionRegistry.shared().list(appId);
        assertThat(active).hasSize(1);
        assertThat(active.getFirst().elementName()).isEqualTo("Invoice Analyzer Agent");

        client.start().process(BpmProcess.name("ApplicationScope").elementName("stopApplicationAgents")).execute();

        assertThat(Ivy.var().get("AI.CircuitBreaker.Enabled")).isEqualTo("true");
        assertThat(server.awaitAborted(3, SECONDS)).isTrue();
        var stopped = running.get(3, SECONDS);
        assertThat(stopped.param("isStopped", Boolean.class)).isTrue();
        assertThat(stopped.param("analysisResult", String.class)).isNullOrEmpty();
        assertThat(server.requestCount()).isOne();
        assertThat(AgentExecutionRegistry.shared().list(appId)).isEmpty();

        // While breaker is enabled, a new invocation cannot reach the provider
        var blocked = client.start().subProcess(AGENT).withParam("invoiceContent", "Blocked").as().systemUser()
            .execute().subResult();
        assertThat(blocked.param("isStopped", Boolean.class)).isTrue();
        assertThat(server.requestCount()).isOne();

        CircuitBreakerSignal.resumeAll();
        assertThat(Ivy.var().get("AI.CircuitBreaker.Enabled")).isEqualTo("false");
        var fresh = client.start().subProcess(AGENT).withParam("invoiceContent", "Invoice").as().systemUser()
            .execute().subResult();
        assertThat(fresh.param("isStopped", Boolean.class)).isFalse();
        assertThat(fresh.param("analysisResult", String.class)).isEqualTo("fresh");
        assertThat(server.requestCount()).isEqualTo(2);
      } finally {
        CircuitBreakerSignal.resumeAll();
      }
    }
  }

  @Test
  void individualStopCancelsAgentAAndNextAgentBCompletesInSameWorkflowWithoutResume(
      BpmClient client, AppFixture fixture) throws Exception {
    long appId = Application.current().id();
    try (var server = new StalledHttpServer(false)) {
      configureOpenAi(fixture, server);
      var req = client.start().process(STOP_A_THEN_B).as().systemUser();
      var running = IvyAsyncExecutor.create().get(() -> Sudo.get(() -> req.execute()));
      assertThat(server.awaitStalled(10, SECONDS)).isTrue();
      var active = AgentExecutionRegistry.shared().list(appId);
      assertThat(active).hasSize(1);
      var snapA = active.getFirst();
      assertThat(snapA.elementName()).isEqualTo("Agent A");
      assertThat(snapA.caseId()).isPresent();
      assertThat(snapA.taskId()).isPresent();
      assertThat(snapA.requestId()).isPresent();
      assertThat(snapA.caseStartElementId()).isPresent();

      assertThat(AgentExecutionRegistry.shared().stop(snapA.runId())).isTrue();
      assertThat(server.awaitAborted(3, SECONDS)).isTrue();

      var result = running.get(5, SECONDS);
      ExecutionLifecycleTestData data = result.data().last();
      assertThat(data.getStoppedA()).isTrue();
      assertThat(data.getResultA()).isNullOrEmpty();
      assertThat(data.getErrorCode()).isEqualTo("smartworkflow:stop");
      assertThat(data.getErrorMessage()).contains(snapA.runId().toString());
      assertThat(data.getStoppedB()).isNotEqualTo(Boolean.TRUE);
      assertThat(data.getResultB()).isEqualTo("fresh");
      assertThat(server.requestCount()).isEqualTo(2);
      assertThat(Ivy.var().get("AI.CircuitBreaker.Enabled")).isEqualTo("false");
      assertThat(AgentExecutionRegistry.shared().list(appId)).isEmpty();
    }
  }

  @Test
  void ivyProgramTimeoutCallsAbortWithoutTrippingCircuitBreakerOrStopBoundary(BpmClient client, AppFixture fixture)
      throws Exception {
    long appId = Application.current().id();
    try (var server = new StalledHttpServer(false)) {
      configureOpenAi(fixture, server);
      var req = client.start().process(TIMEOUT_AGENT).as().systemUser();
      var running = IvyAsyncExecutor.create().get(() -> Sudo.get(() -> req.execute()));
      assertThat(server.awaitStalled(10, SECONDS)).isTrue();
      // Ivy's 1-second timeout must invoke AgentProgramExecution.abort() and close the socket
      assertThat(server.awaitAborted(5, SECONDS)).isTrue();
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
  void openBreakerSkipsClassifierAndModel(BpmClient client, AppFixture fixture) {
    var calls = new AtomicInteger();
    DummyChatModelProvider.defineChatText(_ -> {
      calls.incrementAndGet();
      return "NO";
    });
    try {
      fixture.var(AiConf.DEFAULT_PROVIDER, DummyChatModelProvider.NAME);
      fixture.var(GuardrailCollector.DEFAULT_INPUT_GUARDRAILS, AiPromptInjectionInputGuardrail.class.getSimpleName());
      fixture.var("AI.CircuitBreaker.Enabled", "true");

      var result = client.start().subProcess(AGENT).withParam("invoiceContent", "Blocked").as().systemUser()
          .execute().subResult();

      assertThat(result.param("isStopped", Boolean.class)).isTrue();
      assertThat(calls.get()).isZero();
    } finally {
      DummyChatModelProvider.defineChatText(_ -> "Not implemented!");
    }
  }

  private static void configureOpenAi(AppFixture fixture, StalledHttpServer server) {
    fixture.var("AI.CircuitBreaker.Enabled", "false");
    fixture.var(AiConf.DEFAULT_PROVIDER, "OpenAI");
    fixture.var(OpenAiConf.BASE_URL, server.url());
    fixture.var(OpenAiConf.API_KEY, "local");
  }
}
