package com.axonivy.utils.smart.workflow.execution.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.apache.commons.lang3.exception.ExceptionUtils;

import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;

import ch.ivyteam.ivy.application.app.Application;

/**
 * Node-local registry of active {@link AgentExecution} instances shared by the program execution
 * wrapper and the circuit breaker.
 */
public final class AgentExecutionRegistry {

  private static final ScopedValue<AgentExecution> CURRENT = ScopedValue.newInstance();
  private static final AgentExecutionRegistry SHARED = new AgentExecutionRegistry();

  private final Map<UUID, AgentExecution> active = new ConcurrentHashMap<>();

  AgentExecutionRegistry() {}

  public static AgentExecutionRegistry shared() {
    return SHARED;
  }

  public static Optional<AgentExecution> current() {
    return CURRENT.isBound() ? Optional.of(CURRENT.get()) : Optional.empty();
  }

  public static void runBound(AgentExecution run, Runnable action) {
    SHARED.register(run);
    try (run) {
      ScopedValue.where(CURRENT, run).run(action);
    } finally {
      SHARED.unregister(run);
    }
  }

  public static void checkCurrentNotStopped() {
    current().ifPresent(AgentExecution::checkNotStopped);
  }

  /**
   * Resolves a stop or engine-abort exception from {@code throwable} or the currently bound execution.
   */
  public static Optional<RuntimeException> findStopException(Throwable throwable) {
    return findStopException(current().orElse(null), throwable);
  }

  public static Optional<RuntimeException> findStopException(AgentExecution run, Throwable throwable) {
    var stopped = Optional.ofNullable(run).flatMap(AgentExecution::stopException);
    if (stopped.isPresent() || throwable == null) {
      return stopped;
    }
    var aborted = ExceptionUtils.throwableOfType(throwable, AgentExecution.Aborted.class);
    return aborted != null ? Optional.of(aborted)
        : Optional.ofNullable(ExceptionUtils.throwableOfType(throwable, CircuitBreakerOpenException.class));
  }

  public static void rethrowIfStopped(Throwable throwable) {
    findStopException(throwable).ifPresent(ex -> {
      throw ex;
    });
  }

  public void register(AgentExecution run) {
    Objects.requireNonNull(run, "run");
    if (active.putIfAbsent(run.runId(), run) != null) {
      throw new IllegalStateException("Execution already registered for runId " + run.runId());
    }
  }

  public void unregister(AgentExecution run) {
    active.remove(run.runId(), run);
  }

  public List<AgentExecution.Snapshot> list(long applicationId) {
    return active.values().stream()
        .filter(run -> run.applicationId() == applicationId)
        .map(AgentExecution::snapshot)
        .toList();
  }

  /**
   * Stops a single active execution in the caller's current application.
   * Rejects missing, foreign, completed, or already-stopping runs.
   */
  public boolean stop(UUID runId) {
    return stop(Application.current().id(), runId);
  }

  boolean stop(long applicationId, UUID runId) {
    if (runId == null) {
      return false;
    }
    AgentExecution target = active.get(runId);
    if (target == null || target.applicationId() != applicationId) {
      return false;
    }
    return target.stop(AgentExecution.StopCause.individual(runId));
  }

  public void stopAll(long applicationId, String reason) {
    markAllStopped(applicationId, reason).run();
  }

  /** Mark every matching run now. Invoke the returned cancellations outside the signal lock. */
  public Runnable markAllStopped(long applicationId, String reason) {
    var cause = AgentExecution.StopCause.circuitBreaker(reason);
    var pending = new ArrayList<Runnable>();
    for (var run : active.values()) {
      if (run.applicationId() == applicationId) {
        run.beginStop(cause, pending);
      }
    }
    return () -> AgentExecution.runCancellations(pending);
  }
}
