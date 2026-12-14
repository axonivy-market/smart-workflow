package com.axonivy.utils.smart.workflow.client;

import java.net.URI;

import org.apache.commons.lang3.exception.ExceptionUtils;

import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.internal.AgentRunRegistry;

import jakarta.ws.rs.client.Invocation;
import jakarta.ws.rs.client.WebTarget;

/** One synchronous exchange, including reading and closing its response. */
public final class HttpAttempt implements AutoCloseable {
  static final String PROPERTY = HttpAttempt.class.getName();
  static final ScopedValue<Registration> REGISTRATION = ScopedValue.newInstance();

  @FunctionalInterface
  interface Registration {
    /** Returns the operation that detaches this attempt alone. */
    Runnable attach(Runnable cancel);
  }

  private final Registration registration;

  private final Invocation.Builder request;
  final URI uri;
  private Runnable detach;

  /** Support callers supplying their own target through either public client constructor. */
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
    var run = AgentRunRegistry.currentOrNull();
    if (run != null) {
      run.check();
      registration = run::attach;
    } else {
      registration = REGISTRATION.isBound() ? REGISTRATION.get() : null;
    }
    this.uri = uri;
    this.request = target.request().property(PROPERTY, this);
    copyTimeout(target, "jersey.config.client.connectTimeout");
    copyTimeout(target, "jersey.config.client.readTimeout");
  }

  private void copyTimeout(WebTarget target, String name) {
    if (target.getConfiguration().getProperty(name) instanceof Number timeout) {
      request.property(name, Math.toIntExact(timeout.longValue()));
    }
  }

  /** Azure checks each nested cause separately. Keep vetoing after a stop, even across resume. */
  public static boolean retryAllowed(Throwable failure) {
    var run = AgentRunRegistry.currentOrNull();
    return (run == null || !run.cancelled())
        && ExceptionUtils.throwableOfType(failure, CircuitBreakerOpenException.class) == null;
  }

  /** Surface cancellation directly to the SDK before it classifies a socket error. */
  public static RuntimeException failure(RuntimeException failure) {
    var run = AgentRunRegistry.currentOrNull();
    if (run != null) {
      run.check();
    }
    var stop = ExceptionUtils.throwableOfType(failure, CircuitBreakerOpenException.class);
    return stop == null ? failure : stop;
  }

  public Invocation.Builder request() {
    return request;
  }

  void attach(Runnable cancel) {
    if (registration != null) {
      detach = registration.attach(cancel);
    }
  }

  @Override
  public void close() {
    if (detach != null) {
      var cleanup = detach;
      detach = null;
      cleanup.run();
    }
  }
}
