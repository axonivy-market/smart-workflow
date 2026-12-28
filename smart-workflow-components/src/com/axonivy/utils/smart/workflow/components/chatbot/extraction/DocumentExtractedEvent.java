package com.axonivy.utils.smart.workflow.components.chatbot.extraction;

public final class DocumentExtractedEvent {

  private final Object object;
  private final String fileName;

  public DocumentExtractedEvent(Object object, String fileName) {
    this.object = object;
    this.fileName = fileName;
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
}
