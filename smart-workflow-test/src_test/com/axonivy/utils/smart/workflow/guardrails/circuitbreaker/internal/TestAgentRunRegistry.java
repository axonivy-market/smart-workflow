package com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.internal;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;

class TestAgentRunRegistry {
  private final ArrayList<RuntimeException> failures = new ArrayList<>();
  private final AgentRunRegistry registry = new AgentRunRegistry(failures::add);
  private final AtomicBoolean open = new AtomicBoolean();

  @AfterEach
  void cleanedUp() {
    assertThat(registry.applicationCount()).isZero();
    assertThatThrownBy(AgentRunRegistry::current).isInstanceOf(java.util.NoSuchElementException.class);
  }

  private void run(long app, Runnable work) {
    registry.newExecution().execute(app, () -> open.get() ? Optional.of("open") : Optional.empty(), work);
  }

  private void breaker(boolean value) {
    registry.setBreaker(1, value, () -> open.set(value));
  }

  private static void await(CountDownLatch latch) {
    try {
      assertThat(latch.await(5, SECONDS)).isTrue();
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw new AssertionError(ex);
    }
  }

  @Test
  void applicationScopeIsolatesRuns() throws Exception {
    var entered = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    var appOne = CompletableFuture.runAsync(() -> run(1, () -> {
      entered.countDown();
      await(release);
      assertThatThrownBy(AgentRunRegistry.current()::check).isInstanceOf(CircuitBreakerOpenException.class);
    }));
    await(entered);
    try {
      run(2, () -> {
        breaker(true);
        AgentRunRegistry.current().check();
      });
    } finally {
      release.countDown();
      appOne.get(5, SECONDS);
      breaker(false);
    }
  }

  @Test
  void publishedBeforeSignalReadAndNeverRevived() throws Exception {
    var reading = new CountDownLatch(1);
    var proceed = new CountDownLatch(1);
    var old = CompletableFuture.runAsync(() -> registry.newExecution().execute(1, () -> {
      reading.countDown();
      await(proceed);
      return Optional.empty();
    }, () -> { throw new AssertionError("Cancelled setup was entered"); }));
    try {
      await(reading);
      assertThat(registry.activeRuns(1)).isOne();
      breaker(true);
      assertThatThrownBy(() -> run(1, () -> { throw new AssertionError(); }))
          .isInstanceOf(CircuitBreakerOpenException.class).hasMessage("open");
      breaker(false);
      run(1, () -> {
        proceed.countDown();
        assertThatThrownBy(() -> old.get(5, SECONDS)).isInstanceOf(ExecutionException.class)
            .hasCauseInstanceOf(CircuitBreakerOpenException.class);
        assertThat(registry.activeRuns(1)).isOne();
        AgentRunRegistry.current().check();
      });
    } finally {
      proceed.countDown();
    }
  }

  @Test
  void lateAttachmentAndMappingLoseToStopEvenAfterImmediateResume() throws Exception {
    var beforeAttach = new CountDownLatch(1);
    var proceed = new CountDownLatch(1);
    var old = CompletableFuture.runAsync(() -> run(1, () -> {
      var run = AgentRunRegistry.current();
      beforeAttach.countDown();
      await(proceed);
      assertThatThrownBy(() -> run.attach(() -> {})).isInstanceOf(CircuitBreakerOpenException.class);
      assertThatThrownBy(run::claimCompletion).isInstanceOf(CircuitBreakerOpenException.class);
    }));
    try {
      await(beforeAttach);
      breaker(true);
      breaker(false);
      run(1, () -> AgentRunRegistry.current().claimCompletion());
    } finally {
      proceed.countDown();
      old.get(5, SECONDS);
    }
  }

  @Test
  void completionClaimExcludesRunFromStop() {
    run(1, () -> {
      var cancelled = new AtomicInteger();
      AgentRunRegistry.current().attach(cancelled::incrementAndGet);
      AgentRunRegistry.current().claimCompletion();
      breaker(true);
      assertThat(cancelled).hasValue(0);
    });
  }

  @Test
  void failedWritesDoNotChangeAdmissionOrCancel() {
    var failure = new IllegalStateException("write failed");
    run(1, () -> {
      assertThatThrownBy(() -> registry.setBreaker(1, true, () -> { throw failure; })).isSameAs(failure);
      AgentRunRegistry.current().check();
      assertThat(open).isFalse();
    });
    breaker(true);
    assertThatThrownBy(() -> registry.setBreaker(1, false, () -> { throw failure; })).isSameAs(failure);
    assertThatThrownBy(() -> run(1, () -> {})).isInstanceOf(CircuitBreakerOpenException.class);
  }

  @Test
  void cancellationIsIndependentIdempotentAndDetachedByAttempt() {
    var failure = new IllegalStateException("delivery failed");
    var delivered = new AtomicInteger();
    run(1, () -> {
      AgentRunRegistry.current().attach(() -> { throw failure; });
      run(1, () -> {
        var run = AgentRunRegistry.current();
        Runnable cancel = delivered::incrementAndGet;
        var detach = run.attach(cancel);
        detach.run();
        run.attach(cancel);
        detach.run();
        breaker(true);
        breaker(true);
        breaker(false);
        breaker(false);
        assertThat(delivered).hasValue(1);
        assertThat(failures).containsExactly(failure);
      });
    });
  }

