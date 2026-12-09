package com.axonivy.utils.smart.workflow.components.chatbot.utils;

import com.axonivy.utils.smart.workflow.components.chatbot.message.AnswerBlockReason;

public sealed interface AgentResult {

  record Answered(Object value) implements AgentResult {}

  record Blocked(AnswerBlockReason reason) implements AgentResult {}

  record Failed(Exception cause) implements AgentResult {}
}
