package com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.internal;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerSignal;

/** Tracks active agent runs per application so local or Cockpit breaker opens cancel in-flight calls. */
public final class AgentRunRegistry {
  private static final long DEFAULT_POLL_MILLIS = 100;
  private static final ScheduledExecutorService OBSERVER_POOL = Executors.newSingleThreadScheduledExecutor(runnable -> {
    var thread = new Thread(runnable, "smart-workflow-circuit-breaker-observer");
    thread.setDaemon(true);
    return thread;
  });
  private static final AgentRunRegistry LOCAL = new AgentRunRegistry(DEFAULT_POLL_MILLIS, ex ->
      System.getLogger(AgentRunRegistry.class.getName()).log(System.Logger.Level.ERROR,
          "Circuit breaker observer or cancellation failed", ex));
  private static final ScopedValue<Run> CURRENT = ScopedValue.newInstance();

  private enum State {
    RUNNING, STOP_REQUESTED, ENGINE_ABORTED, COMPLETING
  }

  private final Map<Long, ApplicationRuns> applications = new HashMap<>();
  private final long pollIntervalMillis;
  private final Consumer<RuntimeException> reportFailure;

  private static final class ApplicationRuns {
    final Set<Run> runs = new LinkedHashSet<>();
    final Object commands = new Object();
    int writers;
    BooleanSupplier externalOpen;
    ScheduledFuture<?> observer;
  }

  AgentRunRegistry(Consumer<RuntimeException> reportFailure) {
    this(0, reportFailure);
  }

  AgentRunRegistry(Duration pollInterval, Consumer<RuntimeException> reportFailure) {
    this(Math.max(0, pollInterval.toMillis()), reportFailure);
  }

  private AgentRunRegistry(long pollIntervalMillis, Consumer<RuntimeException> reportFailure) {
    this.pollIntervalMillis = pollIntervalMillis;
    this.reportFailure = reportFailure;
  }

  public static AgentRunRegistry local() {
    return LOCAL;
  }

  public Execution newExecution() {
    return new Execution();
  }

  public static Run currentOrNull() {
    return CURRENT.isBound() ? CURRENT.get() : null;
  }

  public static Run current() {
    return CURRENT.get();
  }

  void setBreaker(long appId, boolean open, Runnable persist) {
    ApplicationRuns app;
    synchronized (this) {
      app = applications.computeIfAbsent(appId, _ -> new ApplicationRuns());
      app.writers++; // Keep this application's command lock stable through the write.
    }
    var handles = new ArrayList<Runnable>();
    try {
      synchronized (app.commands) {
        persist.run();
        if (open) {
          synchronized (this) {
            cancelAll(app.runs, handles);
          }
        }
      }
    } finally {
      synchronized (this) {
        app.writers--;
        removeIfIdle(appId, app);
      }
    }
    deliver(handles);
  }

  private void cancelAll(Collection<Run> runs, List<Runnable> handles) {
    for (var run : runs) {
      run.cancel(State.STOP_REQUESTED, handles);
    }
  }

  void pollNow(long appId) {
    ApplicationRuns app;
    synchronized (this) {
      app = applications.get(appId);
    }
    if (app != null) {
      poll(app);
    }
  }

  private void poll(ApplicationRuns app) {
    List<Run> snapshot;
    BooleanSupplier probe;
    synchronized (this) {
      if (app.runs.isEmpty() || app.externalOpen == null) {
        return;
      }
      snapshot = app.runs.stream().filter(run -> run.state == State.RUNNING).toList();
      probe = app.externalOpen;
    }
    if (snapshot.isEmpty()) {
      return;
    }
    boolean opened;
    try {
      opened = probe.getAsBoolean();
    } catch (RuntimeException ex) {
      reportFailure.accept(ex);
      return;
    }
    if (!opened) {
      return;
    }
    var handles = new ArrayList<Runnable>();
    synchronized (this) {
      // Cancel only runs present when this poll started so a delayed read cannot stop fresh post-resume work.
      for (var run : snapshot) {
        if (app.runs.contains(run)) {
          run.cancel(State.STOP_REQUESTED, handles);
        }
      }
    }
    deliver(handles);
  }

