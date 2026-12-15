package com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.internal;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;

/** One cancellation scope per synchronous chat, including all SDK retry attempts. */
public final class AgentRunRegistry {
  private static final AgentRunRegistry LOCAL = new AgentRunRegistry(ex ->
      System.getLogger(AgentRunRegistry.class.getName()).log(System.Logger.Level.ERROR, "HTTP cancellation failed", ex));
  private static final ScopedValue<Run> CURRENT = ScopedValue.newInstance();

  private final Map<Long, Set<Run>> active = new HashMap<>();
  private final Object commands = new Object();
  private final Consumer<RuntimeException> reportFailure;

  AgentRunRegistry(Consumer<RuntimeException> reportFailure) {
    this.reportFailure = reportFailure;
  }

  public static AgentRunRegistry local() {
    return LOCAL;
  }

  public static Run currentOrNull() {
    return CURRENT.isBound() ? CURRENT.get() : null;
  }

  public <T> T chat(long application, Supplier<T> chat) {
    var run = new Run();
    synchronized (active) {
      active.computeIfAbsent(application, _ -> new HashSet<>()).add(run);
    }
    T result;
    try {
      result = ScopedValue.where(CURRENT, run).call(chat::get);
    } catch (RuntimeException failure) {
      run.check(); // The SDK may have wrapped the socket error.
      throw failure;
    } finally {
      // Removal is the cutoff between cancellation and mapping the result.
      synchronized (active) {
        var runs = active.get(application);
        runs.remove(run);
        if (runs.isEmpty()) {
          active.remove(application);
        }
      }
    }
    run.check();
    return result;
  }

  void setBreaker(long application, boolean open, Runnable persist) {
    var pending = new ArrayList<Runnable>();
    synchronized (commands) {
      persist.run();
      if (open) {
        synchronized (active) {
          for (var run : active.getOrDefault(application, Set.of())) {
            run.cancelled = true;
            pending.addAll(run.requests.values());
            run.requests.clear();
          }
        }
      }
    }
    // Never hold a registry lock while closing a socket.
    for (var cancel : pending) {
      try {
        cancel.run();
      } catch (RuntimeException ex) {
        reportFailure.accept(ex);
      }
    }
  }

  public final class Run {
    private final Map<Object, Runnable> requests = new HashMap<>();
    private volatile boolean cancelled;

    private Run() {}

    public boolean cancelled() {
      return cancelled;
    }

    public void check() {
      if (cancelled) {
        throw new CircuitBreakerOpenException(VariableCircuitBreakerSignal.STOP_MESSAGE);
      }
    }

    /** Detach only this HTTP attempt, even when a callback is reused. */
    public Runnable attach(Runnable cancel) {
      var key = new Object();
      synchronized (active) {
        check();
        requests.put(key, cancel);
      }
      return () -> {
        synchronized (active) {
          requests.remove(key);
        }
      };
    }
  }
}
