package com.axonivy.utils.smart.workflow.components.chatbot.bean;

import org.apache.commons.io.FileUtils;
import org.apache.commons.io.FilenameUtils;

import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFileBatch.FileStatus;
import com.axonivy.utils.smart.workflow.components.constants.ChatbotConstant;
import com.axonivy.utils.smart.workflow.extraction.FileTypeDetector.FILE_TYPES;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Named;

@Named("fileDisplayBean")
@ApplicationScoped
public class FileDisplayBean {

  interface StatusUri {
    String WAITING = "/Dialogs/com/axonivy/utils/ai/components/Chatbot/ReadingWaiting";
    String READING = "/Dialogs/com/axonivy/utils/ai/components/Chatbot/ReadingInProgress";
    String READ = "/Dialogs/com/axonivy/utils/ai/components/Chatbot/ReadingDone";
    String FAILED = "/Dialogs/com/axonivy/utils/ai/components/Chatbot/ReadingFailed";
  }

  public String icon(String fileName) {
    return switch (FilenameUtils.getExtension(fileName).toLowerCase()) {
      case FILE_TYPES.PDF -> "ti ti-file-type-pdf";
      case FILE_TYPES.PNG, FILE_TYPES.JPG, FILE_TYPES.JPEG -> "ti ti-photo";
      default -> "ti ti-file";
    };
  }

  public String readingIcon(String fileName, FileStatus status) {
    return switch (status) {
      case READING -> "ti ti-loader-2";
      case FAILED -> "ti ti-alert-circle";
      case WAITING, READ -> icon(fileName);
    };
  }

  public String readingStatusUri(FileStatus status) {
    return switch (status) {
      case WAITING -> StatusUri.WAITING;
      case READING -> StatusUri.READING;
      case READ -> StatusUri.READ;
      case FAILED -> StatusUri.FAILED;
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
