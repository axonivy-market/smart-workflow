package com.axonivy.utils.smart.workflow.components.chatbot.message;

import java.io.Serializable;

import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFile;

public final class FileResult implements Serializable {
  private static final long serialVersionUID = 1L;

  private final String name;
  private final long size;
  private final String reason;

  private FileResult(ChatbotFile file, String reason) {
    this.name = file.getName();
    this.size = file.getSize();
    this.reason = reason;
  }

  public static FileResult read(ChatbotFile file) {
    return new FileResult(file, "");
  }

  public static FileResult failed(ChatbotFile file, String reason) {
    return new FileResult(file, reason);
  }

  public String getName() {
    return name;
  }

  public long getSize() {
    return size;
  }

  public String getReason() {
    return reason;
  }

  public boolean isFailed() {
    return !reason.isEmpty();
  }

  public String toLine() {
    return isFailed() ? "• " + name + ": " + reason : "• " + name;
  }
}
