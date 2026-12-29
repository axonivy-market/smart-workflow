package com.axonivy.utils.smart.workflow.components.chatbot.upload;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import org.apache.commons.io.FilenameUtils;

import com.axonivy.utils.smart.workflow.components.chatbot.message.ChatbotError;
import com.axonivy.utils.smart.workflow.components.constants.ChatbotConstant;
import com.axonivy.utils.smart.workflow.extraction.FileTypeDetector;
import com.axonivy.utils.smart.workflow.extraction.FileTypeDetector.FILE_TYPES;

public final class ChatbotAttachments implements Serializable {
  private static final long serialVersionUID = 1L;

  private final List<ChatbotFile> files = new ArrayList<>();
  private final List<String> notices = new ArrayList<>();

  public List<ChatbotFile> getFiles() {
    return files;
  }

  public List<String> getNotices() {
    return notices;
  }

  public void clearNotices() {
    notices.clear();
  }

  public void add(String fileName, long size, Supplier<byte[]> content) {
    String name = FilenameUtils.getName(fileName);
    String extension = FilenameUtils.getExtension(name).toLowerCase();
    if (!isWithinUploadLimits(size) || !ChatbotConstant.SUPPORTED_EXTENSIONS.contains(extension)) {
      notices.add(rejectedNotice(name));
      return;
    }
    byte[] bytes = content.get();
    if (!isContentMatchingExtension(extension, bytes)) {
      notices.add(ChatbotError.UPLOAD_CONTENT_MISMATCH.getMessage(name));
      return;
    }
    files.add(new ChatbotFile(name, bytes));
  }

  private boolean isWithinUploadLimits(long size) {
    long totalSize = files.stream().mapToLong(ChatbotFile::getSize).sum();
    return size <= ChatbotConstant.MAX_FILE_SIZE
        && files.size() < ChatbotConstant.MAX_FILES
        && totalSize + size <= ChatbotConstant.MAX_TOTAL_SIZE;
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

  public static String supportedTypes() {
    return String.join(", ", ChatbotConstant.SUPPORTED_EXTENSIONS).toUpperCase();
  }

  private static String rejectedNotice(String fileName) {
    return ChatbotError.UPLOAD_REJECTED.getMessage(fileName, ChatbotConstant.MAX_FILES, supportedTypes(),
        ChatbotConstant.MAX_FILE_SIZE_MB, ChatbotConstant.MAX_TOTAL_SIZE_MB);
  }

  private void detach(ChatbotFile file) {
    files.remove(file);
    clearNotices();
  }

  private static boolean isContentMatchingExtension(String extension, byte[] content) {
    String expected = FILE_TYPES.JPG.equals(extension) ? FILE_TYPES.JPEG : extension;
    return FileTypeDetector.detectExtension(content).filter(expected::equals).isPresent();
  }
}
