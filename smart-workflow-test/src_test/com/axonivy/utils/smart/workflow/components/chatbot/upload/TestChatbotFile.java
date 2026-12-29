package com.axonivy.utils.smart.workflow.components.chatbot.upload;

import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.JPEG;
import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.PDF;
import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.PNG;
import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.TEXT;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import ch.ivyteam.ivy.environment.IvyTest;
import ch.ivyteam.ivy.scripting.objects.File;

@IvyTest
class TestChatbotFile {

  @Test
  void type_supportedFormats_areKnownByTheirContent() {
    assertThat(ChatbotFileType.of("invoice.pdf", PDF)).contains(ChatbotFileType.PDF);
    assertThat(ChatbotFileType.of("scan.png", PNG)).contains(ChatbotFileType.PNG);
    assertThat(ChatbotFileType.of("photo.jpg", JPEG)).contains(ChatbotFileType.JPEG);
    assertThat(ChatbotFileType.of("photo.jpeg", JPEG)).contains(ChatbotFileType.JPEG);
    assertThat(ChatbotFileType.of("PHOTO.JPG", JPEG)).contains(ChatbotFileType.JPEG);
  }

  @Test
  void type_contentNotMatchingName_isUnknown() {
    assertThat(ChatbotFileType.of("scan.jpg", PNG)).isEmpty();
    assertThat(ChatbotFileType.of("scan.pdf", PNG)).isEmpty();
    assertThat(ChatbotFileType.of("photo.png", JPEG)).isEmpty();
    assertThat(ChatbotFileType.of("invoice.jpeg", PDF)).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"invoice.docx", "invoice.pdf.exe", "invoice", "pdf", ".", ""})
  void type_unsupportedExtension_isUnknown(String fileName) {
    assertThat(ChatbotFileType.of(fileName, PDF)).isEmpty();
  }

  @Test
  void type_unsupportedContent_isUnknown() {
    assertThat(ChatbotFileType.of("invoice.pdf", TEXT)).isEmpty();
    assertThat(ChatbotFileType.of("invoice.pdf", new byte[0])).isEmpty();
    assertThat(ChatbotFileType.of("invoice.pdf", null)).isEmpty();
    assertThat(ChatbotFileType.of(null, PDF)).isEmpty();
  }

  @Test
  void supportedTypes_listsEveryExtension() {
    assertThat(ChatbotFileType.supportedTypes()).isEqualTo("PDF, PNG, JPG, JPEG");
  }

  /** the download of a read file announces this type */
  @ParameterizedTest
  @EnumSource(ChatbotFileType.class)
  void mimeType_isTheStandardOne(ChatbotFileType type) {
    assertThat(type.getMimeType()).isIn("application/pdf", "image/png", "image/jpeg");
  }

  @ParameterizedTest
  @CsvSource({
      "0, 0 bytes",
      "1023, 1023 bytes",
      "1024, 1 KB",
      "250000, 244 KB",
      "1048576, 1 MB",
      "5767168, 5 MB"})
  void displaySize_usesTheUnitThatFits(int size, String expected) {
    var file = new ChatbotFile("invoice.pdf", ChatbotFileType.PDF, new byte[size]);

    assertThat(file.getSize()).isEqualTo(size);
    assertThat(file.getDisplaySize()).isEqualTo(expected);
  }

  @Test
  void file_showsTypeOfItsName_andIconOfItsContent() {
    var file = new ChatbotFile("Photo.JPG", ChatbotFileType.JPEG, JPEG);

    assertThat(file.getTypeLabel()).isEqualTo("JPG");
    assertThat(file.getIcon()).isEqualTo(ChatbotFileType.JPEG.getIcon());
    assertThat(new ChatbotFile("other.pdf", ChatbotFileType.PDF, PDF).getId()).isNotEqualTo(file.getId());
  }

  @Test
  void content_isStoredInTemporaryFile_untilReleased() throws IOException {
    var file = new ChatbotFile("invoice.pdf", ChatbotFileType.PDF, PDF);
    var stored = new File("chatbot/" + file.getId(), true).getJavaFile();

    assertThat(stored).hasBinaryContent(PDF);
    assertThat(file.getContent()).isEqualTo(PDF);

    file.release();

    assertThat(stored).doesNotExist();
    assertThat(file.getContent()).isNull();
    assertThat(file.getName()).isEqualTo("invoice.pdf");
    assertThat(file.getSize()).isEqualTo(PDF.length);
  }
}
