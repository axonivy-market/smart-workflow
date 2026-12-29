package com.axonivy.utils.smart.workflow.execution.internal;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.axonivy.utils.smart.workflow.execution.internal.AgentExecution.State;
import com.axonivy.utils.smart.workflow.execution.internal.AgentExecution.StopCause;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;

class TestAgentExecutionRegistry {

  @Test
  void isolatesApplicationsAndIndividualStops() {
    var registry = new AgentExecutionRegistry();
    var runA = AgentExecution.forApplication(1L, "Agent A");
    var runB = AgentExecution.forApplication(1L, "Agent B");
    var runForeign = AgentExecution.forApplication(2L, "Foreign Agent");

    assertThat(runA.runId()).isNotEqualTo(runB.runId()).isNotEqualTo(runForeign.runId());

    registry.register(runA);
    registry.register(runB);
    registry.register(runForeign);

    var app1List = registry.list(1L);
    assertThat(app1List).extracting(AgentExecution.Snapshot::runId)
        .containsExactlyInAnyOrder(runA.runId(), runB.runId());
    assertThat(registry.list(2L)).extracting(AgentExecution.Snapshot::runId)
        .containsExactly(runForeign.runId());
    assertThatThrownBy(() -> app1List.add(runForeign.snapshot()))
        .isInstanceOf(UnsupportedOperationException.class);

    var cancelled = new ArrayList<String>();
    runA.attach(() -> cancelled.add("A"));
    runB.attach(() -> cancelled.add("B"));
    runForeign.attach(() -> cancelled.add("foreign"));

    assertThat(registry.stop(2L, runA.runId())).isFalse();
    assertThat(registry.stop(1L, runForeign.runId())).isFalse();
    assertThat(registry.stop(1L, UUID.randomUUID())).isFalse();
    assertThat(cancelled).isEmpty();

    assertThat(registry.stop(1L, runA.runId())).isTrue();
    assertThat(registry.stop(1L, runA.runId())).isFalse();
    assertThat(cancelled).containsExactly("A");
    assertThat(runB.state()).isEqualTo(State.RUNNING);
    registry.stopAll(1L, "breaker open");
    assertThat(cancelled).containsExactly("A", "B");
    assertThat(runForeign.state()).isEqualTo(State.RUNNING);
    assertThat(runA.snapshot().stopCause()).contains(StopCause.individual(runA.runId()));
    assertThat(runB.snapshot().stopCause()).contains(StopCause.circuitBreaker("breaker open"));

    registry.unregister(runA);
    assertThat(registry.stop(1L, runA.runId())).isFalse();
    runB.close();
    assertThat(runB.stop(StopCause.ivyAbort(runB.runId()))).isFalse();
  }

  @Test
  void stopAndMappingAreMutuallyExclusive() {
    var registry = new AgentExecutionRegistry();
    var stopped = AgentExecution.forApplication(1L, "Stopped");
    var mapping = AgentExecution.forApplication(1L, "Mapping");
    registry.register(stopped);
    registry.register(mapping);
    var before = mapping.snapshot();

    assertThat(registry.stop(1L, stopped.runId())).isTrue();
    assertThatThrownBy(stopped::beginMapping).isInstanceOf(CircuitBreakerOpenException.class);

    mapping.beginMapping();
    assertThat(registry.stop(1L, mapping.runId())).isFalse();
    registry.stopAll(1L, "breaker");
    assertThat(mapping.isStopped()).isFalse();
    assertThat(before.state()).isEqualTo(State.RUNNING);
    assertThat(registry.list(1L)).extracting(AgentExecution.Snapshot::state)
        .containsExactlyInAnyOrder(State.STOPPING, State.MAPPING);
  }

  @Test
  void marksAllRunsBeforeCallbacksAndContinuesAfterCallbackFailure() {
    var registry = new AgentExecutionRegistry();
    var first = AgentExecution.forApplication(7L, "First");
    var second = AgentExecution.forApplication(7L, "Second");
    registry.register(first);
    registry.register(second);

    var cancelled = new AtomicInteger();
    for (var run : List.of(first, second)) {
      run.attach(() -> {
        assertThat(registry.list(7L)).extracting(AgentExecution.Snapshot::state)
            .containsExactly(State.STOPPING, State.STOPPING);
        throw new IllegalStateException("cancellation failed");
      });
      run.attach(cancelled::incrementAndGet);
    }
    registry.stopAll(7L, "stop all");
    assertThat(cancelled.get()).isEqualTo(2);
    assertThat(first.activeResourceCount()).isZero();
    assertThat(second.activeResourceCount()).isZero();
  }

  @Test
  void releaseRemovesOnlyMatchingHandleAndRejectsAttachAfterStopOrFinish() {
    var run = AgentExecution.forApplication(1L, "Agent");
    var invocations = new AtomicInteger();
    Runnable sharedCallback = invocations::incrementAndGet;

    var handle1 = run.attach(sharedCallback);
    var handle2 = run.attach(sharedCallback);
    assertThat(run.activeResourceCount()).isEqualTo(2);

    handle1.close();
    handle1.close();
    assertThat(run.activeResourceCount()).isOne();

    assertThat(run.stop(StopCause.individual(run.runId()))).isTrue();
    assertThat(invocations.get()).isOne();
    handle2.close();

    assertThatThrownBy(() -> run.attach(() -> {}))
        .isInstanceOf(CircuitBreakerOpenException.class)
        .hasMessageContaining(run.runId().toString());

    var finishedRun = AgentExecution.forApplication(1L, "Finished");
    var leakedCancelled = new AtomicInteger();
    finishedRun.attach(leakedCancelled::incrementAndGet);
    finishedRun.close();
    assertThat(leakedCancelled.get()).isOne();
    assertThat(finishedRun.activeResourceCount()).isZero();
    assertThatThrownBy(() -> finishedRun.attach(() -> {}))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void concurrentAttachReleaseAndStopAreMutuallySafe() throws Exception {
    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
      for (int i = 0; i < 50; i++) {
        var run = AgentExecution.forApplication(1L, "Race-" + i);
        var cancelCount = new AtomicInteger();
        var barrier = new CyclicBarrier(2);

        var attacher = executor.submit(() -> {
          barrier.await(5, SECONDS);
          try (var _ = run.attach(cancelCount::incrementAndGet)) {
            return true;
          } catch (CircuitBreakerOpenException expected) {
            return false;
          }
        });
        var stopper = executor.submit(() -> {
          barrier.await(5, SECONDS);
          return run.stop(StopCause.individual(run.runId()));
        });

        boolean attached = attacher.get(5, SECONDS);
        assertThat(stopper.get(5, SECONDS)).isTrue();
        assertThat(cancelCount.get()).isBetween(0, attached ? 1 : 0);
        assertThat(run.activeResourceCount()).isZero();
      }
    }
  }
}
