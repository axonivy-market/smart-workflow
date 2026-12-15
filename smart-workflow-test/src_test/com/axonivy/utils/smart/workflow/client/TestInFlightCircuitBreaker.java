package com.axonivy.utils.smart.workflow.client;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.FutureTask;

import javax.net.ServerSocketFactory;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.axonivy.utils.ai.ApplicationScopeData;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerSignal;
import com.axonivy.utils.smart.workflow.model.ChatModelFactory.AiConf;
import com.axonivy.utils.smart.workflow.model.azureopenai.internal.AzureOpenAiConf;
import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiServiceConnector.OpenAiConf;

import ch.ivyteam.ivy.bpm.engine.client.BpmClient;
import ch.ivyteam.ivy.bpm.engine.client.ExecutionResult;
import ch.ivyteam.ivy.bpm.engine.client.element.BpmElement;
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
  void stopAllCancelsConcurrentCallsAndResumeAdmitsFreshWork(BpmClient client, AppFixture fixture)
      throws Exception {
    String previous = Ivy.var().get(VARIABLE);
    try (var provider = new StalledProvider(false, ServerSocketFactory.getDefault(), 2)) {
      fixture.var(AiConf.DEFAULT_PROVIDER, "OpenAI");
      fixture.var(OpenAiConf.BASE_URL, provider.url());
      fixture.var(OpenAiConf.API_KEY, "local");
      Ivy.var().set(VARIABLE, "false");
      try (var first = new Call(client); var second = new Call(client)) {
        assertThat(provider.stalled.await(10, SECONDS)).isTrue();
        long start = System.nanoTime();
        CircuitBreakerSignal.stopAll();
        assertThat(provider.aborted.await(3, SECONDS)).isTrue();
        first.assertStoppedAtEnd();
        second.assertStoppedAtEnd();
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        System.out.printf("stopAll cancelled 2 stalled runs in %d ms%n", elapsedMs);
        assertThat(elapsedMs).isLessThan(3000);
        // Zero new sends while open.
        assertStopped(invoke(client));
        assertThat(provider.requests.get()).isEqualTo(2);
      } finally {
        provider.release();
      }
      CircuitBreakerSignal.resumeAll();
      assertThat(invoke(client).getInvoiceContent()).isEqualTo("fresh");
      assertThat(provider.requests.get()).isEqualTo(3);
    } finally {
      Ivy.var().set(VARIABLE, previous);
    }
  }

  private static ApplicationScopeData invoke(BpmClient client) {
    return client.start().process(BpmProcess.name("InFlight").elementName("invoke")).execute().data().last();
  }

  private static void assertStopped(ApplicationScopeData data) {
    assertThat(data.getError()).isNotNull();
    assertThat(data.getError().getErrorCode()).isEqualTo("smartworkflow:stop");
    assertThat(data.getInvoiceContent()).isEqualTo("original");
    assertThat(data.getAnalysisResult()).isEqualTo("fallback");
  }

  private static final class Call implements AutoCloseable {
    private final FutureTask<ExecutionResult> result;
    private final Thread worker;

    Call(BpmClient client) {
      var request = client.start().process(BpmProcess.name("InFlight").elementName("invoke")).as().session(Ivy.session());
      result = new FutureTask<>(() -> Sudo.get(request::execute));
      worker = Thread.ofPlatform().start(result);
    }

    void assertStoppedAtEnd() throws Exception {
      // Ivy records events from concurrent executions too. Only TaskEnd holds the final output.
      var execution = result.get(3, SECONDS);
      assertThat(execution.bpmError()).isNull();
      var end = BpmElement.pid("19FE952C1AF648BA-f21");
      assertThat(execution.data().<ApplicationScopeData>onElement(end))
          .isNotEmpty().allSatisfy(TestInFlightCircuitBreaker::assertStopped);
    }

    @Override
    public void close() throws InterruptedException {
      worker.join(5000);
      assertThat(worker.isAlive()).isFalse();
    }
  }

  @ParameterizedTest
  @CsvSource({"OpenAI,false", "OpenAI,true", "AzureOpenAI,false", "AzureOpenAI,true"})
  void stopDuringHeadersOrBody(String sdk, boolean partial, BpmClient client, AppFixture fixture) throws Exception {
    String previous = Ivy.var().get(VARIABLE);
    try (var provider = new StalledProvider(partial, tls.sockets())) {
      tls.configure(fixture, provider.url());
      fixture.var(AiConf.DEFAULT_PROVIDER, sdk);
      fixture.var(OpenAiConf.BASE_URL, provider.url());
      fixture.var(OpenAiConf.API_KEY, "local");
      fixture.var(AzureOpenAiConf.ENDPOINT, provider.url());
      fixture.var(AzureOpenAiConf.DEFAULT_DEPLOYMENT, "");
      CircuitBreakerSignal.resumeAll();
      try (var call = new Call(client)) {
        provider.ready.get(15, SECONDS);
        if (partial) {
          awaitBody(sdk);
        }
        long start = System.nanoTime();
        client.start().process(BpmProcess.name("ApplicationScope").elementName("stopApplicationAgents")).execute();
        assertThat(Ivy.var().get(VARIABLE)).isEqualTo("true");
        provider.disconnected.get(3, SECONDS);
        call.assertStoppedAtEnd();
        assertThat(System.nanoTime() - start).as("disconnect and fallback").isLessThan(SECONDS.toNanos(3));
        assertThat(provider.requests.get()).isOne();
        CircuitBreakerSignal.resumeAll();
        assertThat(invoke(client).getInvoiceContent()).isEqualTo("fresh");
        assertThat(provider.requests.get()).isEqualTo(2);
      } finally {
        provider.release();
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
