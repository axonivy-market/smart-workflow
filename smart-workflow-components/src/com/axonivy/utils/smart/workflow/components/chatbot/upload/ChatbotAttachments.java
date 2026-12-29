package com.axonivy.utils.smart.workflow.components.chatbot.upload;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import org.apache.commons.io.FileUtils;
import org.apache.commons.io.FilenameUtils;

import com.axonivy.utils.smart.workflow.components.chatbot.utils.ChatbotUtils;
import com.axonivy.utils.smart.workflow.extraction.FileTypeDetector;
import com.axonivy.utils.smart.workflow.extraction.FileTypeDetector.FILE_TYPES;

public final class ChatbotAttachments implements Serializable {
  private static final long serialVersionUID = 1L;

  public static final int MAX_FILE_SIZE_MB = 5;
  public static final long MAX_FILE_SIZE = MAX_FILE_SIZE_MB * FileUtils.ONE_MB;
  public static final int MAX_TOTAL_SIZE_MB = 25;
  public static final long MAX_TOTAL_SIZE = MAX_TOTAL_SIZE_MB * FileUtils.ONE_MB;
  public static final int MAX_FILES = 10;
  private static final List<String> SUPPORTED_EXTENSIONS =
      List.of(FILE_TYPES.PDF, FILE_TYPES.PNG, FILE_TYPES.JPG, FILE_TYPES.JPEG);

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
    String name = FilenameUtils.getName(fileName);
    if (!isWithinUploadLimits(size) || !hasSupportedExtension(name)) {
      notices.add(rejectedNotice(name));
      return;
    }
    byte[] bytes = content.get();
    if (!isContentMatchingExtension(name, bytes)) {
      notices.add(ChatbotUtils.cmsText("UploadContentMismatchMessage", name));
      return;
    }
    files.add(new ChatbotFile(name, bytes));
  }

  private boolean isWithinUploadLimits(long size) {
    return size <= MAX_FILE_SIZE
        && files.size() < MAX_FILES
        && totalSize() + size <= MAX_TOTAL_SIZE;
  }

  public void remove(String id) {
    take(id).ifPresent(ChatbotFile::release);
  }

  public Optional<ChatbotFile> take(String id) {
    Optional<ChatbotFile> file = files.stream()
        .filter(attached -> attached.getId().equals(id))
        .findFirst();
    file.ifPresent(this::detach);
    return file;
  }

  public List<ChatbotFile> takeAll() {
    List<ChatbotFile> taken = List.copyOf(files);
    files.clear();
    clearNotices();
    return taken;
  }

  public void restore(ChatbotFile file) {
    files.add(file);
  }

  private static String rejectedNotice(String fileName) {
    return ChatbotUtils.cmsText("UploadRejectedMessage", fileName, String.valueOf(MAX_FILES),
        supportedTypes(), String.valueOf(MAX_FILE_SIZE_MB), String.valueOf(MAX_TOTAL_SIZE_MB));
  }

  private void detach(ChatbotFile file) {
    files.remove(file);
    clearNotices();
  }

  private long totalSize() {
    return files.stream().mapToLong(ChatbotFile::getSize).sum();
  }

  private static String supportedTypes() {
    return String.join(", ", SUPPORTED_EXTENSIONS).toUpperCase();
  }

  private static boolean hasSupportedExtension(String fileName) {
    return SUPPORTED_EXTENSIONS.contains(extension(fileName));
  }

  private static boolean isContentMatchingExtension(String fileName, byte[] content) {
    String extension = extension(fileName);
    String expected = FILE_TYPES.JPG.equals(extension) ? FILE_TYPES.JPEG : extension;
    return FileTypeDetector.detectExtension(content).filter(expected::equals).isPresent();
  }

  private static String extension(String fileName) {
    return FilenameUtils.getExtension(fileName).toLowerCase();
  }
}
