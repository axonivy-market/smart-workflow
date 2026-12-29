package com.axonivy.utils.smart.workflow.components.chatbot.message;

import java.io.Serializable;

import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFile;

/** A file shown in a chat message. */
public final class ReadFile implements Serializable {
  private static final long serialVersionUID = 1L;

  private final String name;
  private final long size;
  private final boolean read;
  private final String reason;

  private ReadFile(ChatbotFile file, boolean read, String reason) {
    this.name = file.getName();
    this.size = file.getSize();
    this.read = read;
    this.reason = reason == null ? "" : reason;
  }

  public static ReadFile read(ChatbotFile file) {
    return new ReadFile(file, true, "");
  }

  public static ReadFile failed(ChatbotFile file, String reason) {
    return new ReadFile(file, false, reason);
  }

  public String getName() {
    return name;
  }

  public long getSize() {
    return size;
  }

  public boolean isRead() {
    return read;
  }

  public String getReason() {
    return reason;
  }

  public boolean hasReason() {
    return !reason.isBlank();
  }

  /** a line of the text the AI gets */
  public String toLine() {
    return hasReason() ? "• " + name + ": " + reason : "• " + name;
  }
}
