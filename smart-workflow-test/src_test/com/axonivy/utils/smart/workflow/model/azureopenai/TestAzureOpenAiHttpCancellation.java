package com.axonivy.utils.smart.workflow.model.azureopenai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.axonivy.utils.ai.mock.MockOpenAI;
import com.axonivy.utils.smart.workflow.client.OpenAiTestClient;
import com.axonivy.utils.smart.workflow.execution.internal.AgentExecution;
import com.axonivy.utils.smart.workflow.execution.internal.AgentExecution.StopCause;
import com.axonivy.utils.smart.workflow.execution.internal.AgentExecutionRegistry;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerSignal;
import com.axonivy.utils.smart.workflow.model.azureopenai.internal.AzureOpenAiServiceConnector;
import com.axonivy.utils.smart.workflow.model.azureopenai.internal.client.SmartAzureHttpClientProvider;
import com.axonivy.utils.smart.workflow.support.HttpClientTestSupport;
import com.azure.core.http.HttpHeaderName;
import com.azure.core.http.HttpMethod;
import com.azure.core.http.HttpPipelineBuilder;
import com.azure.core.http.HttpRequest;
import com.azure.core.http.policy.RequestRetryCondition;
import com.azure.core.http.policy.RetryPolicy;
import com.azure.core.http.policy.RetryStrategy;
import com.azure.core.util.Context;

import ch.ivyteam.ivy.application.app.Application;
import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.test.RestResourceTest;
import jakarta.ws.rs.core.Response;

@RestResourceTest
class TestAzureOpenAiHttpCancellation {

  @Test
  void stopBeforeFirstDispatchPreventsAnyAzureRequest() {
    var calls = new AtomicInteger();
    MockOpenAI.defineChat(_ -> {
      calls.incrementAndGet();
      return Response.ok().entity("{}").build();
    });
    var azureClient = new SmartAzureHttpClientProvider().createInstance();
    String url = OpenAiTestClient.localMockApiUrl("azureBlocked") + "/chat/completions";
    var run = AgentExecution.forApplication(Application.current().id(), "PreStopped");
    run.stop(StopCause.individual(run.runId()));

    AgentExecutionRegistry.runBound(run, () ->
        assertThatThrownBy(() -> azureClient.sendSync(mockPost(url), Context.NONE))
            .isInstanceOf(CircuitBreakerOpenException.class)
            .hasMessageContaining(run.runId().toString()));

    assertThat(calls.get()).isZero();
  }

  @ParameterizedTest
  @ValueSource(booleans = {false, true})
  void completedTurnsReleaseHandlesAndOnlyTheLastRequestIsCancelled(boolean partialBody) throws Exception {
    var run = AgentExecution.forApplication(Application.current().id(), "Azure");
    var pipeline = new HttpPipelineBuilder()
        .policies(new RetryPolicy(AzureOpenAiServiceConnector.retryOptions()))
        .httpClient(new SmartAzureHttpClientProvider().createInstance())
        .build();
    HttpClientTestSupport.verifyOnlyLastRequestCancelled(run, partialBody,
        url -> pipeline.sendSync(mockPost(url), Context.NONE).getBodyAsString().block());
  }

  @Test
  void stopDuringRetryBackoffFollowedByImmediateResumeSendsNoFurtherRetry(AppFixture fixture) {
    fixture.var("AI.CircuitBreaker.Enabled", "false");
    var calls = new AtomicInteger();
    MockOpenAI.defineChat(_ -> {
      calls.incrementAndGet();
      return Response.status(Response.Status.BAD_GATEWAY).entity("{\"error\":\"retryable\"}").build();
    });
    var run = AgentExecution.forApplication(Application.current().id(), "AzureRetryBackoff");
    var baseRetry = AzureOpenAiServiceConnector.retryOptions();
    var retryDecisions = new ArrayList<Boolean>();

    var controlledStrategy = new RetryStrategy() {
      @Override
      public int getMaxRetries() {
        return baseRetry.getExponentialBackoffOptions().getMaxRetries();
      }

      @Override
      public Duration calculateRetryDelay(int retryAttempts) {
        // Azure has decided to retry the 502 but hasn't sent the next request yet.
        CircuitBreakerSignal.stopAll();
        CircuitBreakerSignal.resumeAll();
        return Duration.ZERO;
      }

      @Override
      public boolean shouldRetryCondition(RequestRetryCondition condition) {
        boolean shouldRetry = baseRetry.getShouldRetryCondition().test(condition);
        retryDecisions.add(shouldRetry);
        return shouldRetry;
      }
    };

    var pipeline = new HttpPipelineBuilder()
        .policies(new RetryPolicy(controlledStrategy))
        .httpClient(new SmartAzureHttpClientProvider().createInstance())
        .build();
    var request = mockPost(OpenAiTestClient.localMockApiUrl("azureRetry") + "/chat/completions");
    try {
      assertThatThrownBy(() -> AgentExecutionRegistry.runBound(run, () -> pipeline.sendSync(request, Context.NONE)))
          .isInstanceOf(CircuitBreakerOpenException.class);
      assertThat(retryDecisions).containsExactly(true, false);
      assertThat(calls.get()).isOne();
    } finally {
      CircuitBreakerSignal.resumeAll();
    }
  }

  private static HttpRequest mockPost(String url) {
    return new HttpRequest(HttpMethod.POST, url)
        .setHeader(HttpHeaderName.fromString("X-Requested-By"), "ivy")
        .setBody("{}");
  }
}
