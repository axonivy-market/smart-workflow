package com.axonivy.utils.smart.workflow.program.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.axonivy.utils.smart.workflow.execution.internal.AgentExecution;
import com.axonivy.utils.smart.workflow.execution.internal.AgentExecution.StopCause;
import com.axonivy.utils.smart.workflow.execution.internal.AgentExecution.StopTrigger;
import com.axonivy.utils.smart.workflow.guardrails.circuitbreaker.CircuitBreakerOpenException;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.ModelProvider;
import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.listener.ChatModelRequestContext;
import dev.langchain4j.model.chat.listener.ChatModelResponseContext;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.response.ChatResponse;

class TestStopAwareChatModel {

  @Test
  void delegatesChatAndMetadataAndPreservesCustomChatOverride() {
    var execution = AgentExecution.forApplication(1L, "TestAgent");
    var params = ChatRequestParameters.builder().modelName("custom-model").build();
    var listener = new ChatModelListener() {};
    var capabilities = Set.of(Capability.RESPONSE_FORMAT_JSON_SCHEMA);
    var request = ChatRequest.builder().messages(UserMessage.from("hello")).build();
    var expected = ChatResponse.builder().aiMessage(AiMessage.from("world")).build();
    var calls = new AtomicInteger();
    var capturedRequest = new AtomicReference<ChatRequest>();

    ChatModel delegate = new ChatModel() {
      @Override
      public ChatResponse chat(ChatRequest chatRequest) {
        calls.incrementAndGet();
        capturedRequest.set(chatRequest);
        return expected;
      }

      @Override
      public ChatResponse doChat(ChatRequest chatRequest) {
        throw new AssertionError("custom chat(ChatRequest) override must be invoked directly");
      }

      @Override
      public ChatRequestParameters defaultRequestParameters() {
        return params;
      }

      @Override
      public List<ChatModelListener> listeners() {
        return List.of(listener);
      }

      @Override
      public ModelProvider provider() {
        return ModelProvider.OPEN_AI;
      }

      @Override
      public Set<Capability> supportedCapabilities() {
        return capabilities;
      }
    };

    var model = new StopAwareChatModel(delegate, execution);

    assertThat(model.defaultRequestParameters()).isSameAs(params);
    assertThat(model.listeners()).containsExactly(listener);
    assertThat(model.provider()).isEqualTo(ModelProvider.OPEN_AI);
    assertThat(model.supportedCapabilities()).isEqualTo(capabilities);
    assertThat(model.chat(request)).isSameAs(expected);
    assertThat(calls.get()).isOne();
    assertThat(capturedRequest.get()).isSameAs(request);
  }

  @Test
  void invokesDelegateListenersOnceForDefaultChatImplementation() {
    var execution = AgentExecution.forApplication(1L, "TestAgent");
    var doChatCalls = new AtomicInteger();
    var onRequestCalls = new AtomicInteger();
    var onResponseCalls = new AtomicInteger();
    var expected = ChatResponse.builder().aiMessage(AiMessage.from("ok")).build();
    var listener = new ChatModelListener() {
      @Override
      public void onRequest(ChatModelRequestContext requestContext) {
        onRequestCalls.incrementAndGet();
      }

      @Override
      public void onResponse(ChatModelResponseContext responseContext) {
        onResponseCalls.incrementAndGet();
      }
    };

    ChatModel delegate = new ChatModel() {
      @Override
      public ChatResponse doChat(ChatRequest chatRequest) {
        doChatCalls.incrementAndGet();
        return expected;
      }

      @Override
      public List<ChatModelListener> listeners() {
        return List.of(listener);
      }
    };

    var model = new StopAwareChatModel(delegate, execution);
    var request = ChatRequest.builder().messages(UserMessage.from("hi")).build();

    assertThat(model.chat(request)).isSameAs(expected);
    assertThat(doChatCalls.get()).isOne();
    assertThat(onRequestCalls.get()).isOne();
    assertThat(onResponseCalls.get()).isOne();
  }

  @ParameterizedTest
  @EnumSource(StopTrigger.class)
  void rejectsModelCallWhenExecutionAlreadyStopped(StopTrigger trigger) {
    var execution = AgentExecution.forApplication(1L, "TestAgent");
    assertThat(execution.stop(stopCause(execution, trigger))).isTrue();
    var calls = new AtomicInteger();

    ChatModel delegate = new ChatModel() {
      @Override
      public ChatResponse chat(ChatRequest chatRequest) {
        calls.incrementAndGet();
        return ChatResponse.builder().aiMessage(AiMessage.from("should not run")).build();
      }
    };

    var model = new StopAwareChatModel(delegate, execution);
    var request = ChatRequest.builder().messages(UserMessage.from("hello")).build();

    assertStopException(() -> model.chat(request), trigger);
    assertThat(calls.get()).isZero();
  }

  @ParameterizedTest
  @EnumSource(StopTrigger.class)
  void discardsResponseWhenStoppedDuringModelCall(StopTrigger trigger) {
    var execution = AgentExecution.forApplication(1L, "TestAgent");
    var calls = new AtomicInteger();

    ChatModel delegate = new ChatModel() {
      @Override
      public ChatResponse chat(ChatRequest chatRequest) {
        calls.incrementAndGet();
        assertThat(execution.stop(stopCause(execution, trigger))).isTrue();
        return ChatResponse.builder().aiMessage(AiMessage.from("late response")).build();
      }
    };

    var model = new StopAwareChatModel(delegate, execution);
    var request = ChatRequest.builder().messages(UserMessage.from("hello")).build();

    assertStopException(() -> model.chat(request), trigger);
    assertThat(calls.get()).isOne();
  }

  private static StopCause stopCause(AgentExecution execution, StopTrigger trigger) {
    return switch (trigger) {
      case INDIVIDUAL -> StopCause.individual(execution.runId());
      case CIRCUIT_BREAKER -> StopCause.circuitBreaker("application stopped");
      case IVY_ABORT -> StopCause.ivyAbort(execution.runId());
    };
  }

  private static void assertStopException(Runnable call, StopTrigger trigger) {
    var expected = trigger == StopTrigger.IVY_ABORT
        ? AgentExecution.Aborted.class
        : CircuitBreakerOpenException.class;
    assertThatThrownBy(call::run).isInstanceOf(expected);
  }
}