  @Test
  void resumeAndNewRegistrationDoNotWaitForTransport() throws Exception {
    var delivering = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    run(1, () -> {
      AgentRunRegistry.current().attach(() -> {
        delivering.countDown();
        await(release);
      });
      var command = CompletableFuture.runAsync(() -> breaker(true));
      try {
        await(delivering);
        breaker(false);
        run(1, () -> AgentRunRegistry.current().check());
      } finally {
        release.countDown();
      }
      command.orTimeout(5, SECONDS).join();
    });
  }

  @Test
  void registrationDuringWriteSurvivesLastExitAndParticipatesInCutoff() throws Exception {
    var writing = new CountDownLatch(1);
    var persist = new CountDownLatch(1);
    var command = new CompletableFuture<Void>();
    try {
      run(1, () -> {
        command.completeAsync(() -> {
          registry.setBreaker(1, true, () -> {
            writing.countDown();
            await(persist);
            open.set(true);
          });
          return null;
        });
        await(writing);
      });
      assertThat(registry.applicationCount()).isOne();
      run(1, () -> {
        persist.countDown();
        command.orTimeout(5, SECONDS).join();
        assertThatThrownBy(AgentRunRegistry.current()::check).isInstanceOf(CircuitBreakerOpenException.class);
      });
    } finally {
      persist.countDown();
    }
    command.get(5, SECONDS);
  }

  @Test
  void abortCancelsOnlyItsExecutionAndRestoresParentContext() {
    var abort = registry.newExecution();
    var delivered = new AtomicInteger();
    run(1, () -> {
      var parent = AgentRunRegistry.current();
      assertThatThrownBy(() -> abort.execute(1, Optional::empty, () -> {
        var child = AgentRunRegistry.current();
        assertThat(child).isNotSameAs(parent);
        child.attach(delivered::incrementAndGet);
        abort.abort();
        abort.abort();
        child.check();
      })).isInstanceOf(CancellationException.class);
      assertThat(delivered).hasValue(1);
      assertThat(AgentRunRegistry.current()).isSameAs(parent);
      assertThat(registry.activeRuns(1)).isOne();
      parent.check();
    });
  }

  @Test
  void delayedExternalObservationCannotCancelFreshRunAfterResume() throws Exception {
    var probing = new CountDownLatch(1);
    var finishProbe = new CountDownLatch(1);
    var oldCancelled = new AtomicInteger();
    var freshCancelled = new AtomicInteger();
    var poll = new CompletableFuture<Void>();
    registry.newExecution().execute(1, Optional::empty, () -> {
      probing.countDown();
      await(finishProbe);
      return true;
    }, () -> {
      var oldRun = AgentRunRegistry.current();
      oldRun.attach(oldCancelled::incrementAndGet);
      poll.completeAsync(() -> {
        registry.pollNow(1);
        return null;
      });
      await(probing);
      // Fresh run enters while the stale probe is still in flight.
      registry.newExecution().execute(1, Optional::empty, () -> false, () -> {
        var freshRun = AgentRunRegistry.current();
        freshRun.attach(freshCancelled::incrementAndGet);
        finishProbe.countDown();
        poll.orTimeout(5, SECONDS).join();
        freshRun.check();
      });
      assertThatThrownBy(oldRun::check).isInstanceOf(CircuitBreakerOpenException.class);
    });
    assertThat(oldCancelled).hasValue(1);
    assertThat(freshCancelled).hasValue(0);
  }

  @Test
  void externalObserverReportsReadFailuresIsolatesAppsAndCleansUp() throws Exception {
    var observed = new AgentRunRegistry(Duration.ofMillis(20), failures::add);
    var externalOpen = new AtomicBoolean();
    var readFailure = new IllegalStateException("variable read failed");
    var failOnce = new AtomicBoolean(true);
    var appOneCancelled = new CountDownLatch(1);
    var appTwoCancelled = new AtomicInteger();
    var appTwoDone = new CountDownLatch(1);

    var appTwo = CompletableFuture.runAsync(() -> observed.newExecution().execute(2, Optional::empty, () -> false, () -> {
      AgentRunRegistry.current().attach(appTwoCancelled::incrementAndGet);
      await(appTwoDone);
      AgentRunRegistry.current().check();
    }));

    try {
      observed.newExecution().execute(1, Optional::empty, () -> {
        if (failOnce.compareAndSet(true, false)) {
          throw readFailure;
        }
        return externalOpen.get();
      }, () -> {
        assertThat(observed.hasObserver(1)).isTrue();
        AgentRunRegistry.current().attach(appOneCancelled::countDown);
        externalOpen.set(true);
        await(appOneCancelled);
        assertThatThrownBy(AgentRunRegistry.current()::check).isInstanceOf(CircuitBreakerOpenException.class);
      });
      assertThat(observed.hasObserver(1)).isFalse();
      assertThat(observed.activeRuns(1)).isZero();
      assertThat(failures).containsExactly(readFailure);
    } finally {
      appTwoDone.countDown();
      appTwo.get(5, SECONDS);
    }
    assertThat(appTwoCancelled).hasValue(0);
    assertThat(observed.applicationCount()).isZero();
  }
}
