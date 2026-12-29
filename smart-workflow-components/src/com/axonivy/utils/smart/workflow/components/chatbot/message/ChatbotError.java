package com.axonivy.utils.smart.workflow.components.chatbot.message;

import java.util.List;

import ch.ivyteam.ivy.environment.Ivy;

public enum ChatbotError {
  INPUT_GUARDRAIL("/Dialogs/com/axonivy/utils/ai/components/Chatbot/InputGuardrailMessage"),
  OUTPUT_GUARDRAIL("/Dialogs/com/axonivy/utils/ai/components/Chatbot/OutputGuardrailMessage"),
  CIRCUIT_BREAKER("/Dialogs/com/axonivy/utils/ai/components/Chatbot/CircuitBreakerMessage"),
  ANSWER_FAILED("/Dialogs/com/axonivy/utils/ai/components/Chatbot/ErrorMessage"),
  EMPTY_ANSWER("/Dialogs/com/axonivy/utils/ai/components/Chatbot/EmptyAnswerMessage"),
  UPLOAD_REJECTED("/Dialogs/com/axonivy/utils/ai/components/Chatbot/UploadRejectedMessage"),
  UPLOAD_CONTENT_MISMATCH("/Dialogs/com/axonivy/utils/ai/components/Chatbot/UploadContentMismatchMessage"),
  EXTRACT_FAILED("/Dialogs/com/axonivy/utils/ai/components/Chatbot/ExtractErrorMessage"),
  EXTRACT_GUARDRAIL("/Dialogs/com/axonivy/utils/ai/components/Chatbot/ExtractGuardrailMessage"),
  EXTRACT_SETUP("/Dialogs/com/axonivy/utils/ai/components/Chatbot/ExtractSetupErrorMessage");

  private final String cmsPath;

  ChatbotError(String cmsPath) {
    this.cmsPath = cmsPath;
  }

  public String getMessage(Object... params) {
    return Ivy.cms().co(cmsPath, List.of(params));
  }

  public void log(String... details) {
    Ivy.log().warn(toLogText(details));
  }

  public void log(Throwable cause, String... details) {
    Ivy.log().error(toLogText(details), cause);
  }

  private String toLogText(String... details) {
    String error = "Chatbot error " + name();
    return details.length == 0 ? error : error + ": " + String.join(", ", details);
  }
}
