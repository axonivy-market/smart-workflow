package com.axonivy.utils.smart.workflow.components.chatbot.message;

public sealed interface AgentResult {

  record Answered(Object value) implements AgentResult {}

  record Failed(ChatbotError error) implements AgentResult {}
}
