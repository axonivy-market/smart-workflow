package com.axonivy.utils.smart.workflow.components.chatbot.upload;

import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.PDF;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import ch.ivyteam.ivy.environment.IvyTest;
import ch.ivyteam.ivy.scripting.objects.File;

@IvyTest
class TestChatbotFile {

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
}
