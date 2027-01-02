package com.axonivy.utils.smart.workflow.components.chatbot.message;

import java.io.Serializable;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFileBatch;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFileBatch.BatchFile;

import ch.ivyteam.ivy.environment.Ivy;

public final class SmartWorkflowMessage implements Serializable {
  private static final long serialVersionUID = 1L;

  private static final String FILES_PLACEHOLDER = "[uploaded documents: %s]";

  interface MessageUri {
    String READ_FILES = "/Dialogs/com/axonivy/utils/ai/components/Chatbot/ReadFilesMessage";
    String READ_FILES_FAILED = "/Dialogs/com/axonivy/utils/ai/components/Chatbot/ReadFilesFailedMessage";
  }

  private final MessageRole role;
  private final String content;
  private final ChatbotFileBatch batch;
  private final Instant timestamp;

  private SmartWorkflowMessage(MessageRole role, String content, ChatbotFileBatch batch) {
    this.role = role;
    this.content = content;
    this.batch = batch;
    this.timestamp = Instant.now().truncatedTo(ChronoUnit.SECONDS);
  }

  public static SmartWorkflowMessage user(String content) {
    return new SmartWorkflowMessage(MessageRole.USER, content, null);
  }

  public static SmartWorkflowMessage userFiles(ChatbotFileBatch batch) {
    String content = String.format(FILES_PLACEHOLDER, String.join(", ", batch.names()));
    return new SmartWorkflowMessage(MessageRole.USER, content, batch);
  }

  public static SmartWorkflowMessage ai(String content) {
    return new SmartWorkflowMessage(MessageRole.AI, content, null);
  }

  public static SmartWorkflowMessage aiFileReport(ChatbotFileBatch batch) {
    List<BatchFile> readFiles = batch.getReadFiles();
    List<BatchFile> failedFiles = batch.getFailedFiles();
    List<String> parts = new ArrayList<>();
    if (!readFiles.isEmpty()) {
      parts.add(Ivy.cms().co(MessageUri.READ_FILES, List.of(readFiles.size())) + "\n" + toLines(readFiles));
    }
    if (!failedFiles.isEmpty()) {
      parts.add(Ivy.cms().co(MessageUri.READ_FILES_FAILED) + "\n" + toLines(failedFiles));
    }
    return new SmartWorkflowMessage(MessageRole.AI, String.join("\n\n", parts), batch);
  }

  private static String toLines(List<BatchFile> files) {
    return files.stream().map(SmartWorkflowMessage::toLine).collect(Collectors.joining("\n"));
  }

  private static String toLine(BatchFile file) {
    return file.isFailed() ? "• " + file.getName() + ": " + file.getReason() : "• " + file.getName();
  }

  public ChatbotFileBatch getBatch() {
    return batch;
  }

  public boolean hasBatch() {
    return batch != null;
  }

  public boolean isFileReport() {
    return !isUser() && hasBatch();
  }

  public MessageRole getRole() {
    return role;
  }

  public String getContent() {
    return content;
  }

  public Instant getTimestamp() {
    return timestamp;
  }

  public boolean isUser() {
    return role == MessageRole.USER;
  }
}
