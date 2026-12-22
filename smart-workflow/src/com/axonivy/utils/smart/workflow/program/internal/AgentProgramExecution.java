package com.axonivy.utils.smart.workflow.program.internal;

import java.util.Objects;
import java.util.function.Consumer;

import com.axonivy.utils.smart.workflow.execution.internal.AgentExecution;
import com.axonivy.utils.smart.workflow.execution.internal.AgentExecutionRegistry;
import com.axonivy.utils.smart.workflow.guardrails.GuardrailErrors;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;

import ch.ivyteam.ivy.bpm.error.BpmError;
import ch.ivyteam.ivy.process.program.activity.AbortableExecution;
import ch.ivyteam.ivy.process.program.exec.ProgramContext;
import dev.langchain4j.guardrail.InputGuardrailException;
import dev.langchain4j.guardrail.OutputGuardrailException;

/**
 * Per-invocation Ivy {@link AbortableExecution} wrapping the full lifecycle of an agent call,
 * from prompt expansion through output mapping.
 */
public final class AgentProgramExecution implements AbortableExecution {

  private final Consumer<ProgramContext> executor;
  private final Object lock = new Object();
  private AgentExecution execution;
  private boolean abortedBeforeStart;

  public AgentProgramExecution() {
    this(context -> new AgentCallExecutor(context).execute());
  }

  AgentProgramExecution(Consumer<ProgramContext> executor) {
    this.executor = Objects.requireNonNull(executor, "executor");
  }

  @Override
  public void execute(ProgramContext context) {
    AgentExecution run = AgentExecution.capture(context);
    synchronized (lock) {
      if (abortedBeforeStart) {
        // Apply the pending abort before any registry caller can select this run.
        run.stop(AgentExecution.StopCause.ivyAbort(run.runId()));
      }
      execution = run;
    }
    try {
      AgentExecutionRegistry.runBound(run, () -> {
        run.checkNotStopped();
        executor.accept(context);
      });
      // Closing atomically rejects further stops, including on an empty query.
      run.checkNotStopped();
    } catch (RuntimeException ex) {
      // Only this run's accepted stop can override an already translated BPM error.
      if (ex instanceof BpmError && !run.isStopped()) {
        throw ex;
      }
      var failure = AgentExecutionRegistry.findStopException(run, ex).orElse(ex);
      if (failure instanceof CircuitBreakerOpenException
          || failure instanceof InputGuardrailException || failure instanceof OutputGuardrailException) {
        GuardrailErrors.throwError(failure);
      }
      throw failure;
    }
  }

  @Override
  public void abort() {
    AgentExecution current;
    synchronized (lock) {
      current = execution;
      if (current == null) {
        abortedBeforeStart = true;
        return;
      }
    }
    current.stop(AgentExecution.StopCause.ivyAbort(current.runId()));
  }
}
