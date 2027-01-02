package com.axonivy.utils.smart.workflow.components.chatbot.agent;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.axonivy.utils.smart.workflow.components.chatbot.message.AgentResult;
import com.axonivy.utils.smart.workflow.components.chatbot.message.ChatbotError;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFile;
import com.axonivy.utils.smart.workflow.components.chatbot.utils.SubProcessCaller;

import ch.ivyteam.ivy.scripting.objects.Binary;

public final class ChatbotAgents {

  public static final String ASK_SIGNATURE = "askChatbotAgent(String,List<String>,String)";
  public static final String EXTRACT_SIGNATURE = "extractData(Binary,Class,String)";

  private static final String BLOCK_REASON = "blockReason";

  private ChatbotAgents() {
  }

  public static AgentResult ask(String query, List<String> tools, String customSystemPrompt) {
    // Callable processes only accept Ivy's own List type for List parameters.
    List<String> toolNames = ch.ivyteam.ivy.scripting.objects.List.create(
        String.class, tools == null ? List.of() : tools);
    return call(
        ASK_SIGNATURE,
        Map.of(
            "query", query,
            "tools", toolNames,
            "customSystemPrompt", customSystemPrompt == null ? "" : customSystemPrompt),
        "answer",
        String.class,
        ChatbotError.ANSWER_FAILED);
  }

  public static AgentResult extract(ChatbotFile document, Class<?> resultType, String instructions) {
    return call(
        EXTRACT_SIGNATURE,
        Map.of(
            "document", new Binary(document.getContent()),
            "resultType", resultType,
            "instructions", instructions == null ? "" : instructions),
        "result",
        resultType,
        ChatbotError.EXTRACT_FAILED);
  }

  private static AgentResult call(String signature, Map<String, Object> params, String resultVariable,
      Class<?> resultType, ChatbotError failure) {
    try {
      Map<String, Object> result = SubProcessCaller.call(signature, params);
      if (result.get(BLOCK_REASON) instanceof ChatbotError reason) {
        reason.log();
        return new AgentResult.Failed(reason);
      }
      return new AgentResult.Answered(
          Objects.requireNonNull(resultType.cast(result.get(resultVariable)), "The AI returned nothing"));
    } catch (Exception e) {
      failure.log(e);
      return new AgentResult.Failed(failure);
    }
  }
}
