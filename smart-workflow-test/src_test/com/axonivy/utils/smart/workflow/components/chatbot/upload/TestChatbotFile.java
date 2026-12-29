package com.axonivy.utils.smart.workflow.components.chatbot.upload;

import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.PDF;
import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.PNG;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.io.IOException;

import org.junit.jupiter.api.Test;

import ch.ivyteam.ivy.environment.Ivy;
import ch.ivyteam.ivy.environment.IvyTest;
import ch.ivyteam.ivy.scripting.objects.File;
import ch.ivyteam.ivy.workflow.document.IDocument;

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
