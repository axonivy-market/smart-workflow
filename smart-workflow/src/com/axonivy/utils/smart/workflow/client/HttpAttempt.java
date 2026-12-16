package com.axonivy.utils.smart.workflow.client;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Supplier;

import org.apache.commons.lang3.exception.ExceptionUtils;

import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;

import jakarta.ws.rs.client.Invocation;
import jakarta.ws.rs.client.WebTarget;

/** One synchronous exchange, including reading and closing its response. */
public final class HttpAttempt implements AutoCloseable {
  static final String PROPERTY = HttpAttempt.class.getName();
  private static final ScopedValue<Chat> CURRENT = ScopedValue.newInstance();
  // Guards chat membership and the request callbacks attached by the Apache interceptor.
  private static final Set<Chat> ACTIVE = new HashSet<>();
  private static final Object COMMANDS = new Object();

  // The stop decision must survive SDK retries and an immediate resume.
  private static final class Chat {
    final long application;
    final Set<HttpAttempt> requests = new HashSet<>();
    volatile String stopReason;

    Chat(long application) {
      this.application = application;
    }

    void check() {
      if (stopReason != null) {
        throw new CircuitBreakerOpenException(stopReason);
      }
    }
  }

  public static <T> T chat(long application, Supplier<T> call) {
    var chat = new Chat(application);
    synchronized (ACTIVE) {
      ACTIVE.add(chat);
    }
    T result;
    try {
      result = ScopedValue.where(CURRENT, chat).call(call::get);
    } catch (RuntimeException failure) {
      chat.check(); // The SDK may have wrapped a socket failure.
      throw failure;
    } finally {
      synchronized (ACTIVE) {
        ACTIVE.remove(chat);
      }
    }
    chat.check();
    return result;
  }

  /** Serialize variable writes with the stop snapshot. A null reason resumes new chats. */
  public static void setBreaker(long application, String reason, Runnable persist) {
    var pending = new ArrayList<Runnable>();
    synchronized (COMMANDS) {
      persist.run();
      if (reason == null) {
        return;
      }
      synchronized (ACTIVE) {
        for (var chat : ACTIVE) {
          if (chat.application == application) {
            chat.stopReason = reason;
            chat.requests.forEach(request -> pending.add(request.cancel));
            chat.requests.clear();
          }
        }
      }
    }
    // Socket shutdown must not hold up registration, cleanup or resume.
    for (var cancel : pending) {
      try {
        cancel.run();
      } catch (RuntimeException ex) {
        System.getLogger(HttpAttempt.class.getName()).log(System.Logger.Level.ERROR, "HTTP cancellation failed", ex);
      }
    }
  }

  private final Chat chat = CURRENT.isBound() ? CURRENT.get() : null;
  private final Invocation.Builder request;
  final URI uri;
  private Runnable cancel;

  public static WebTarget prepare(WebTarget target) {
    if (!target.getConfiguration().isRegistered(HttpCancellationFeature.class)) {
      target.register(HttpCancellationFeature.class);
    }
    return target;
  }

  public static HttpAttempt open(WebTarget target, String url) {
    return new HttpAttempt(target, URI.create(url));
  }

  private HttpAttempt(WebTarget target, URI uri) {
    if (chat != null) {
      chat.check();
    }
    this.uri = uri;
    request = target.request().property(PROPERTY, this);
    copyTimeout(target, "jersey.config.client.connectTimeout");
    copyTimeout(target, "jersey.config.client.readTimeout");
  }

  // Jersey expects integer milliseconds on the invocation. Both SDK adapters supply longs.
  private void copyTimeout(WebTarget target, String name) {
    if (target.getConfiguration().getProperty(name) instanceof Number timeout) {
      request.property(name, Math.toIntExact(timeout.longValue()));
    }
  }

  public Invocation.Builder request() {
    return request;
  }

  void attach(Runnable cancel) {
    if (chat != null) {
      synchronized (ACTIVE) {
        chat.check();
        this.cancel = cancel;
        chat.requests.add(this);
      }
    }
  }

  @Override
  public void close() {
    if (chat != null) {
      synchronized (ACTIVE) {
        chat.requests.remove(this);
        cancel = null;
      }
    }
  }

  /** Azure checks nested causes separately, including otherwise retryable socket errors. */
  public static boolean retryAllowed(Throwable failure) {
    return (!CURRENT.isBound() || CURRENT.get().stopReason == null)
        && ExceptionUtils.throwableOfType(failure, CircuitBreakerOpenException.class) == null;
  }

  public static RuntimeException failure(RuntimeException failure) {
    if (CURRENT.isBound()) {
      CURRENT.get().check();
    }
    var stop = ExceptionUtils.throwableOfType(failure, CircuitBreakerOpenException.class);
    return stop == null ? failure : stop;
  }
}
