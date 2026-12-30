package com.axonivy.utils.smart.workflow.components.chatbot.message;

import java.io.Serializable;
import java.net.URLConnection;

import org.apache.commons.io.FilenameUtils;

import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFile;

import ch.ivyteam.ivy.scripting.objects.File;

public final class FileResult implements Serializable {
  private static final long serialVersionUID = 1L;

  private final String id;
  private final String name;
  private final String mimeType;
  private final long size;
  private final String reason;
  private final String extractedData;
  private final File content;

  private FileResult(ChatbotFile file, String reason, String extractedData) {
    this.id = file.getId();
    this.name = file.getName();
    this.mimeType = URLConnection.guessContentTypeFromName("." + FilenameUtils.getExtension(name));
    this.size = file.getSize();
    this.reason = reason;
    this.extractedData = extractedData;
    this.content = file.keepForDownload();
  }

  public static FileResult read(ChatbotFile file, String extractedData) {
    return new FileResult(file, "", extractedData);
  }

  public static FileResult failed(ChatbotFile file, String reason) {
    return new FileResult(file, reason, "");
  }

  public String getId() {
    return id;
  }

  public String getName() {
    return name;
  }

  public String getMimeType() {
    return mimeType;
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

  public String toLine() {
    return isFailed() ? "• " + name + ": " + reason : "• " + name;
  }
}
