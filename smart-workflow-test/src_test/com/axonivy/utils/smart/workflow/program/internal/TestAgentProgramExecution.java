package com.axonivy.utils.smart.workflow.program.internal;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.axonivy.utils.smart.workflow.AgenticProcessCall;
import com.axonivy.utils.smart.workflow.execution.internal.AgentExecution;
import com.axonivy.utils.smart.workflow.execution.internal.AgentExecutionRegistry;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;
import com.axonivy.utils.smart.workflow.guardrails.input.AiPromptInjectionInputGuardrail;
import com.axonivy.utils.smart.workflow.model.ChatModelFactory.AiConf;
import com.axonivy.utils.smart.workflow.model.dummy.DummyChatModelProvider;
import com.axonivy.utils.smart.workflow.observability.customfields.CustomFieldTrackingListener;
import com.axonivy.utils.smart.workflow.test.ExecutionLifecycleTestData;

import ch.ivyteam.ivy.application.app.Application;
import ch.ivyteam.ivy.bpm.engine.client.BpmClient;
import ch.ivyteam.ivy.bpm.engine.client.element.BpmElement;
import ch.ivyteam.ivy.bpm.engine.client.element.BpmProcess;
import ch.ivyteam.ivy.bpm.error.BpmError;
import ch.ivyteam.ivy.bpm.exec.client.IvyProcessTest;
import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.environment.Ivy;
import ch.ivyteam.ivy.process.program.activity.AbortableExecution;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.guardrail.InputGuardrailException;
import dev.langchain4j.guardrail.OutputGuardrailException;
import dev.langchain4j.invocation.InvocationContext;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.service.tool.ToolErrorContext;

@IvyProcessTest
class TestAgentProgramExecution {

  private static final BpmElement WORKFLOW = BpmProcess.name("ExecutionLifecycleTest").elementName("stopAThenRunB");
  private static final BpmElement FIND_BRAND = BpmProcess.name("BrandTools").elementName("Find exact product brand");

  @BeforeEach
  void setup(AppFixture fixture) {
    fixture.var("AI.CircuitBreaker.Enabled", "false");
    fixture.var(AiConf.DEFAULT_PROVIDER, DummyChatModelProvider.NAME);
  }

  @AfterEach
  void tearDown() {
    DummyChatModelProvider.defineSetup(() -> {});
    DummyChatModelProvider.defineChatText(_ -> "Not implemented!");
  }

  @Test
  void newExecutionReturnsDistinctPerInvocationInstances() {
    var call = new AgenticProcessCall();
    AbortableExecution first = call.newExecution();
    AbortableExecution second = call.newExecution();

    assertThat(first).isInstanceOf(AgentProgramExecution.class);
    assertThat(second).isInstanceOf(AgentProgramExecution.class);
    assertThat(first).isNotSameAs(second);

    // Late abort after completion does nothing
    var noop = new AgentProgramExecution(_ -> {});
    noop.execute(null);
    noop.abort();
    assertThat(activeRuns()).isEmpty();
  }

  @Test
  void stopDuringSetupLeavesCaseAndTasksUnmarked(BpmClient client, AppFixture fixture) {
    fixture.var(CustomFieldTrackingListener.Var.ENABLED, "true");
    DummyChatModelProvider.defineSetup(TestAgentProgramExecution::stopCurrentRun);
    var calls = new AtomicInteger();
    DummyChatModelProvider.defineChatText(_ -> {
      calls.incrementAndGet();
      return "unexpected";
    });

    var result = client.start().process(WORKFLOW).execute();

    ExecutionLifecycleTestData data = result.data().last();
    assertThat(data.getStoppedA()).isTrue();
    assertThat(data.getStoppedB()).isTrue();
    assertThat(calls.get()).isZero();
    var workflowCase = result.workflow().activeCase();
    assertThat(workflowCase.customFields().stringField(CustomFieldTrackingListener.AI_ASSISTED).get()).isEmpty();
    assertThat(workflowCase.tasks().all()).isNotEmpty().allSatisfy(task ->
        assertThat(task.customFields().stringField(CustomFieldTrackingListener.AI_ASSISTED).get()).isEmpty());
  }

  enum StopPoint { MODEL, FIRST_TOOL, NONE }

