package com.axonivy.utils.smart.workflow.components.chatbot.message;

import java.io.Serializable;

import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFile;

import ch.ivyteam.ivy.scripting.objects.File;

/** A file shown in a chat message; keeps its content for download. */
public final class ReadFile implements Serializable {
  private static final long serialVersionUID = 1L;

  private final String id;
  private final String name;
  private final String icon;
  private final String typeLabel;
  private final String mimeType;
  private final String displaySize;
  private final boolean read;
  private final String reason;
  private final String extractedData;
  private final File content;

  private ReadFile(ChatbotFile file, boolean read, String reason, String extractedData) {
    this.id = file.getId();
    this.name = file.getName();
    this.icon = file.getIcon();
    this.typeLabel = file.getTypeLabel();
    this.mimeType = file.getType().getMimeType();
    this.displaySize = file.getDisplaySize();
    this.read = read;
    this.reason = reason == null ? "" : reason;
    this.extractedData = extractedData == null ? "" : extractedData;
    this.content = file.keepForDownload();
  }

  public static ReadFile read(ChatbotFile file, String extractedData) {
    return new ReadFile(file, true, "", extractedData);
  }

  public static ReadFile failed(ChatbotFile file, String reason) {
    return new ReadFile(file, false, reason, "");
  }

  public String getId() {
    return id;
  }

  public String getName() {
    return name;
  }

  public String getIcon() {
    return icon;
  }

  public String getTypeLabel() {
    return typeLabel;
  }

  public String getMimeType() {
    return mimeType;
  }

  public String getDisplaySize() {
    return displaySize;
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

  public String getExtractedData() {
    return extractedData;
  }

  public boolean hasExtractedData() {
    return !extractedData.isBlank();
  }

  public byte[] getContent() {
    return ChatbotFile.read(content);
  }

  public boolean isDownloadable() {
    return content != null;
  }

  /** a line of the text the AI gets */
  public String toLine() {
    return hasReason() ? "• " + name + ": " + reason : "• " + name;
  }
}
