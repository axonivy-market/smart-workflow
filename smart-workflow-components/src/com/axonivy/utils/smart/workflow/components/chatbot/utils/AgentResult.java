package com.axonivy.utils.smart.workflow.components.chatbot.utils;

import com.axonivy.utils.smart.workflow.components.chatbot.message.ChatbotError;

public sealed interface AgentResult {

  record Answered(Object value) implements AgentResult {}

  record Blocked(ChatbotError reason) implements AgentResult {}

  record Failed(Exception cause) implements AgentResult {}
}