  @ParameterizedTest
  @EnumSource(StopPoint.class)
  void stopPreventsRemainingToolsAndNextModelTurn(StopPoint stop, BpmClient client) {
    var tools = new AtomicInteger();
    client.mock().element(FIND_BRAND).with(data -> {
      if (tools.incrementAndGet() == 1 && stop == StopPoint.FIRST_TOOL) {
        stopCurrentRun();
      }
      return data;
    });
    var calls = new AtomicInteger();
    DummyChatModelProvider.defineChat(request -> {
      if ("Agent B".equals(AgentExecutionRegistry.current().orElseThrow().snapshot().elementName())) {
        return ChatResponse.builder().aiMessage(AiMessage.from("fresh")).build();
      }
      if (calls.incrementAndGet() == 1) {
        if (stop == StopPoint.MODEL) {
          stopCurrentRun();
        }
        return ChatResponse.builder().aiMessage(AiMessage.from(findBrand("first"), findBrand("second"))).build();
      }
      var results = request.messages().stream()
          .filter(ToolExecutionResultMessage.class::isInstance)
          .map(ToolExecutionResultMessage.class::cast);
      assertThat(results).hasSize(2).allSatisfy(result -> assertThat(result.isError()).isNotEqualTo(true));
      return ChatResponse.builder().aiMessage(AiMessage.from("2025")).build();
    });

    ExecutionLifecycleTestData data = client.start().process(WORKFLOW).execute().data().last();
    assertThat(data.getResultB()).isEqualTo("fresh");
    if (stop == StopPoint.NONE) {
      assertThat(data.getResultA()).isEqualTo("2025");
      assertThat(tools.get()).isEqualTo(2);
      assertThat(calls.get()).isEqualTo(2);
    } else {
      assertThat(data.getErrorCode()).isEqualTo("smartworkflow:stop");
      assertThat(data.getResultA()).isNullOrEmpty();
      assertThat(tools.get()).isEqualTo(stop == StopPoint.MODEL ? 0 : 1);
      assertThat(calls.get()).isOne();
    }
    assertThat(Ivy.var().get("AI.CircuitBreaker.Enabled")).isEqualTo("false");
    assertThat(activeRuns()).isEmpty();
  }

  private static void stopCurrentRun() {
    var run = AgentExecutionRegistry.current().orElseThrow();
    assertThat(AgentExecutionRegistry.shared().stop(run.runId())).isTrue();
  }

  private static ToolExecutionRequest findBrand(String id) {
    return ToolExecutionRequest.builder().id(id).name("findProductBrand").arguments("{\"searchCriteria\":{}}").build();
  }

  @Test
  void individualStopSkipsClassifierEvenWithoutHttp() {
    var calls = new AtomicInteger();
    DummyChatModelProvider.defineChatText(_ -> {
      calls.incrementAndGet();
      return "NO";
    });
    var execution = new AgentProgramExecution(_ -> {
      stopCurrentRun();
      new AiPromptInjectionInputGuardrail().evaluate("Check this prompt");
    });

    assertThatThrownBy(() -> execution.execute(null)).isInstanceOf(BpmError.class);
    assertThat(calls.get()).isZero();
  }

  @Test
  void earlyAbortPreventsUserCodeAndLeavesCircuitBreakerUnchanged() {
    var ran = new AtomicBoolean();
    var execution = new AgentProgramExecution(_ -> ran.set(true));

    execution.abort();
    assertThatThrownBy(() -> execution.execute(null))
        .isInstanceOf(AgentExecution.Aborted.class);

    assertThat(ran.get()).isFalse();
    assertThat(activeRuns()).isEmpty();
    assertThat(Ivy.var().get("AI.CircuitBreaker.Enabled")).isEqualTo("false");
  }

  @Test
  void abortFromOutsideIvyCancelsOnlyTheNestedExecution() {
    var cancelled = new CountDownLatch(1);
    var entered = new CountDownLatch(1);
    var inner = new AgentProgramExecution(_ -> {
      assertThat(activeRuns()).hasSize(2);
      AgentExecutionRegistry.current().orElseThrow().attach(cancelled::countDown);
      entered.countDown();
      await(cancelled);
    });
    new AgentProgramExecution(_ -> {
      var outer = AgentExecutionRegistry.current().orElseThrow();
      // The engine can abort from a thread without an Ivy context.
      var abort = CompletableFuture.runAsync(() -> {
        await(entered);
        assertThat(AgentExecutionRegistry.current()).isEmpty();
        inner.abort();
      });
      assertThatThrownBy(() -> inner.execute(null)).isInstanceOf(AgentExecution.Aborted.class);
      abort.join();
      assertThat(AgentExecutionRegistry.current()).contains(outer);
      assertThat(activeRuns()).containsExactly(outer.snapshot());
      assertThat(outer.isStopped()).isFalse();
    }).execute(null);
    assertThat(AgentExecutionRegistry.current()).isEmpty();
    assertThat(activeRuns()).isEmpty();
    assertThat(Ivy.var().get("AI.CircuitBreaker.Enabled")).isEqualTo("false");
  }

  private static void await(CountDownLatch latch) {
    try {
      assertThat(latch.await(5, SECONDS)).isTrue();
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw new AssertionError(ex);
    }
  }

