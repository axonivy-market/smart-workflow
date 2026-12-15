package com.axonivy.utils.smart.workflow.client;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.SocketTimeoutException;
import java.net.URI;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerSignal;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.internal.AgentRunRegistry;
import com.axonivy.utils.smart.workflow.model.azureopenai.internal.client.SmartAzureHttpClient;
import com.azure.core.http.HttpHeaderName;
import com.azure.core.util.Context;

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
  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void core(boolean partial) throws Exception {
    var target = target();
    var client = new SmartHttpClient(target);
    exercise(target, partial, url -> client.execute(HttpRequest.builder()
        .url(url).method(HttpMethod.POST).body("{}").build()).body());
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void azure(boolean partial) throws Exception {
    var target = target();
    var client = new SmartAzureHttpClient(target);
    exercise(target, partial, url -> {
      var request = new com.azure.core.http.HttpRequest(com.azure.core.http.HttpMethod.POST, URI.create(url).toURL())
          .setHeader(HttpHeaderName.CONTENT_TYPE, "application/json").setBody("{}");
      try (var response = client.sendSync(request, Context.NONE)) {
        return response.getBodyAsString().block();
      }
    });
  }

  @Test
  void stopAllLeavesUnrelatedRequestOnTheSameClientRunning(AppFixture fixture) throws Exception {
    fixture.var("AI.CircuitBreaker.Enabled", "false");
    var application = Application.current().id();
    var client = new SmartHttpClient(target());
    try (var agent = new StalledProvider(false); var other = new StalledProvider(false)) {
      var tracked = new FutureTask<>(() -> AgentRunRegistry.local().chat(application,
          () -> client.execute(HttpRequest.builder().url(agent.url()).method(HttpMethod.POST).body("{}").build())));
      var unrelated = new FutureTask<>(() ->
          client.execute(HttpRequest.builder().url(other.url()).method(HttpMethod.POST).body("{}").build()));
      var first = Thread.ofPlatform().start(tracked);
      var second = Thread.ofPlatform().start(unrelated);
      try {
        agent.ready.get(5, SECONDS);
        other.ready.get(5, SECONDS);
        CircuitBreakerSignal.stopAll();
        agent.disconnected.get(3, SECONDS);
        first.join(3000);
        assertThat(tracked.exceptionNow()).isInstanceOf(CircuitBreakerOpenException.class);
        assertThat(unrelated.isDone()).isFalse();
        other.release();
        assertThat(unrelated.get(3, SECONDS).body()).contains("fresh");
      } finally {
        agent.release();
        other.release();
        CircuitBreakerSignal.resumeAll();
        first.join(5000);
        second.join(5000);
      }
    }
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
        .property("jersey.client.pool.maxConnections", 2)
        .property("jersey.config.client.connectTimeout", 5000L)
        .property("jersey.config.client.readTimeout", 30000L);
  }

  @FunctionalInterface
  private interface Send {
    String invoke(String url) throws Exception;
  }

  private static void exercise(WebTarget target, boolean partial, Send send) throws Exception {
    Runnable stale = () -> {};
    for (int i = 0; i < 3; i++) {
      try (var server = new StalledProvider(partial)) {
        var live = new AtomicReference<Runnable>();
        var attached = new CompletableFuture<Long>();
        HttpAttempt.Registration register = cancel -> {
          assertThat(live.compareAndSet(null, cancel)).isTrue();
          attached.complete(System.nanoTime());
          return () -> assertThat(live.compareAndSet(cancel, null)).isTrue();
        };
        var call = new FutureTask<>(() -> ScopedValue.where(HttpAttempt.REGISTRATION, register)
            .call(() -> send.invoke(server.url() + "/stall")));
        var worker = Thread.ofPlatform().start(call);
        try {
          server.ready.get(5, SECONDS);
          assertThat(server.authenticated).isTrue();
          assertThat(attached.getNow(null)).as("attached before connect").isNotNull().isLessThan(server.accepted);
          if (partial) {
            awaitEntityRead(worker);
          }
          var pool = new Pool(target);
          assertThat(pool.stat("maxConnections")).isEqualTo(2);
          assertThat(pool.stat("usedConnections")).isOne();
          stale.run();
          assertThat(server.disconnected.isDone()).isFalse();
          assertThat(call.isDone()).isFalse();
          stale = live.get();
          assertThat(stale).isNotNull();
          long start = System.nanoTime();
          stale.run();
          long abort = server.disconnected.get(3, SECONDS) - start;
          assertThat(abort).isBetween(0L, SECONDS.toNanos(3));
          worker.join(3000);
          assertThat(worker.isAlive()).isFalse();
          assertThat(call.state()).isEqualTo(java.util.concurrent.Future.State.FAILED);
          assertThat(live.get()).isNull();
          assertThat(pool.stat("usedConnections")).isZero();
          assertThat(send.invoke(server.url() + "/fresh")).contains("fresh");
          assertThat(server.requestLine).startsWith("POST /fresh ");
          assertThat(server.requests.get()).isEqualTo(2);
          assertThat(pool.stat("usedConnections")).isZero();
          System.out.printf("partial=%s abort=%d us leased=0%n", partial, abort / 1000);
        } finally {
          server.release();
          worker.join(5000);
          assertThat(worker.isAlive()).isFalse();
        }
      }
    }
  }

  private static void awaitEntityRead(Thread worker) throws Exception {
    long deadline = System.nanoTime() + SECONDS.toNanos(3);
    while (System.nanoTime() < deadline) {
      if (Arrays.stream(worker.getStackTrace())
          .anyMatch(frame -> frame.getClassName().endsWith("ContentLengthInputStream"))) {
        return;
      }
      Thread.sleep(10);
    }
    throw new AssertionError(Arrays.toString(worker.getStackTrace()));
  }

  // The Ivy test engine supplies these diagnostic classes only at runtime.
  private static final class Pool {
    private final Object pool;

    Pool(WebTarget target) throws Exception {
      var config = target.getConfiguration();
      var connector = config.getClass().getMethod("getConnector").invoke(config);
      assertThat(connector.getClass().getSimpleName()).isEqualTo("SpanConnector");
      var wrapper = Class.forName("ch.ivyteam.ivy.jersey.client.impl.ConnectorWrapper");
      var original = wrapper.getMethod("wrapped").invoke(connector);
      assertThat(original.getClass().getName()).isEqualTo("org.glassfish.jersey.apache5.connector.Apache5Connector");
      var converter = Class.forName("ch.ivyteam.ivy.jersey.client.pool.ConnectorToPoolConverter");
      var instance = converter.getConstructor(Class.forName("org.glassfish.jersey.client.spi.Connector"))
          .newInstance(connector);
      pool = converter.getMethod("toConnectionPool").invoke(instance);
    }

    int stat(String method) throws Exception {
      return (int) Class.forName("ch.ivyteam.ivy.jersey.client.pool.ConnectionPool").getMethod(method).invoke(pool);
    }
  }
}
