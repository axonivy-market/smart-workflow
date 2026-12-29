package com.axonivy.utils.smart.workflow.components.chatbot.upload;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import org.apache.commons.io.FilenameUtils;

import com.axonivy.utils.smart.workflow.components.chatbot.utils.ChatbotUtils;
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
    return size <= ChatbotConstant.MAX_FILE_SIZE
        && files.size() < ChatbotConstant.MAX_FILES
        && totalSize() + size <= ChatbotConstant.MAX_TOTAL_SIZE;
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
    return ChatbotUtils.cmsText("UploadRejectedMessage", fileName, String.valueOf(ChatbotConstant.MAX_FILES),
        supportedTypes(), String.valueOf(ChatbotConstant.MAX_FILE_SIZE_MB),
        String.valueOf(ChatbotConstant.MAX_TOTAL_SIZE_MB));
  }

  private void detach(ChatbotFile file) {
    files.remove(file);
    clearNotices();
  }

  private long totalSize() {
    return files.stream().mapToLong(ChatbotFile::getSize).sum();
  }

  private static String supportedTypes() {
    return String.join(", ", ChatbotConstant.SUPPORTED_EXTENSIONS).toUpperCase();
  }

  private static boolean hasSupportedExtension(String fileName) {
    return ChatbotConstant.SUPPORTED_EXTENSIONS.contains(extension(fileName));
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
