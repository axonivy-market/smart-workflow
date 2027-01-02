package com.axonivy.utils.smart.workflow.components.chatbot.message;

import java.io.Serializable;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFile;

public final class SmartWorkflowMessage implements Serializable {
  private static final long serialVersionUID = 1L;

  private static final String FILE_PLACEHOLDER = "[uploaded document: %s]";

  private final MessageRole role;
  private final String content;
  private final ChatbotFile file;
  private final List<ChatbotFile> readFiles;
  private final Instant timestamp;

  private SmartWorkflowMessage(MessageRole role, String content, ChatbotFile file) {
    this(role, content, file, List.of());
  }

  private SmartWorkflowMessage(MessageRole role, String content, ChatbotFile file, List<ChatbotFile> readFiles) {
    this.role = role;
    this.content = content;
    this.file = file;
    this.readFiles = List.copyOf(readFiles);
    this.timestamp = Instant.now().truncatedTo(ChronoUnit.SECONDS);
  }

  public static SmartWorkflowMessage user(String content) {
    return new SmartWorkflowMessage(MessageRole.USER, content, null);
  }

  public static SmartWorkflowMessage userFile(ChatbotFile file) {
    return new SmartWorkflowMessage(MessageRole.USER, String.format(FILE_PLACEHOLDER, file.getName()), file);
  }

  public static SmartWorkflowMessage ai(String content) {
    return new SmartWorkflowMessage(MessageRole.AI, content, null);
  }

  public static SmartWorkflowMessage aiFileReport(String content, List<ChatbotFile> readFiles) {
    return new SmartWorkflowMessage(MessageRole.AI, content, null, readFiles);
  }

  public List<ChatbotFile> getReadFiles() {
    return readFiles;
  }

  public boolean isFileReport() {
    return !readFiles.isEmpty();
  }

  public MessageRole getRole() {
    return role;
  }

  public String getContent() {
    return content;
  }

  public ChatbotFile getFile() {
    return file;
  }

  public boolean hasFile() {
    return file != null;
  }

  public Instant getTimestamp() {
    return timestamp;
  }

  public boolean isUser() {
    return role == MessageRole.USER;
  }
}
