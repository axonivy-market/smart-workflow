package com.axonivy.utils.smart.workflow.model.dummy;

import java.util.List;
import java.util.Set;
import java.util.function.Function;

import com.axonivy.utils.smart.workflow.model.spi.ChatModelProvider;
import com.axonivy.utils.smart.workflow.model.spi.ModelOptions;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.response.ChatResponse;

public class DummyChatModelProvider implements ChatModelProvider {

  public static String NAME = "dummy";
  private static volatile Runnable onSetup = () -> {};

  @Override
  public String name() {
    return NAME;
  }

  @Override
  public List<String> models() {
    return List.of(
      ModelNames.GENIOUS, 
      ModelNames.SUPERMAN, 
      ModelNames.CLASSIC);
  }

  @Override
  public List<String> secretsVars() {
    return List.of();
  }

  @Override
  public ChatModel setup(ModelOptions options) {
    onSetup.run();
    return new DummyChatModel(options, options.listeners());
  }

  public interface ModelNames {
    String GENIOUS = "Genious";
    String SUPERMAN = "Superman";
    String CLASSIC = "Classic";
  }

  public static void defineSetup(Runnable action) {
    onSetup = action;
  }

  public static void defineChat(Function<ChatRequest, ChatResponse> chat) {
    DummyChatModel.CHAT = chat;
  }

  public static void defineChatText(Function<ChatRequest, String> chat) {
    DummyChatModel.CHAT = r -> ChatResponse.builder().aiMessage(AiMessage.aiMessage(chat.apply(r))).build();
  }

  private static class DummyChatModel implements ChatModel {

    private static final String DEFAULT_CHAT_RESPONSE_TEMPLATE = "Hey I'm %s. My Smartness is under development.";
    private static final String NOT_IMPLEMENTED = "Not implemented!";
    private static Function<ChatRequest, ChatResponse> CHAT = _ -> ChatResponse.builder()
        .aiMessage(AiMessage.aiMessage(DummyChatModel.NOT_IMPLEMENTED)).build();

    private final ModelOptions options;
    private final List<ChatModelListener> listeners;

    public DummyChatModel(ModelOptions options, List<ChatModelListener> listeners) {
      this.options = options;
      this.listeners = listeners;
    }

    @Override
    public List<ChatModelListener> listeners() {
      return listeners;
    }

    @Override
    public String chat(String userMessage) {
      return String.format(DEFAULT_CHAT_RESPONSE_TEMPLATE, options.modelName());
    }

    @Override
    public Set<Capability> supportedCapabilities() {
      if (options.structuredOutput()) {
        return Set.of(Capability.RESPONSE_FORMAT_JSON_SCHEMA);
      }
      return Set.of();
    }

    @Override
    public ChatResponse doChat(ChatRequest chatRequest) {
      return CHAT.apply(chatRequest);
    }

    @Override
    public ChatRequestParameters defaultRequestParameters() {
      return ChatRequestParameters.builder()
          .modelName(options.modelName())
          .build();
    }
  }

}
