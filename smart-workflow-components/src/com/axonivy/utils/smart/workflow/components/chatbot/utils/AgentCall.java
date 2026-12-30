package com.axonivy.utils.smart.workflow.components.chatbot.utils;

import java.util.Map;
import java.util.Objects;

import com.axonivy.utils.smart.workflow.components.chatbot.message.ChatbotError;

public final class AgentCall {

  private static final String BLOCK_REASON = "blockReason";

  private AgentCall() {
  }

  public static AgentResult ask(String signature, Map<String, Object> params, String resultVariable,
      Class<?> resultType, ChatbotError failure, String... logDetails) {
    try {
      Map<String, Object> result = SubProcessCaller.call(signature, params);
      if (result.get(BLOCK_REASON) instanceof ChatbotError reason) {
        reason.log(logDetails);
        return new AgentResult.Failed(reason);
      }
      return new AgentResult.Answered(
          Objects.requireNonNull(resultType.cast(result.get(resultVariable)), "The AI returned nothing"));
    } catch (Exception e) {
      failure.log(e, logDetails);
      return new AgentResult.Failed(failure);
    }
  }
}
