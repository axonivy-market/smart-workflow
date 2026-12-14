package com.axonivy.utils.smart.workflow.client;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeoutException;

import javax.net.ServerSocketFactory;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import com.axonivy.utils.ai.ApplicationScopeData;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerSignal;
import com.axonivy.utils.smart.workflow.model.ChatModelFactory.AiConf;
import com.axonivy.utils.smart.workflow.model.azureopenai.internal.AzureOpenAiConf;
import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiServiceConnector.OpenAiConf;

import ch.ivyteam.ivy.bpm.engine.client.BpmClient;
import ch.ivyteam.ivy.bpm.engine.client.element.BpmProcess;
import ch.ivyteam.ivy.bpm.exec.client.IvyProcessTest;
import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.environment.Ivy;
import ch.ivyteam.ivy.security.exec.Sudo;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
@IvyProcessTest
class TestInFlightCircuitBreaker {
  private static final String VARIABLE = "AI.CircuitBreaker.Enabled";
  private static LoopbackTls tls;

  @BeforeAll
  static void certificate(@TempDir Path directory) throws Exception {
    tls = LoopbackTls.create(directory);
  }

  @Test
  void coreHeaders(BpmClient client, AppFixture fixture) throws Exception {
    exercise(client, fixture, "OpenAI", false);
  }

  @Test
  void coreBody(BpmClient client, AppFixture fixture) throws Exception {
    exercise(client, fixture, "OpenAI", true);
  }

  @Test
  void azureHeaders(BpmClient client, AppFixture fixture) throws Exception {
    exercise(client, fixture, "AzureOpenAI", false);
  }

  @Test
  void azureBody(BpmClient client, AppFixture fixture) throws Exception {
    exercise(client, fixture, "AzureOpenAI", true);
  }

  @Test
  void cockpitDirectVariableEditCancelsInFlightRunsAndIdleResetAdmitsFreshWork(BpmClient client, AppFixture fixture)
      throws Exception {
    String previous = Ivy.var().get(VARIABLE);
    try (var provider = new StalledProvider(false, ServerSocketFactory.getDefault(), 2)) {
      fixture.var(AiConf.DEFAULT_PROVIDER, "OpenAI");
      fixture.var(OpenAiConf.BASE_URL, provider.url());
      fixture.var(OpenAiConf.API_KEY, "local");
      Ivy.var().set(VARIABLE, "false");
      try (var first = new Call(client, "invoke"); var second = new Call(client, "invoke")) {
        assertThat(provider.stalled.await(10, SECONDS)).isTrue();
        long start = System.nanoTime();
        // Direct variable edit simulates Engine Cockpit bypassing CircuitBreakerSignal.stopAll().
        Ivy.var().set(VARIABLE, "true");
        assertThat(provider.aborted.await(3, SECONDS)).isTrue();
        assertStopped(first.finish());
        assertStopped(second.finish());
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        System.out.printf("Cockpit edit cancelled 2 stalled runs in %d ms%n", elapsedMs);
        assertThat(elapsedMs).isLessThan(3000);
        // Zero new sends while open.
        assertStopped(invoke(client, "invoke"));
        assertThat(provider.requests.get()).isEqualTo(2);
      } finally {
        provider.release();
      }
      // Reset through Cockpit after all runs exited; next call succeeds.
      Ivy.var().set(VARIABLE, "false");
      assertThat(invoke(client, "invoke").getInvoiceContent()).isEqualTo("fresh");
      assertThat(provider.requests.get()).isEqualTo(3);
    } finally {
      Ivy.var().set(VARIABLE, previous);
    }
  }

  private static ApplicationScopeData invoke(BpmClient client, String name) {
    return client.start().process(BpmProcess.name("InFlight").elementName(name)).execute().data().last();
  }

  private static void assertStopped(ApplicationScopeData data) {
    assertThat(data.getError()).isNotNull();
    assertThat(data.getError().getErrorCode()).isEqualTo("smartworkflow:stop");
    assertThat(data.getInvoiceContent()).isEqualTo("original");
    assertThat(data.getAnalysisResult()).isEqualTo("fallback");
  }

  private static final class Call implements AutoCloseable {
    private final FutureTask<ApplicationScopeData> result;
    private final Thread worker;

    Call(BpmClient client, String name) {
      var request = client.start().process(BpmProcess.name("InFlight").elementName(name)).as().session(Ivy.session());
      result = new FutureTask<>(() -> Sudo.get(() -> request.execute().data().last()));
      worker = Thread.ofPlatform().start(result);
    }

