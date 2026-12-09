package com.axonivy.utils.smart.workflow.components.chatbot.upload;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import org.apache.commons.io.FileUtils;

import com.axonivy.utils.smart.workflow.components.chatbot.utils.ChatbotUtils;

public final class ChatbotAttachments implements Serializable {
  private static final long serialVersionUID = 1L;

  public static final int MAX_FILE_SIZE_MB = 5;
  public static final long MAX_FILE_SIZE = MAX_FILE_SIZE_MB * FileUtils.ONE_MB;
  public static final int MAX_TOTAL_SIZE_MB = 25;
  public static final long MAX_TOTAL_SIZE = MAX_TOTAL_SIZE_MB * FileUtils.ONE_MB;
  public static final int MAX_FILES = 10;

  private final List<ChatbotFile> files = new ArrayList<>();
  private final List<String> notices = new ArrayList<>();
  private boolean sendingAll;

  public List<ChatbotFile> getFiles() {
    return Collections.unmodifiableList(files);
  }

  public List<String> getNotices() {
    return Collections.unmodifiableList(notices);
  }

  public void clearNotices() {
    notices.clear();
  }

  public void add(String fileName, long size, Supplier<byte[]> content) {
    String name = baseName(fileName);
    if (!fits(name, size)) {
      notices.add(rejectedNotice(name));
      return;
    }
    byte[] bytes = content.get();
    ChatbotFileType.of(name, bytes).ifPresentOrElse(
        type -> files.add(new ChatbotFile(name, type, bytes)),
        () -> notices.add(rejectedNotice(name)));
  }

  private boolean fits(String fileName, long size) {
    return ChatbotFileType.hasSupportedExtension(fileName)
        && size <= MAX_FILE_SIZE
        && totalSize() + size <= MAX_TOTAL_SIZE
        && files.size() < MAX_FILES;
  }

  public void remove(String id) {
    take(id);
  }

  public Optional<ChatbotFile> take(String id) {
    Optional<ChatbotFile> file = files.stream()
        .filter(attached -> attached.getId().equals(id))
        .findFirst();
    file.ifPresent(this::detach);
    return file;
  }

  public Optional<ChatbotFile> startSendingAll() {
    sendingAll = true;
    return nextToSend();
  }

  public Optional<ChatbotFile> nextToSend() {
    Optional<ChatbotFile> next = sendingAll ? takeFirst() : Optional.empty();
    sendingAll = next.isPresent();
    return next;
  }

  public void stopSendingAll() {
    sendingAll = false;
  }

  public void clear() {
    files.clear();
    clearNotices();
    sendingAll = false;
  }

  public static String rejectedNotice(String fileName) {
    return ChatbotUtils.cmsText("UploadRejectedMessage", fileName, String.valueOf(MAX_FILES),
        ChatbotFileType.supportedTypes(), String.valueOf(MAX_FILE_SIZE_MB), String.valueOf(MAX_TOTAL_SIZE_MB));
  }

  private Optional<ChatbotFile> takeFirst() {
    Optional<ChatbotFile> file = files.stream().findFirst();
    file.ifPresent(this::detach);
    return file;
  }

  private void detach(ChatbotFile file) {
    files.remove(file);
    clearNotices();
  }

  private long totalSize() {
    return files.stream().mapToLong(ChatbotFile::getSize).sum();
  }

  private static String baseName(String fileName) {
    String name = fileName == null ? "" : fileName;
    return name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
  }
}
