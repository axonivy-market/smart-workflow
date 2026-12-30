package com.axonivy.utils.smart.workflow.components.chatbot.extraction;

public final class DocumentExtractedEvent {

  private final String fileName;
  private final boolean readAgain;

  public DocumentExtractedEvent(String fileName, boolean readAgain) {
    this.fileName = fileName;
    this.readAgain = readAgain;
  }

  public String getFileName() {
    return fileName;
  }

  public boolean isReadAgain() {
    return readAgain;
  }
}
