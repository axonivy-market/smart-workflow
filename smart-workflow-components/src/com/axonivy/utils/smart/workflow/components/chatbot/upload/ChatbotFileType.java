package com.axonivy.utils.smart.workflow.components.chatbot.upload;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

import com.axonivy.utils.smart.workflow.extraction.FileTypeDetector;

public enum ChatbotFileType {
  PDF("ti ti-file-type-pdf", "application/pdf", "pdf"),
  PNG("ti ti-photo", "image/png", "png"),
  JPEG("ti ti-photo", "image/jpeg", "jpg", "jpeg");

  private final String icon;
  private final String mimeType;
  private final List<String> extensions;

  ChatbotFileType(String icon, String mimeType, String... extensions) {
    this.icon = icon;
    this.mimeType = mimeType;
    this.extensions = List.of(extensions);
  }

  public String getIcon() {
    return icon;
  }

  public String getMimeType() {
    return mimeType;
  }

  public List<String> getExtensions() {
    return extensions;
  }

  public static Optional<ChatbotFileType> of(String fileName, byte[] content) {
    if (content == null) {
      return Optional.empty();
    }
    Optional<ChatbotFileType> detected = FileTypeDetector.detectExtension(content).flatMap(ChatbotFileType::ofExtension);
    return ofExtension(extension(fileName)).filter(type -> detected.equals(Optional.of(type)));
  }

  public static String extension(String fileName) {
    if (fileName == null) {
      return "";
    }
    int dot = fileName.lastIndexOf('.');
    return dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
  }

  public static boolean hasSupportedExtension(String fileName) {
    return ofExtension(extension(fileName)).isPresent();
  }

  public static String supportedTypes() {
    return Arrays.stream(values())
        .flatMap(type -> type.extensions.stream())
        .map(extension -> extension.toUpperCase(Locale.ROOT))
        .collect(Collectors.joining(", "));
  }

  private static Optional<ChatbotFileType> ofExtension(String extension) {
    return Arrays.stream(values())
        .filter(type -> type.extensions.contains(extension))
        .findFirst();
  }
}