  private void removeIfIdle(long appId, ApplicationRuns app) {
    if (app.runs.isEmpty()) {
      if (app.observer != null) {
        app.observer.cancel(false);
        app.observer = null;
      }
      app.externalOpen = null;
      if (app.writers == 0) {
        applications.remove(appId, app);
      }
    }
  }

  synchronized int activeRuns(long appId) {
    var app = applications.get(appId);
    return app == null ? 0 : app.runs.size();
  }

  synchronized boolean hasObserver(long appId) {
    var app = applications.get(appId);
    return app != null && app.observer != null;
  }

  synchronized int applicationCount() {
    return applications.size();
  }

  private void deliver(List<Runnable> handles) {
    for (var handle : handles) {
      try {
        handle.run();
      } catch (RuntimeException ex) {
        reportFailure.accept(ex);
      }
    }
  }

  /** One engine execution. An abort may arrive before the query has been expanded. */
  public final class Execution {
    private Run active;
    private boolean aborted;

    private Execution() {}

    public void execute(long appId, CircuitBreakerSignal signal, Runnable action) {
      execute(appId, signal, null, action);
    }

    public void execute(long appId, CircuitBreakerSignal signal, BooleanSupplier externalOpen, Runnable action) {
      var run = new Run();
      ApplicationRuns app;
      synchronized (AgentRunRegistry.this) {
        if (aborted) {
          throw new CancellationException("Agent execution aborted by engine");
        }
        app = applications.computeIfAbsent(appId, _ -> new ApplicationRuns());
        app.runs.add(run);
        if (externalOpen != null) {
          app.externalOpen = externalOpen;
          if (app.observer == null && pollIntervalMillis > 0) {
            var target = app;
            app.observer = OBSERVER_POOL.scheduleWithFixedDelay(
                () -> poll(target), pollIntervalMillis, pollIntervalMillis, TimeUnit.MILLISECONDS);
          }
        }
        active = run;
      }
      try {
        ScopedValue.where(CURRENT, run).run(() -> {
          var reason = signal.stopReason();
          run.check();
          if (reason.isPresent()) {
            throw new CircuitBreakerOpenException(reason.get());
          }
          action.run();
        });
      } finally {
        synchronized (AgentRunRegistry.this) {
          active = null;
          run.closed = true;
          run.handles.clear();
          app.runs.remove(run);
          removeIfIdle(appId, app);
        }
      }
    }

    public void abort() {
      var handles = new ArrayList<Runnable>();
      synchronized (AgentRunRegistry.this) {
        aborted = true;
        if (active != null) {
          active.cancel(State.ENGINE_ABORTED, handles);
        }
      }
      deliver(handles);
    }
  }

  public final class Run {
    private final Map<Object, Runnable> handles = new LinkedHashMap<>();
    private State state = State.RUNNING;
    private boolean closed;

    private Run() {}

    private void cancel(State cause, List<Runnable> pending) {
      if (state != State.RUNNING) {
        return;
      }
      state = cause;
      pending.addAll(handles.values());
      handles.clear();
    }

    public boolean cancelled() {
      synchronized (AgentRunRegistry.this) {
        return state == State.STOP_REQUESTED || state == State.ENGINE_ABORTED;
      }
    }

    public void check() {
      synchronized (AgentRunRegistry.this) {
        if (state == State.ENGINE_ABORTED) {
          throw new CancellationException("Agent execution aborted by engine");
        }
        if (state == State.STOP_REQUESTED) {
          throw new CircuitBreakerOpenException("Agent stop requested");
        }
        if (closed || state == State.COMPLETING) {
          throw new IllegalStateException("Agent execution already completed");
        }
      }
    }

    /** The returned cleanup belongs solely to this attachment, even for reused callbacks. */
    public Runnable attach(Runnable cancel) {
      var attempt = new Object();
      synchronized (AgentRunRegistry.this) {
        check();
        handles.put(attempt, cancel);
      }
      return () -> {
        synchronized (AgentRunRegistry.this) {
          handles.remove(attempt);
        }
      };
    }

    public void claimCompletion() {
      synchronized (AgentRunRegistry.this) {
        check();
        state = State.COMPLETING;
      }
    }
  }
}
