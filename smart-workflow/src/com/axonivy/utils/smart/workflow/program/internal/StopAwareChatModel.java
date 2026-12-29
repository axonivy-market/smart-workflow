package com.axonivy.utils.smart.workflow.program.internal;

import java.util.List;
import java.util.Set;

import com.axonivy.utils.smart.workflow.execution.internal.AgentExecution;

import dev.langchain4j.model.ModelProvider;
import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.response.ChatResponse;

// Synchronous DynamicAgent invocations route through chat(ChatRequest); delegating directly
// preserves provider overrides, request defaults, capabilities and single listener execution.
record StopAwareChatModel(ChatModel delegate, AgentExecution execution) implements ChatModel {

  @Override
  public ChatResponse chat(ChatRequest chatRequest) {
    execution.checkNotStopped();
    ChatResponse response = delegate.chat(chatRequest);
    execution.checkNotStopped();
    return response;
  }

  @Override
  public ChatRequestParameters defaultRequestParameters() {
    return delegate.defaultRequestParameters();
  }

  @Override
  public List<ChatModelListener> listeners() {
    return delegate.listeners();
  }

  @Override
  public ModelProvider provider() {
    return delegate.provider();
  }

  @Override
  public Set<Capability> supportedCapabilities() {
    return delegate.supportedCapabilities();
  }
}
