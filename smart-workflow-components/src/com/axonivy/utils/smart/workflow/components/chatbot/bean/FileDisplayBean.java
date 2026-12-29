package com.axonivy.utils.smart.workflow.components.chatbot.bean;

import org.apache.commons.io.FileUtils;
import org.apache.commons.io.FilenameUtils;

import com.axonivy.utils.smart.workflow.components.constants.ChatbotConstant;
import com.axonivy.utils.smart.workflow.extraction.FileTypeDetector.FILE_TYPES;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Named;

@Named("fileDisplayBean")
@ApplicationScoped
public class FileDisplayBean {

  public String icon(String fileName) {
    return switch (FilenameUtils.getExtension(fileName).toLowerCase()) {
      case FILE_TYPES.PDF -> "ti ti-file-type-pdf";
      case FILE_TYPES.PNG, FILE_TYPES.JPG, FILE_TYPES.JPEG -> "ti ti-photo";
      default -> "ti ti-file";
    };
  }

  public String readingIcon(String fileName, String state) {
    return switch (state) {
      case "reading" -> "ti ti-loader-2";
      case "failed" -> "ti ti-alert-circle";
      default -> icon(fileName);
    };
  }

  public String typeLabel(String fileName) {
    return FilenameUtils.getExtension(fileName).toUpperCase();
  }

  public String displaySize(long size) {
    return FileUtils.byteCountToDisplaySize(size);
  }

  public String acceptedTypes() {
    return "." + String.join(",.", ChatbotConstant.SUPPORTED_EXTENSIONS);
  }
}
