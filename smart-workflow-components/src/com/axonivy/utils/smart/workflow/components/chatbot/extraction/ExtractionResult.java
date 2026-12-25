package com.axonivy.utils.smart.workflow.components.chatbot.extraction;

public sealed interface ExtractionResult {

  record Extracted(Object object) implements ExtractionResult {}

  record Failed(String cmsKey, boolean retryAllowed) implements ExtractionResult {}
}
