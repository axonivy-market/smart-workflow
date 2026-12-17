package com.axonivy.utils.smart.workflow.client;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import org.apache.commons.lang3.exception.ExceptionUtils;

import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;

import ch.ivyteam.ivy.environment.Ivy;

/**
 * Chat-scoped cancellation registry linking active agent executions in an application to their
 * in-flight HTTP requests.
 */
public final class HttpCancellation {

  private static final ScopedValue<Chat> CURRENT = ScopedValue.newInstance();
  private static final Set<Chat> ACTIVE = new HashSet<>();

  private HttpCancellation() {}

  public static <T> T chat(long application, Supplier<T> call) {
    var chat = new Chat(application);
    synchronized (ACTIVE) {
      ACTIVE.add(chat);
    }
    try {
      T result = ScopedValue.where(CURRENT, chat).call(call::get);
      chat.check();
      return result;
    } catch (RuntimeException ex) {
      chat.check();
      throw ex;
    } finally {
      synchronized (ACTIVE) {
        ACTIVE.remove(chat);
      }
    }
  }

  public static void stopAll(long application, String reason) {
    List<Runnable> toCancel = new ArrayList<>();
    synchronized (ACTIVE) {
      for (var chat : ACTIVE) {
        if (chat.application == application) {
          if (chat.stopReason == null) {
            chat.stopReason = reason;
          }
          toCancel.addAll(chat.requests);
          chat.requests.clear();
        }
      }
    }
    for (var cancel : toCancel) {
      try {
        cancel.run();
      } catch (RuntimeException ex) {
        Ivy.log().warn("Failed to cancel active HTTP request", ex);
      }
    }
  }

  public static boolean isStopped(Throwable failure) {
    if (CURRENT.isBound() && CURRENT.get().stopReason != null) {
      return true;
    }
    return failure != null
        && ExceptionUtils.throwableOfType(failure, CircuitBreakerOpenException.class) != null;
  }

  public static RuntimeException unwrap(RuntimeException failure) {
    if (CURRENT.isBound()) {
      CURRENT.get().check();
    }
    var stop = ExceptionUtils.throwableOfType(failure, CircuitBreakerOpenException.class);
    return stop != null ? stop : failure;
  }

  static void checkIfStopped() {
    if (CURRENT.isBound()) {
      CURRENT.get().check();
    }
  }

  static Runnable attach(Runnable cancel) {
    if (!CURRENT.isBound()) {
      return null;
    }
    var chat = CURRENT.get();
    synchronized (ACTIVE) {
      chat.check();
      chat.requests.add(cancel);
    }
    return () -> {
      synchronized (ACTIVE) {
        chat.requests.remove(cancel);
      }
    };
  }

  static void detach(Runnable handle) {
    if (handle != null) {
      handle.run();
    }
  }

  static int activeChatCount() {
    synchronized (ACTIVE) {
      return ACTIVE.size();
    }
  }

  static int pendingRequestCount() {
    synchronized (ACTIVE) {
      int total = 0;
      for (var chat : ACTIVE) {
        total += chat.requests.size();
      }
      return total;
    }
  }

  private static final class Chat {
    final long application;
    final Set<Runnable> requests = new LinkedHashSet<>();
    volatile String stopReason;

    Chat(long application) {
      this.application = application;
    }

    void check() {
      String reason = stopReason;
      if (reason != null) {
        throw new CircuitBreakerOpenException(reason);
      }
    }
  }
}