    ApplicationScopeData finish() throws Exception {
      return result.get(3, SECONDS);
    }

    @Override
    public void close() throws InterruptedException {
      worker.join(5000);
      assertThat(worker.isAlive()).isFalse();
    }
  }

  private static void exercise(BpmClient client, AppFixture fixture, String sdk, boolean partial) throws Exception {
    String previous = Ivy.var().get(VARIABLE);
    try (var provider = new StalledProvider(partial, tls.sockets())) {
      tls.configure(fixture, provider.url());
      fixture.var(AiConf.DEFAULT_PROVIDER, sdk);
      fixture.var(OpenAiConf.BASE_URL, provider.url());
      fixture.var(OpenAiConf.API_KEY, "local");
      fixture.var(AzureOpenAiConf.ENDPOINT, provider.url());
      fixture.var(AzureOpenAiConf.DEFAULT_DEPLOYMENT, "");
      CircuitBreakerSignal.resumeAll();
      var request = client.start().process(BpmProcess.name("InFlight").elementName("invoke")).as().session(Ivy.session());
      var finished = new CompletableFuture<Long>();
      var task = new FutureTask<>(() -> {
        ApplicationScopeData result = Sudo.get(() -> request.execute().data().last());
        finished.complete(System.nanoTime());
        return result;
      });
      var worker = new Thread(task);
      worker.start();
      try {
        long setup = System.nanoTime() + SECONDS.toNanos(15);
        while (!provider.ready.isDone() && !task.isDone() && System.nanoTime() < setup) {
          Thread.sleep(10);
        }
        if (task.isDone()) {
          task.get();
        }
        provider.ready.get(1, SECONDS);
        if (partial) {
          awaitBody(sdk);
        }
        long start = System.nanoTime();
        client.start().process(BpmProcess.name("ApplicationScope").elementName("stopApplicationAgents")).execute();
        assertThat(Ivy.var().get(VARIABLE)).isEqualTo("true");
        long detected = System.nanoTime();
        try {
          CompletableFuture.allOf(finished, provider.disconnected).get(
              start + SECONDS.toNanos(3) - detected, java.util.concurrent.TimeUnit.NANOSECONDS);
        } catch (TimeoutException expectedOnBaseline) {
          // Check both observations independently below.
        }
        long deadline = start + SECONDS.toNanos(3);
        System.out.printf("%s partial=%s command=%d observed=%d disconnect=%s completion=%s%n",
            sdk, partial, start, detected, provider.disconnected.getNow(null), finished.getNow(null));
        assertAll(
            () -> assertThat(provider.disconnected.getNow(null)).as("disconnect").isNotNull().isLessThanOrEqualTo(deadline),
            () -> {
              assertThat(finished.getNow(null)).as("fallback").isNotNull().isLessThanOrEqualTo(deadline);
              assertStopped(task.get(1, SECONDS));
            },
            () -> assertThat(provider.requests.get()).isOne());
        CircuitBreakerSignal.resumeAll();
        assertThat(invoke(client, "invoke").getInvoiceContent()).isEqualTo("fresh");
        assertThat(provider.requests.get()).isEqualTo(2);
      } finally {
        provider.release();
        worker.join(10000);
        assertThat(worker.isAlive()).isFalse();
      }
    } finally {
      Ivy.var().set(VARIABLE, previous);
      assertThat(Ivy.var().get(VARIABLE)).isEqualTo(previous);
    }
  }

  private static void awaitBody(String sdk) throws Exception {
    // Ivy delegates the agent to its background pool. Match the SDK and the entity
    // stream on the same stack so a blocked BPM caller cannot satisfy this check.
    String client = sdk.equals("OpenAI") ? "SmartHttpClient" : "SmartAzureHttpClient";
    long deadline = System.nanoTime() + SECONDS.toNanos(5);
    String last = "No client stack";
    do {
      for (var trace : Thread.getAllStackTraces().values()) {
        var stack = Arrays.asList(trace);
        if (stack.stream().anyMatch(frame -> frame.getClassName().endsWith("." + client))) {
          if (stack.stream().anyMatch(frame -> frame.getClassName().endsWith("ContentLengthInputStream"))) {
            return;
          }
          last = stack.toString();
        }
      }
      Thread.sleep(10);
    } while (System.nanoTime() < deadline);
    throw new AssertionError(last);
  }
}
