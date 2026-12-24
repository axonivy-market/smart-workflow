package com.axonivy.utils.smart.workflow.support;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;

import com.axonivy.utils.ai.mock.MockOpenAI;
import com.axonivy.utils.smart.workflow.execution.internal.AgentExecution;
import com.axonivy.utils.smart.workflow.execution.internal.AgentExecutionRegistry;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerSignal;

import ch.ivyteam.ivy.request.async.IvyAsyncExecutor;

public final class HttpClientTestSupport {

  private HttpClientTestSupport() {}

  public static void verifyConcurrentRouting(Function<String, String> first, Function<String, String> second)
      throws Exception {
    String base = MockOpenAI.echoBaseUrl();
    assertThat(first.apply(base + "/one?a=1")).isEqualTo("/one?a=1");
    assertThat(second.apply(base + "/two?b=2")).isEqualTo("/two?b=2");

    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var requests = new ArrayList<Future<?>>();
      for (int i = 0; i < 16; i++) {
        String path = "/route?index=" + i;
        var post = i % 2 == 0 ? first : second;
        requests.add(pool.submit(() -> assertThat(post.apply(base + path)).isEqualTo(path)));
      }
      for (var request : requests) {
        request.get(5, SECONDS);
      }
    }
  }

  public static void verifyOnlyLastRequestCancelled(
      AgentExecution run, boolean partialBody, Function<String, String> post) throws Exception {
    String base = MockOpenAI.echoBaseUrl();
    var registry = AgentExecutionRegistry.shared();
    try (var last = new StalledHttpServer(partialBody)) {
      var task = IvyAsyncExecutor.create().run(() -> AgentExecutionRegistry.runBound(run, () -> {
        for (int i = 0; i < 12; i++) {
          String path = "/turn/" + i;
          assertThat(post.apply(base + path)).isEqualTo(path);
          assertThat(run.activeResourceCount()).as("after turn %d", i + 1).isZero();
          assertThat(registry.list(run.applicationId())).containsExactly(run.snapshot());
        }
        post.apply(last.url());
      }));

      assertThat(last.awaitStalled(10, SECONDS)).isTrue();
      assertThat(run.activeResourceCount()).isOne();
      CircuitBreakerSignal.stopAll();
      assertThat(last.awaitAborted(3, SECONDS)).isTrue();
      assertThatThrownBy(() -> task.get(3, SECONDS)).hasRootCauseInstanceOf(CircuitBreakerOpenException.class);
      assertThat(last.requestCount()).isOne();
      assertThat(run.activeResourceCount()).isZero();
      assertThat(registry.list(run.applicationId())).isEmpty();
    } finally {
      CircuitBreakerSignal.resumeAll();
    }
  }
}
