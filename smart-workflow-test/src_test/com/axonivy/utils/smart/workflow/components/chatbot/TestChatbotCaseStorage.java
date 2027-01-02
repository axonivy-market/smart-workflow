package com.axonivy.utils.smart.workflow.components.chatbot;

import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.PDF;
import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.invoiceJson;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.primefaces.event.FilesUploadEvent;
import org.primefaces.model.file.UploadedFile;
import org.primefaces.model.file.UploadedFiles;

import com.axonivy.utils.smart.workflow.components.chatbot.mock.ChatbotChat;
import com.axonivy.utils.smart.workflow.components.chatbot.mock.ChosenFile;
import com.axonivy.utils.smart.workflow.components.chatbot.mock.RecordingChatbotBean;

import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.environment.Ivy;
import ch.ivyteam.ivy.environment.IvyTest;
import jakarta.faces.component.UIOutput;

@IvyTest(enableWebServer = true)
class TestChatbotCaseStorage {

  private final RecordingChatbotBean bean = new RecordingChatbotBean();

  @BeforeEach
  void setup(AppFixture fixture) {
    ChatbotChat.useMockAi(fixture, "chatbot-upload");
  }

  @AfterEach
  void deleteStoredFiles() {
    var documents = Ivy.wfCase().documents();
    documents.getAll().forEach(documents::delete);
  }

  @Test
  void readAll_storesEachFileOnceItIsRead_andNoFailedFile() {
    ChatbotChat.answering(invoiceJson("INV-1"), "not an invoice");
    upload("invoice.pdf", "failed.pdf");
    bean.readAllFiles();

    answer();

    assertThat(storedFiles()).containsExactly(folder() + "invoice.pdf");

    answer();

    assertThat(storedFiles()).containsExactly(folder() + "invoice.pdf");
  }

  private void upload(String... fileNames) {
    List<UploadedFile> files = Stream.of(fileNames)
        .<UploadedFile>map(name -> new ChosenFile(name, PDF.length, PDF))
        .toList();
    bean.uploadFiles(new FilesUploadEvent(new UIOutput(), new UploadedFiles(files)));
  }

  private void answer() {
    bean.answer(null, null, bean.form().expression("invoice"), null, null);
  }

  private static List<String> storedFiles() {
    return Ivy.wfCase().documents().getAll().stream()
        .map(document -> document.getRelativePath().asString())
        .toList();
  }

  private static String folder() {
    return "Chat Upload/" + Ivy.wfTask().getId() + "/";
  }
}
