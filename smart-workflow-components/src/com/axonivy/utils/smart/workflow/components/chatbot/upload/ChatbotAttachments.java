package com.axonivy.utils.smart.workflow.components.chatbot.upload;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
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
    if (!isWithinUploadLimits(size) || !ChatbotFileType.hasSupportedExtension(name)) {
      notices.add(rejectedNotice(name));
      return;
    }
    byte[] bytes = content.get();
    ChatbotFileType.of(name, bytes).ifPresentOrElse(
        type -> files.add(new ChatbotFile(name, type, bytes)),
        () -> notices.add(ChatbotUtils.cmsText("UploadContentMismatchMessage", name)));
  }

  private boolean isWithinUploadLimits(long size) {
    return size <= MAX_FILE_SIZE
        && files.size() < MAX_FILES
        && totalSize() + size <= MAX_TOTAL_SIZE;
  }

  public void remove(String id) {
    files.stream().filter(file -> file.getId().equals(id)).findFirst().ifPresent(file -> {
      files.remove(file);
      file.release();
      clearNotices();
    });
  }

  public static String rejectedNotice(String fileName) {
    return ChatbotUtils.cmsText("UploadRejectedMessage", fileName, String.valueOf(MAX_FILES),
        ChatbotFileType.supportedTypes(), String.valueOf(MAX_FILE_SIZE_MB), String.valueOf(MAX_TOTAL_SIZE_MB));
  }

  private long totalSize() {
    return files.stream().mapToLong(ChatbotFile::getSize).sum();
  }

  private static String baseName(String fileName) {
    String name = fileName == null ? "" : fileName;
    return name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
  }
}
