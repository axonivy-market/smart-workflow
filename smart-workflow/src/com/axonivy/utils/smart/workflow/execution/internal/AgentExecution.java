package com.axonivy.utils.smart.workflow.execution.internal;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.Supplier;

import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;

import ch.ivyteam.ivy.application.app.Application;
import ch.ivyteam.ivy.process.program.exec.ProgramContext;
import ch.ivyteam.ivy.request.IRequest;
import ch.ivyteam.ivy.workflow.ICase;
import ch.ivyteam.ivy.workflow.ITask;
import ch.ivyteam.log.Logger;
import dev.langchain4j.exception.NonRetriableException;

/**
 * Per-invocation execution state for an agent call, independent of any HTTP transport.
 * Owns its lifecycle state, first stop cause and temporary cancellable resource handles.
 */
public final class AgentExecution implements AutoCloseable {

  private static final Logger LOGGER = Logger.getLogger(AgentExecution.class);

  public enum State { RUNNING, MAPPING, STOPPING, FINISHED }

  public enum StopTrigger { CIRCUIT_BREAKER, INDIVIDUAL, IVY_ABORT }

  /** Immutable data for listing runs, without prompts, live Ivy objects or cancellation handles. */
  public record Snapshot(UUID runId, long applicationId, Instant startedAt, State state,
      String elementName, OptionalLong caseId, OptionalLong taskId, Optional<String> requestId,
      Optional<String> caseStartElementId, Optional<StopCause> stopCause) {

    Snapshot withState(State state, Optional<StopCause> cause) {
      return new Snapshot(runId, applicationId, startedAt, state, elementName, caseId, taskId,
          requestId, caseStartElementId, cause);
    }
  }

  /** Preserve Ivy timeout and shutdown handling without triggering a circuit breaker error. */
  public static final class Aborted extends NonRetriableException {
    private static final long serialVersionUID = 1L;

    public Aborted(String message) {
      super(message);
    }
  }

  public record StopCause(StopTrigger trigger, String message) {
    public StopCause {
      Objects.requireNonNull(trigger, "trigger");
      Objects.requireNonNull(message, "message");
    }

    public static StopCause circuitBreaker(String message) {
      return new StopCause(StopTrigger.CIRCUIT_BREAKER, message);
    }

    public static StopCause individual(UUID runId) {
      return new StopCause(StopTrigger.INDIVIDUAL, "Agent execution " + runId + " was stopped.");
    }

    public static StopCause ivyAbort(UUID runId) {
      return new StopCause(StopTrigger.IVY_ABORT, "Agent execution " + runId + " was aborted by the engine.");
    }
  }

  @FunctionalInterface
  public interface Registration extends AutoCloseable {
    @Override
    void close();
  }

  // Transitions and resource ownership share one lock. Readers see one immutable version.
  private volatile Snapshot snapshot;
  private final Map<Object, Runnable> resources = new LinkedHashMap<>();

  private AgentExecution(Snapshot base) {
    this.snapshot = base;
  }

  public static AgentExecution capture(ProgramContext context) {
    String name = context == null ? null : safeGet(() -> context.element().name());
    ICase currentCase = safeGet(ICase::current);
    OptionalLong caseId = optionalId(() -> currentCase.getId());
    OptionalLong taskId = optionalId(() -> ITask.current().getId());
    var caseStartElementId = optionalText(() -> currentCase.getProcessStart().getProcessElementId());
    var requestId = optionalText(() -> IRequest.current().getRequestId());

    return new AgentExecution(new Snapshot(
        UUID.randomUUID(), Application.current().id(), Instant.now(), State.RUNNING,
        name, caseId, taskId, requestId, caseStartElementId, Optional.empty()));
  }

  public static AgentExecution forApplication(long applicationId, String elementName) {
    return new AgentExecution(new Snapshot(
        UUID.randomUUID(), applicationId, Instant.now(), State.RUNNING, elementName,
        OptionalLong.empty(), OptionalLong.empty(), Optional.empty(), Optional.empty(), Optional.empty()));
  }

  public UUID runId() {
    return snapshot.runId();
  }

  public long applicationId() {
    return snapshot.applicationId();
  }

  public Snapshot snapshot() {
    return snapshot;
  }

  public State state() {
    return snapshot.state();
  }

  public boolean isStopped() {
    return snapshot.stopCause().isPresent();
  }

  public int activeResourceCount() {
    synchronized (resources) {
      return resources.size();
    }
  }

  public void checkNotStopped() {
    stopException().ifPresent(ex -> {
      throw ex;
    });
  }

  Optional<RuntimeException> stopException() {
    return snapshot.stopCause().map(cause -> cause.trigger() == StopTrigger.IVY_ABORT
        ? new Aborted(cause.message()) : new CircuitBreakerOpenException(cause.message()));
  }

  /** Once assignment starts a stop can no longer prevent the side effect. */
  public void beginMapping() {
    synchronized (resources) {
      requireRunning();
      snapshot = snapshot.withState(State.MAPPING, Optional.empty());
    }
  }

  private void requireRunning() {
    checkNotStopped();
    if (state() != State.RUNNING) {
      throw new IllegalStateException("Agent execution " + runId() + " is already " + state());
    }
  }

  /**
   * Attaches a cancellable resource and returns an idempotent release handle.
   * Rejects attachment if the execution is already stopping or finished.
   */
  public Registration attach(Runnable cancel) {
    Objects.requireNonNull(cancel, "cancel");
    Object token = new Object();
    synchronized (resources) {
      requireRunning();
      resources.put(token, cancel);
    }
    return () -> {
      synchronized (resources) {
        resources.remove(token);
      }
    };
  }

  public boolean stop(StopCause cause) {
    var pending = new ArrayList<Runnable>();
    if (!beginStop(cause, pending)) {
      return false;
    }
    runCancellations(pending);
    return true;
  }

  boolean beginStop(StopCause cause, List<Runnable> pending) {
    Objects.requireNonNull(cause, "cause");
    synchronized (resources) {
      if (state() != State.RUNNING) {
        return false;
      }
      snapshot = snapshot.withState(State.STOPPING, Optional.of(cause));
      pending.addAll(resources.values());
      resources.clear();
      return true;
    }
  }

  @Override
  public void close() {
    List<Runnable> pending;
    synchronized (resources) {
      snapshot = snapshot.withState(State.FINISHED, snapshot.stopCause());
      pending = List.copyOf(resources.values());
      resources.clear();
    }
    runCancellations(pending);
  }

  static void runCancellations(List<Runnable> pending) {
    for (Runnable cancel : pending) {
      try {
        cancel.run();
      } catch (RuntimeException ex) {
        LOGGER.warn("Failed to cancel active execution resource", ex);
      }
    }
  }

  private static OptionalLong optionalId(Supplier<Long> supplier) {
    Long id = safeGet(supplier);
    return id == null ? OptionalLong.empty() : OptionalLong.of(id);
  }

  private static Optional<String> optionalText(Supplier<String> supplier) {
    return Optional.ofNullable(safeGet(supplier)).filter(id -> !id.isBlank());
  }

  private static <T> T safeGet(Supplier<T> supplier) {
    try {
      return supplier.get();
    } catch (RuntimeException ex) {
      return null;
    }
  }
}
