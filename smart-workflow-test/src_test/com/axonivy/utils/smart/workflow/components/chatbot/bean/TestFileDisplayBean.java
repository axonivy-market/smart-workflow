package com.axonivy.utils.smart.workflow.components.chatbot.bean;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFileBatch.FileStatus;

class TestFileDisplayBean {

  private final FileDisplayBean bean = new FileDisplayBean();

  @ParameterizedTest
  @CsvSource({
      "INVOICE.PDF, ti ti-file-type-pdf, PDF",
      "invoice.pdf.png, ti ti-photo, PNG",
      "photo.jpg, ti ti-photo, JPG",
      "photo.jpeg, ti ti-photo, JPEG",
      "notes.txt, ti ti-file, TXT",
      "invoice, ti ti-file, ''"})
  void iconAndTypeLabel_followFileExtension(String fileName, String icon, String typeLabel) {
    assertThat(bean.icon(fileName)).isEqualTo(icon);
    assertThat(bean.typeLabel(fileName)).isEqualTo(typeLabel);
  }

  @ParameterizedTest
  @CsvSource({
      "0, 0 bytes",
      "1023, 1023 bytes",
      "1024, 1 KB",
      "250000, 244 KB",
      "1048576, 1 MB",
      "5767168, 5 MB"})
  void displaySize_usesTheUnitThatFits(long size, String expected) {
    assertThat(bean.displaySize(size)).isEqualTo(expected);
  }

  @Test
  void acceptedTypes_areExtensionsForFileDialog() {
    assertThat(bean.acceptedTypes()).isEqualTo(".pdf,.png,.jpg,.jpeg");
  }

  @ParameterizedTest
  @CsvSource({
      "WAITING, ti ti-file-type-pdf, ReadingWaiting",
      "READING, ti ti-loader-2, ReadingInProgress",
      "READ, ti ti-file-type-pdf, ReadingDone",
      "FAILED, ti ti-alert-circle, ReadingFailed"})
  void readingIconAndStatus_followStatus(FileStatus status, String icon, String cmsKey) {
    assertThat(bean.readingIcon("invoice.pdf", status)).isEqualTo(icon);
    assertThat(bean.readingStatusUri(status)).endsWith("/" + cmsKey);
  }
}
