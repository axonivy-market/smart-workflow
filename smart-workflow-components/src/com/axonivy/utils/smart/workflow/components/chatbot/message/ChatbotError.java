package com.axonivy.utils.smart.workflow.components.chatbot.message;

public enum ChatbotError {
  INPUT_GUARDRAIL("InputGuardrailMessage"),
  OUTPUT_GUARDRAIL("OutputGuardrailMessage"),
  CIRCUIT_BREAKER("CircuitBreakerMessage");

  private final String cmsKey;

  ChatbotError(String cmsKey) {
    this.cmsKey = cmsKey;
  }

  public String getCmsKey() {
    return cmsKey;
  }
}
