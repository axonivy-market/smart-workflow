package com.axonivy.utils.smart.workflow.components.chatbot.extraction;

import com.axonivy.utils.smart.workflow.components.chatbot.message.ChatbotError;

public sealed interface ExtractionResult {

  record Extracted(Object object) implements ExtractionResult {}

  record Failed(ChatbotError error, boolean retryAllowed) implements ExtractionResult {}
}
