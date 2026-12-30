package com.axonivy.utils.smart.workflow.components.chatbot.upload;

import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.PDF;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.axonivy.utils.smart.workflow.components.chatbot.message.FileResult;

import ch.ivyteam.ivy.environment.IvyTest;
import ch.ivyteam.ivy.scripting.objects.File;

@IvyTest
class TestChatbotFile {

  /** the download of a read file announces this type */
  @ParameterizedTest
  @CsvSource({
      "Invoice #5.PDF, application/pdf",
      "scan.png, image/png",
      "photo.jpg, image/jpeg",
      "photo.jpeg, image/jpeg"})
  void mimeType_followsFileExtension(String fileName, String mimeType) {
    var file = FileResult.read(new ChatbotFile(fileName, PDF), "");

    assertThat(file.getMimeType()).isEqualTo(mimeType);
  }

  @Test
  void content_isStoredInTemporaryFile_untilReleased() throws IOException {
    var file = new ChatbotFile("invoice.pdf", PDF);
    var stored = new File("chatbot/" + file.getId(), true).getJavaFile();

    assertThat(stored).hasBinaryContent(PDF);
    assertThat(file.getContent()).isEqualTo(PDF);
    assertThat(file.getSize()).isEqualTo(PDF.length);

    file.release();

    assertThat(stored).doesNotExist();
    assertThat(file.getContent()).isNull();
    assertThat(file.getName()).isEqualTo("invoice.pdf");
    assertThat(file.getSize()).isEqualTo(PDF.length);
  }
}
