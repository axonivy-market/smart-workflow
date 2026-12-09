package com.axonivy.utils.smart.workflow.components.chatbot.utils;

import java.util.Map;

import com.axonivy.utils.smart.workflow.components.chatbot.message.AnswerBlockReason;

public final class AgentCall {

  private static final String BLOCK_REASON = "blockReason";

  private AgentCall() {
  }

  public static AgentResult ask(String signature, Map<String, Object> params, String resultVariable) {
    try {
      Map<String, Object> result = SubProcessCaller.call(signature, params);
      if (result.get(BLOCK_REASON) instanceof AnswerBlockReason reason) {
        return new AgentResult.Blocked(reason);
      }
      return new AgentResult.Answered(result.get(resultVariable));
    } catch (Exception e) {
      return new AgentResult.Failed(e);
    }
  }
}
