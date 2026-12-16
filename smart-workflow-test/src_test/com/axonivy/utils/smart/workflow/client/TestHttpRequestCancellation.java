package com.axonivy.utils.smart.workflow.client;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.SocketTimeoutException;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ServerSocketFactory;

import org.junit.jupiter.api.Test;

import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerSignal;

import ch.ivyteam.ivy.application.app.Application;
import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.environment.Ivy;
import ch.ivyteam.ivy.environment.IvyTest;
import dev.langchain4j.http.client.HttpMethod;
import dev.langchain4j.http.client.HttpRequest;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.client.ClientBuilder;
import jakarta.ws.rs.client.ClientRequestFilter;
import jakarta.ws.rs.client.WebTarget;

@IvyTest
class TestHttpRequestCancellation {
  @Test
  void stopIsScopedAndResumeCannotReviveAnOldChat() {
    var client = target();
    var cancelled = new AtomicInteger();
    HttpAttempt.chat(2, () -> {
      try (var other = HttpAttempt.open(client, "http://localhost")) {
        other.attach(cancelled::incrementAndGet);
        assertThatThrownBy(() -> HttpAttempt.chat(1, () -> {
          try (var first = HttpAttempt.open(client, "http://localhost");
              var second = HttpAttempt.open(client, "http://localhost")) {
            first.attach(cancelled::incrementAndGet);
            second.attach(cancelled::incrementAndGet);
            HttpAttempt.setBreaker(1, "stop", () -> {});
            HttpAttempt.setBreaker(1, "stop", () -> {});
            HttpAttempt.setBreaker(1, null, () -> {});
            assertThat(cancelled).hasValue(2);
            assertThatThrownBy(() -> first.attach(() -> {})).isInstanceOf(CircuitBreakerOpenException.class);
            return "discard";
          }
        })).isInstanceOf(CircuitBreakerOpenException.class);
      }
      return "unaffected";
    });
    HttpAttempt.setBreaker(2, "stop", () -> {});
    assertThat(cancelled).hasValue(2);
  }

  @Test
  void failedWriteLeavesTheRequestRunning() {
    HttpAttempt.chat(1, () -> {
      try (var pending = HttpAttempt.open(target(), "http://localhost")) {
        pending.attach(() -> { throw new AssertionError(); });
        var failure = new IllegalStateException("write failed");
        assertThatThrownBy(() -> HttpAttempt.setBreaker(1, "stop", () -> { throw failure; })).isSameAs(failure);
        return "ok";
      }
    });
  }

  @Test
  void stopAllLeavesUnrelatedRequestOnTheSameClientRunning(AppFixture fixture) throws Exception {
    fixture.var("AI.CircuitBreaker.Enabled", "false");
    var application = Application.current().id();
    var client = new SmartHttpClient(target());
    try (var workers = Executors.newFixedThreadPool(3);
        var agents = new StalledProvider(false, ServerSocketFactory.getDefault(), 2);
        var other = new StalledProvider(false)) {
      var first = workers.submit(() -> HttpAttempt.chat(application, () -> send(client, agents)));
      var second = workers.submit(() -> HttpAttempt.chat(application, () -> send(client, agents)));
      var unrelated = workers.submit(() -> send(client, other));
      try {
        assertThat(agents.stalled.await(5, SECONDS)).isTrue();
        other.ready.get(5, SECONDS);
        assertThat(agents.authenticated).isTrue();
        CircuitBreakerSignal.stopAll();
        assertThat(agents.aborted.await(3, SECONDS)).isTrue();
        assertThatThrownBy(() -> first.get(3, SECONDS)).hasCauseInstanceOf(CircuitBreakerOpenException.class);
        assertThatThrownBy(() -> second.get(3, SECONDS)).hasCauseInstanceOf(CircuitBreakerOpenException.class);
        assertThat(unrelated.isDone()).isFalse();
        other.release();
        assertThat(unrelated.get(3, SECONDS)).contains("fresh");
      } finally {
        CircuitBreakerSignal.resumeAll();
      }
    }
  }

  private static String send(SmartHttpClient client, StalledProvider provider) {
    return client.execute(HttpRequest.builder().url(provider.url()).method(HttpMethod.POST).body("{}").build()).body();
  }

  @Test
  void callerSuppliedTargetRoutesAndHonorsReadTimeout() throws Exception {
    try (var jersey = ClientBuilder.newClient(); var server = new StalledProvider(false)) {
      var target = jersey.target(server.url() + "/unused").property("jersey.config.client.readTimeout", 400L);
      var client = new SmartHttpClient(target);
      var call = new FutureTask<>(() -> client.execute(HttpRequest.builder()
          .url(server.url() + "/timeout").method(HttpMethod.POST).body("{}").build()));
      var worker = Thread.ofPlatform().start(call);
      try {
        server.ready.get(5, SECONDS);
        assertThat(server.requestLine).startsWith("POST /timeout ");
        worker.join(3000);
        assertThat(call.state()).isEqualTo(java.util.concurrent.Future.State.FAILED);
        assertThat(call.exceptionNow()).hasRootCauseInstanceOf(SocketTimeoutException.class);
      } finally {
        server.release();
        worker.join(5000);
        assertThat(worker.isAlive()).isFalse();
      }
    }
  }

  private static WebTarget target() {
    var target = Ivy.rest().client("langChain");
    assertThat(target.getConfiguration().isRegistered(HttpCancellationFeature.class)).isTrue();
    assertThat(target.getConfiguration().getProperty("SensitiveData")).isEqualTo("true");
    ClientRequestFilter auth = context -> context.getHeaders().putSingle("Authorization", "Bearer fixture");
    return target.register(auth, Priorities.AUTHENTICATION)
        .property("jersey.client.pool.maxConnections", 3)
        .property("jersey.config.client.connectTimeout", 5000L)
        .property("jersey.config.client.readTimeout", 30000L);
  }
}
