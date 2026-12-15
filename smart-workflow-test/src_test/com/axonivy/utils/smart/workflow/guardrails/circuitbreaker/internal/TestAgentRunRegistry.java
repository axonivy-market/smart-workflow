package com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.internal;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;

class TestAgentRunRegistry {
  private final ArrayList<RuntimeException> failures = new ArrayList<>();
  private final AgentRunRegistry registry = new AgentRunRegistry(failures::add);

  @AfterEach
  void scopeRestored() {
    assertThat(AgentRunRegistry.currentOrNull()).isNull();
  }

  private void breaker(boolean open) {
    registry.setBreaker(1, open, () -> {});
  }

  @Test
  void stopIsApplicationScopedAndResumeDoesNotReviveAnOldChat() {
    registry.chat(2, () -> {
      var parent = AgentRunRegistry.currentOrNull();
      assertThatThrownBy(() -> registry.chat(1, () -> {
        var old = AgentRunRegistry.currentOrNull();
        breaker(true);
        breaker(false);
        assertThatThrownBy(() -> old.attach(() -> {})).isInstanceOf(CircuitBreakerOpenException.class);
        assertThat(registry.chat(1, () -> "fresh")).isEqualTo("fresh");
        return "discard this result";
      })).isInstanceOf(CircuitBreakerOpenException.class);
      assertThat(AgentRunRegistry.currentOrNull()).isSameAs(parent);
      return "unaffected";
    });
  }

  @Test
  void failedWriteLeavesActiveRequestAlone() {
    var failure = new IllegalStateException("write failed");
    registry.chat(1, () -> {
      AgentRunRegistry.currentOrNull().attach(() -> { throw new AssertionError(); });
      assertThatThrownBy(() -> registry.setBreaker(1, true, () -> { throw failure; })).isSameAs(failure);
      return "ok";
    });
  }

  @Test
  void completedAndFailedChatsAreRemovedBeforeTheNextStop() {
    var cancelled = new AtomicInteger();
    registry.chat(1, () -> AgentRunRegistry.currentOrNull().attach(cancelled::incrementAndGet));
    var failure = new IllegalArgumentException("ordinary failure");
    assertThatThrownBy(() -> registry.chat(1, () -> {
      AgentRunRegistry.currentOrNull().attach(cancelled::incrementAndGet);
      throw failure;
    })).isSameAs(failure);
    breaker(true);
    assertThat(cancelled).hasValue(0);
  }

  @Test
  void cancellationIsIndependentIdempotentAndDetachedByAttempt() {
    var failure = new IllegalStateException("delivery failed");
    var delivered = new AtomicInteger();
    assertThatThrownBy(() -> registry.chat(1, () -> {
      var run = AgentRunRegistry.currentOrNull();
      run.attach(() -> { throw failure; });
      Runnable cancel = delivered::incrementAndGet;
      var detach = run.attach(cancel);
      detach.run();
      run.attach(cancel);
      detach.run();
      breaker(true);
      breaker(true);
      return null;
    })).isInstanceOf(CircuitBreakerOpenException.class);
    assertThat(delivered).hasValue(1);
    assertThat(failures).containsExactly(failure);
  }

  @Test
  void resumeAndNewRegistrationDoNotWaitForTransport() {
    var delivering = new CompletableFuture<Void>();
    var release = new CompletableFuture<Void>();
    assertThatThrownBy(() -> registry.chat(1, () -> {
      AgentRunRegistry.currentOrNull().attach(() -> {
        delivering.complete(null);
        release.orTimeout(5, SECONDS).join();
      });
      var command = CompletableFuture.runAsync(() -> breaker(true));
      try {
        delivering.orTimeout(5, SECONDS).join();
        breaker(false);
        assertThat(registry.chat(1, () -> "fresh")).isEqualTo("fresh");
      } finally {
        release.complete(null);
      }
      command.orTimeout(5, SECONDS).join();
      return null;
    })).isInstanceOf(CircuitBreakerOpenException.class);
    assertThat(failures).isEmpty();
    assertThat(delivering).isCompleted();
  }
}
