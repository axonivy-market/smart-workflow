package com.axonivy.utils.smart.workflow.components.chatbot.upload;

import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.PDF;
import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.PNG;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.io.IOException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.axonivy.utils.smart.workflow.components.chatbot.message.ReadFile;

import ch.ivyteam.ivy.environment.Ivy;
import ch.ivyteam.ivy.environment.IvyTest;
import ch.ivyteam.ivy.scripting.objects.File;
import ch.ivyteam.ivy.workflow.document.IDocument;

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
    var file = ReadFile.read(new ChatbotFile(fileName, PDF), "");

    assertThat(file.getMimeType()).isEqualTo(mimeType);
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
    var file = new ChatbotFile("invoice.pdf", new byte[size]);

    assertThat(file.getSize()).isEqualTo(size);
    assertThat(file.getDisplaySize()).isEqualTo(expected);
  }

  @Test
  void content_isStoredInTemporaryFile_untilReleased() throws IOException {
    var file = new ChatbotFile("invoice.pdf", PDF);
    var stored = new File("chatbot/" + file.getId(), true).getJavaFile();

    assertThat(stored).hasBinaryContent(PDF);
    assertThat(file.getContent()).isEqualTo(PDF);

    file.release();

    assertThat(stored).doesNotExist();
    assertThat(file.getContent()).isNull();
    assertThat(file.getName()).isEqualTo("invoice.pdf");
    assertThat(file.getSize()).isEqualTo(PDF.length);
  }

  @Test
  void storeInCase_keepsFileInFolderOfTask_numbersSameName() {
    var contract = new ChatbotFile("contract.pdf", PDF);
    var sameName = new ChatbotFile("Contract.pdf", PNG);

    contract.storeInCase();
    sameName.storeInCase();
    contract.release();
    sameName.release();

    var folder = "Chat Upload/" + Ivy.wfTask().getId() + "/";
    assertThat(Ivy.wfCase().documents().getAll())
        .extracting(document -> document.getRelativePath().asString(), TestChatbotFile::contentOf)
        .containsExactlyInAnyOrder(
            tuple(folder + "contract.pdf", PDF),
            tuple(folder + "Contract (1).pdf", PNG));
  }

  private static byte[] contentOf(IDocument document) {
    return document.read().asBinary().toByteArray();
  }
}
