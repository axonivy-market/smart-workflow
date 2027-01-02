package com.axonivy.utils.smart.workflow.components.service;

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
  void storeInCaseFolder_keepsFileInFolderOfTask_numbersSameName() {
    IvyDocumentService.storeInCaseFolder(Ivy.wfCase(), "Contracts", "contract.pdf", PDF);
    IvyDocumentService.storeInCaseFolder(Ivy.wfCase(), "Contracts", "Contract.pdf", PNG);

    var folder = "Contracts/" + Ivy.wfTask().getId() + "/";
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
