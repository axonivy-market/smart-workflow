package com.axonivy.utils.smart.workflow.components.chatbot.extraction;

public final class DocumentExtractedEvent {

  private final Object object;
  private final String fileName;
  private final boolean readAgain;

  public DocumentExtractedEvent(Object object, String fileName) {
    this(object, fileName, false);
  }

  public DocumentExtractedEvent(Object object, String fileName, boolean readAgain) {
    this.object = object;
    this.fileName = fileName;
    this.readAgain = readAgain;
  }

  public Object getObject() {
    return object;
  }

  public <T> T getObject(Class<T> type) {
    return type.cast(object);
  }

  public String getFileName() {
    return fileName;
  }

  public boolean isReadAgain() {
    return readAgain;
  }
}
