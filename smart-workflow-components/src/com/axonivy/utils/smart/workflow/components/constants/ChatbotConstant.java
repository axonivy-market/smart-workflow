package com.axonivy.utils.smart.workflow.components.constants;

import java.util.List;

import org.apache.commons.io.FileUtils;

import com.axonivy.utils.smart.workflow.extraction.FileTypeDetector.FILE_TYPES;

public interface ChatbotConstant {
  int MAX_MESSAGE_LENGTH = 2000;

  int MAX_FILE_SIZE_MB = 5;
  long MAX_FILE_SIZE = MAX_FILE_SIZE_MB * FileUtils.ONE_MB;
  int MAX_TOTAL_SIZE_MB = 25;
  long MAX_TOTAL_SIZE = MAX_TOTAL_SIZE_MB * FileUtils.ONE_MB;
  int MAX_FILES = 10;
  List<String> SUPPORTED_EXTENSIONS = List.of(FILE_TYPES.PDF, FILE_TYPES.PNG, FILE_TYPES.JPG, FILE_TYPES.JPEG);
  String UPLOAD_FOLDER = "Chat Upload";
}
