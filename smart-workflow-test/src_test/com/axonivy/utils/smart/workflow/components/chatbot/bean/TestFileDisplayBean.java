package com.axonivy.utils.smart.workflow.components.chatbot.bean;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class TestFileDisplayBean {

  @ParameterizedTest
  @CsvSource({
      "INVOICE.PDF, ti ti-file-type-pdf",
      "invoice.pdf.png, ti ti-photo",
      "photo.jpg, ti ti-photo",
      "photo.jpeg, ti ti-photo",
      "notes.txt, ti ti-file",
      "invoice, ti ti-file"})
  void icon_followsFileExtension(String fileName, String icon) {
    assertThat(new FileDisplayBean().icon(fileName)).isEqualTo(icon);
  }

  @ParameterizedTest
  @CsvSource({
      "waiting, ti ti-file-type-pdf",
      "reading, ti ti-loader-2",
      "read, ti ti-file-type-pdf",
      "failed, ti ti-alert-circle"})
  void readingIcon_showsState_orFileType(String state, String icon) {
    assertThat(new FileDisplayBean().readingIcon("invoice.pdf", state)).isEqualTo(icon);
  }
}
