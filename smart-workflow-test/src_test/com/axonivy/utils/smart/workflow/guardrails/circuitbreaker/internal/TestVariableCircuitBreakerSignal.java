package com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.internal;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.concurrent.FutureTask;

import org.junit.jupiter.api.Test;

import com.axonivy.utils.smart.workflow.execution.internal.AgentExecution;
import com.axonivy.utils.smart.workflow.execution.internal.AgentExecutionRegistry;

import ch.ivyteam.ivy.application.app.Application;
import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.environment.IvyTest;

@IvyTest
class TestVariableCircuitBreakerSignal {

  private final VariableCircuitBreakerSignal signal = new VariableCircuitBreakerSignal();

  @Test
  void stopReason_variableTrue_isTripped(AppFixture fixture) {
    fixture.var(VariableCircuitBreakerSignal.ENABLED_VARIABLE, "true");

    assertThat(signal.stopReason()).contains("All AI agent activities are currently stopped.");
  }

  @Test
  void stopReason_variableTrueIgnoresCase_isTripped(AppFixture fixture) {
    fixture.var(VariableCircuitBreakerSignal.ENABLED_VARIABLE, "TrUe");

    assertThat(signal.stopReason()).isNotEmpty();
  }

  /**
   * The breaker deliberately accepts only "true": a typo in the variable must fail safe by keeping agents
   * running rather than silently stopping the whole application.
   */
  @Test
  void stopReason_looseBooleanValues_isNotTripped(AppFixture fixture) {
    for (String value : List.of("false", "", " ", "yes", "on", "y", "t", "1", "true ")) {
      fixture.var(VariableCircuitBreakerSignal.ENABLED_VARIABLE, value);

      assertThat(signal.stopReason()).as("value '%s'", value).isEmpty();
    }
  }

  @Test
  void resumeCannotOvertakeSelectionButCanFinishDuringCancellation() throws Exception {
    long appId = Application.current().id();
    var registry = AgentExecutionRegistry.shared();
    var old = AgentExecution.forApplication(appId, "Old");
    var fresh = AgentExecution.forApplication(appId, "Fresh");
    registry.register(old);
    var resume = new FutureTask<Void>(() -> {
      VariableCircuitBreakerSignal.setStopAll(appId, false, () -> assertThat(old.isStopped()).isTrue());
      registry.register(fresh);
      return null;
    });
    var thread = Thread.ofPlatform().unstarted(resume);
    old.attach(() -> {
      try {
        resume.get(5, SECONDS);
      } catch (Exception ex) {
        throw new AssertionError("Resume must be able to finish during cancellation", ex);
      }
    });
    try (old; fresh) {
      assertThatThrownBy(() -> VariableCircuitBreakerSignal.setStopAll(appId, true, () -> {
        throw new IllegalStateException("write failed");
      })).hasMessage("write failed");
      assertThat(old.isStopped()).isFalse();

      VariableCircuitBreakerSignal.setStopAll(appId, true, () -> {
        thread.start();
        // Wait for real contention before allowing selection to proceed.
        long deadline = System.nanoTime() + SECONDS.toNanos(5);
        while (thread.isAlive() && thread.getState() != Thread.State.BLOCKED && System.nanoTime() < deadline) {
          Thread.onSpinWait();
        }
        assertThat(thread.getState()).isEqualTo(Thread.State.BLOCKED);
      });
      resume.get(5, SECONDS);
      assertThat(old.isStopped()).isTrue();
      assertThat(fresh.isStopped()).isFalse();
    } finally {
      thread.join(5000);
      registry.unregister(old);
      registry.unregister(fresh);
    }
  }
}
