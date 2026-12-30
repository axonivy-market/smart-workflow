package com.axonivy.utils.smart.workflow.components.chatbot.message;

import java.io.Serializable;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFile;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFileBatch;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFileBatch.BatchFile;

import ch.ivyteam.ivy.environment.Ivy;

public final class SmartWorkflowMessage implements Serializable {
  private static final long serialVersionUID = 1L;

  private static final String FILE_PLACEHOLDER = "[uploaded document: %s]";
  private static final String FILES_PLACEHOLDER = "[uploaded documents: %s]";

  interface MessageUri {
    String READ_FILES = "/Dialogs/com/axonivy/utils/ai/components/Chatbot/ReadFilesMessage";
    String READ_FILES_FAILED = "/Dialogs/com/axonivy/utils/ai/components/Chatbot/ReadFilesFailedMessage";
  }

  private final MessageRole role;
  private final String content;
  private final ChatbotFile file;
  private final ChatbotFileBatch batch;
  private final Instant timestamp;

  private SmartWorkflowMessage(MessageRole role, String content, ChatbotFile file) {
    this(role, content, file, null);
  }

  private SmartWorkflowMessage(MessageRole role, String content, ChatbotFile file, ChatbotFileBatch batch) {
    this.role = role;
    this.content = content;
    this.file = file;
    this.batch = batch;
    this.timestamp = Instant.now().truncatedTo(ChronoUnit.SECONDS);
  }

  public static SmartWorkflowMessage user(String content) {
    return new SmartWorkflowMessage(MessageRole.USER, content, null);
  }

  public static SmartWorkflowMessage userFile(ChatbotFile file) {
    return new SmartWorkflowMessage(MessageRole.USER, String.format(FILE_PLACEHOLDER, file.getName()), file);
  }

  public static SmartWorkflowMessage userFiles(ChatbotFileBatch batch) {
    String content = String.format(FILES_PLACEHOLDER, String.join(", ", batch.names()));
    return new SmartWorkflowMessage(MessageRole.USER, content, null, batch);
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
    return new SmartWorkflowMessage(MessageRole.AI, String.join("\n\n", parts), null, batch);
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
