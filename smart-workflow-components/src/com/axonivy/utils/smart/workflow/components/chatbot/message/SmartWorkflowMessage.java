package com.axonivy.utils.smart.workflow.components.chatbot.message;

import java.io.Serializable;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFile;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotReading;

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
  private final ChatbotReading reading;
  private final List<FileResult> readFiles;
  private final List<FileResult> failedFiles;
  private final Instant timestamp;

  private SmartWorkflowMessage(MessageRole role, String content, ChatbotFile file) {
    this(role, content, file, null, List.of(), List.of());
  }

  private SmartWorkflowMessage(MessageRole role, String content, ChatbotFile file, ChatbotReading reading,
      List<FileResult> readFiles, List<FileResult> failedFiles) {
    this.role = role;
    this.content = content;
    this.file = file;
    this.reading = reading;
    this.readFiles = List.copyOf(readFiles);
    this.failedFiles = List.copyOf(failedFiles);
    this.timestamp = Instant.now().truncatedTo(ChronoUnit.SECONDS);
  }

  public static SmartWorkflowMessage user(String content) {
    return new SmartWorkflowMessage(MessageRole.USER, content, null);
  }

  public static SmartWorkflowMessage userFile(ChatbotFile file) {
    return new SmartWorkflowMessage(MessageRole.USER, String.format(FILE_PLACEHOLDER, file.getName()), file);
  }

  public static SmartWorkflowMessage userFiles(ChatbotReading reading) {
    String content = String.format(FILES_PLACEHOLDER, String.join(", ", reading.names()));
    return new SmartWorkflowMessage(MessageRole.USER, content, null, reading, List.of(), List.of());
  }

  public static SmartWorkflowMessage ai(String content) {
    return new SmartWorkflowMessage(MessageRole.AI, content, null);
  }

  public static SmartWorkflowMessage aiFileReport(List<FileResult> readFiles, List<FileResult> failedFiles) {
    List<String> parts = new ArrayList<>();
    if (!readFiles.isEmpty()) {
      parts.add(Ivy.cms().co(MessageUri.READ_FILES, List.of(readFiles.size())) + "\n" + toLines(readFiles));
    }
    if (!failedFiles.isEmpty()) {
      parts.add(Ivy.cms().co(MessageUri.READ_FILES_FAILED) + "\n" + toLines(failedFiles));
    }
    return new SmartWorkflowMessage(MessageRole.AI, String.join("\n\n", parts), null, null, readFiles, failedFiles);
  }

  private static String toLines(List<FileResult> files) {
    return files.stream().map(FileResult::toLine).collect(Collectors.joining("\n"));
  }

  public ChatbotReading getReading() {
    return reading;
  }

  public boolean hasReading() {
    return reading != null;
  }

  public List<FileResult> getReadFiles() {
    return readFiles;
  }

  public List<FileResult> getFailedFiles() {
    return failedFiles;
  }

  public boolean isFileReport() {
    return !readFiles.isEmpty() || !failedFiles.isEmpty();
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
