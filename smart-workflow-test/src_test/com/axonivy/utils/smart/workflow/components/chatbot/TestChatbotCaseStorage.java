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
import org.primefaces.model.file.UploadedFiles;

import com.axonivy.utils.smart.workflow.client.OpenAiTestClient;
import com.axonivy.utils.smart.workflow.components.chatbot.TestChatbotUpload.ChosenFile;
import com.axonivy.utils.smart.workflow.components.chatbot.bean.ChatbotBean;
import com.axonivy.utils.smart.workflow.components.chatbot.mock.ChatbotChat;
import com.axonivy.utils.smart.workflow.components.chatbot.mock.InvoiceForm;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFile;
import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiServiceConnector.OpenAiConf;

import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.ivy.environment.Ivy;
import ch.ivyteam.ivy.environment.IvyTest;
import jakarta.el.ELContext;
import jakarta.faces.component.UIOutput;

@IvyTest(enableWebServer = true)
class TestChatbotCaseStorage {

  private final InvoiceForm form = new InvoiceForm();
  private final ChatbotBean bean = new ChatbotBean() {
    @Override
    protected void reportToClient(String clientParam, Object value) {}

    @Override
    protected ELContext elContext() {
      return form.elContext();
    }
  };

  @BeforeEach
  void setup(AppFixture fixture) {
    fixture.var(OpenAiConf.BASE_URL, OpenAiTestClient.localMockApiUrl("chatbot-upload"));
    fixture.var(OpenAiConf.API_KEY, "");
  }

  @AfterEach
  void deleteStoredFiles() {
    var documents = Ivy.wfCase().documents();
    documents.getAll().forEach(documents::delete);
  }

  @Test
  void answer_storesFileInCase_onlyOnceItIsRead() {
    ChatbotChat.answering("not an invoice");
    attach("invoice.pdf", "neverRead.pdf");
    bean.sendFile(bean.getAttachments().getFirst().getId());

    read("");

    assertThat(bean.getError()).isNotNull();
    assertThat(storedFiles()).isEmpty();

    ChatbotChat.answering(invoiceJson("INV-108"));
    bean.retry();
    read("");

    assertThat(bean.getError()).isNull();
    assertThat(storedFiles()).containsExactly(folder() + "invoice.pdf");
  }

  @Test
  void readAll_storesFileReadTwiceOnlyOnce_andNoFailedFile() {
    var ai = ChatbotChat.answering(invoiceJson("ITEM-1"), "not an invoice", invoiceJson("ITEM-2"));
    attach("item.pdf", "failed.pdf");
    bean.sendAllFiles();

    read("items: ");
    read("items: ");
    read("items: Widget; ");
    read("items: Widget; ");

    assertThat(ai.requests()).as("item.pdf is read again with the changed instructions").hasSize(3);
    assertThat(bean.getAttachments()).extracting(ChatbotFile::getName).containsExactly("failed.pdf");
    assertThat(storedFiles()).containsExactly(folder() + "item.pdf");
  }

  private void attach(String... fileNames) {
    var files = Stream.of(fileNames).map(name -> new ChosenFile(name, PDF.length, PDF)).toArray(ChosenFile[]::new);
    bean.uploadFiles(new FilesUploadEvent(new UIOutput(), new UploadedFiles(List.of(files))));
  }

  private void read(String instructions) {
    bean.answer(null, null, form.expression("invoice"), instructions, null);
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
