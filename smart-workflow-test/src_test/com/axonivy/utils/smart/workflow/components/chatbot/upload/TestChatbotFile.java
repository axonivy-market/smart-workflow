package com.axonivy.utils.smart.workflow.components.chatbot.upload;

import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.PDF;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;

import org.junit.jupiter.api.Test;

import ch.ivyteam.ivy.environment.IvyTest;
import ch.ivyteam.ivy.scripting.objects.File;

@IvyTest
class TestChatbotFile {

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
