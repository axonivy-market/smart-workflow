package com.axonivy.utils.smart.workflow.components.chatbot.upload;

import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.PDF;
import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.PNG;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import org.junit.jupiter.api.Test;

import ch.ivyteam.ivy.environment.Ivy;
import ch.ivyteam.ivy.environment.IvyTest;
import ch.ivyteam.ivy.workflow.document.IDocument;

@IvyTest
class TestIvyDocumentService {

  @Test
  void storeInCase_keepsFileInFolderOfTask_numbersSameName() {
    var contract = new ChatbotFile("contract.pdf", PDF);
    var sameName = new ChatbotFile("Contract.pdf", PNG);

    IvyDocumentService.storeInCase(contract);
    IvyDocumentService.storeInCase(sameName);
    contract.release();
    sameName.release();

    var folder = "Chat Upload/" + Ivy.wfTask().getId() + "/";
    assertThat(Ivy.wfCase().documents().getAll())
        .extracting(document -> document.getRelativePath().asString(), TestIvyDocumentService::contentOf)
        .containsExactlyInAnyOrder(
            tuple(folder + "contract.pdf", PDF),
            tuple(folder + "Contract (1).pdf", PNG));
  }

  private static byte[] contentOf(IDocument document) {
    return document.read().asBinary().toByteArray();
  }
}