  @Test
  void registryEmptiesAfterFailuresAndPreservesErrorContracts() {
    assertThatThrownBy(() -> new AgentProgramExecution(_ -> {
      throw new IllegalArgumentException("bad input");
    }).execute(null)).isInstanceOf(IllegalArgumentException.class).hasMessage("bad input");
    assertThat(activeRuns()).isEmpty();

    // Existing BpmError is not translated twice
    var existingBpm = BpmError.create("custom:tool:error").withMessage("keep me").build();
    assertThatThrownBy(() -> new AgentProgramExecution(_ -> {
      throw existingBpm;
    }).execute(null)).isSameAs(existingBpm);
    var translated = BpmError.create("smartworkflow:stop")
        .withCause(new CircuitBreakerOpenException("nested")).build();
    assertThatThrownBy(() -> new AgentProgramExecution(_ -> {
      throw translated;
    }).execute(null)).isSameAs(translated);
    assertThat(activeRuns()).isEmpty();

    // Error is not swallowed
    assertThatThrownBy(() -> new AgentProgramExecution(_ -> {
      throw new AssertionError("fatal error");
    }).execute(null)).isInstanceOf(AssertionError.class).hasMessage("fatal error");
    assertThat(activeRuns()).isEmpty();

    assertBpmErrorCode(new InputGuardrailException("blocked input"), "smartworkflow:guardrail:input:violation");
    assertBpmErrorCode(new OutputGuardrailException("blocked output"), "smartworkflow:guardrail:output:violation");
    assertBpmErrorCode(new CircuitBreakerOpenException("run stopped"), "smartworkflow:stop");
  }

  @ParameterizedTest
  @EnumSource(AgentExecution.StopTrigger.class)
  void acceptedStopTakesPrecedenceOverExecutorBpmError(AgentExecution.StopTrigger trigger) {
    var execution = new AgentProgramExecution(_ -> {
      var run = AgentExecutionRegistry.current().orElseThrow();
      var cause = switch (trigger) {
        case INDIVIDUAL -> AgentExecution.StopCause.individual(run.runId());
        case CIRCUIT_BREAKER -> AgentExecution.StopCause.circuitBreaker("application stopped");
        case IVY_ABORT -> AgentExecution.StopCause.ivyAbort(run.runId());
      };
      assertThat(run.stop(cause)).isTrue();
      assertThat(run.state()).isEqualTo(AgentExecution.State.STOPPING);
      throw BpmError.create("custom:tool:error").build();
    });

    var failure = assertThatThrownBy(() -> execution.execute(null));
    if (trigger == AgentExecution.StopTrigger.IVY_ABORT) {
      failure.isInstanceOf(AgentExecution.Aborted.class);
    } else {
      failure.isInstanceOfSatisfying(BpmError.class, error ->
          assertThat(error.getErrorCode()).isEqualTo("smartworkflow:stop"));
    }
    assertThat(activeRuns()).isEmpty();
  }

  @Test
  void ivyToolErrorHandlerPropagatesStopAndAbortInsteadOfReturningToolText() {
    var handler = new IvyToolErrorHandler();
    var toolContext = ToolErrorContext.builder()
        .toolExecutionRequest(ToolExecutionRequest.builder().id("t1").name("myTool").arguments("{}").build())
        .invocationContext(InvocationContext.builder().invocationId(UUID.randomUUID()).build())
        .build();

    assertThat(handler.handle(new IllegalStateException("ordinary failure"), toolContext).text())
        .isEqualTo("ordinary failure");
    assertThatThrownBy(() -> handler.handle(new CircuitBreakerOpenException("stopped"), toolContext))
        .isInstanceOf(CircuitBreakerOpenException.class)
        .hasMessage("stopped");
    assertThatThrownBy(() -> handler.handle(new AgentExecution.Aborted("aborted"), toolContext))
        .isInstanceOf(AgentExecution.Aborted.class)
        .hasMessage("aborted");

    var bpmError = BpmError.create("custom:tool:error")
        .withCause(new CircuitBreakerOpenException("nested")).build();
    assertThatThrownBy(() -> handler.handle(bpmError, toolContext))
        .isInstanceOfSatisfying(BpmError.class, error -> {
          assertThat(error.getErrorCode()).isEqualTo("custom:tool:error");
          assertThat(error.getAttribute("tool.name")).isEqualTo("myTool");
          assertThat(error.getAttribute("ai.invocationId")).isEqualTo(toolContext.invocationContext().invocationId());
        });

    var run = AgentExecution.forApplication(Application.current().id(), "ToolAgent");
    AgentExecutionRegistry.runBound(run, () -> {
      stopCurrentRun();
      assertThatThrownBy(() -> handler.handle(new RuntimeException("socket closed"), toolContext))
          .isInstanceOf(CircuitBreakerOpenException.class)
          .hasMessageContaining(run.runId().toString());
      var lateError = BpmError.create("custom:tool:error").build();
      assertThatThrownBy(() -> handler.handle(lateError, toolContext))
          .isInstanceOf(CircuitBreakerOpenException.class)
          .hasMessageContaining(run.runId().toString());
    });
  }

  private static List<AgentExecution.Snapshot> activeRuns() {
    return AgentExecutionRegistry.shared().list(Application.current().id());
  }

  private static void assertBpmErrorCode(RuntimeException failure, String expectedCode) {
    assertThatThrownBy(() -> new AgentProgramExecution(_ -> {
      throw failure;
    }).execute(null))
        .isInstanceOf(BpmError.class)
        .satisfies(e -> assertThat(((BpmError) e).getErrorCode()).isEqualTo(expectedCode));
    assertThat(activeRuns()).isEmpty();
  }
}
