package com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.internal;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import com.axonivy.utils.smart.workflow.execution.internal.AgentExecutionRegistry;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerSignal;

import ch.ivyteam.ivy.application.app.Application;
import ch.ivyteam.ivy.environment.Ivy;

public class VariableCircuitBreakerSignal implements CircuitBreakerSignal {

  static final String ENABLED_VARIABLE = "AI.CircuitBreaker.Enabled";

  private static final ConcurrentHashMap<Long, Object> APP_LOCKS = new ConcurrentHashMap<>();
  private static final String STOP_MESSAGE = "All AI agent activities are currently stopped.";

  @Override
  public Optional<String> stopReason() {
    try {
      if (!"true".equalsIgnoreCase(Ivy.var().get(ENABLED_VARIABLE))) {
        return Optional.empty();
      }
      return Optional.of(STOP_MESSAGE);
    } catch (RuntimeException ex) {
      return Optional.empty();
    }
  }

  public static void setStopAll(boolean stop) {
    setStopAll(Application.current().id(), stop, () -> Ivy.var().set(ENABLED_VARIABLE, Boolean.toString(stop)));
  }

  static void setStopAll(long applicationId, boolean stop, Runnable writeVariable) {
    Runnable cancel;
    // A resume must not admit a fresh run while an earlier stop is still selecting targets.
    synchronized (APP_LOCKS.computeIfAbsent(applicationId, _ -> new Object())) {
      writeVariable.run();
      if (!stop) {
        return;
      }
      cancel = AgentExecutionRegistry.shared().markAllStopped(applicationId, STOP_MESSAGE);
    }
    cancel.run();
  }
}
