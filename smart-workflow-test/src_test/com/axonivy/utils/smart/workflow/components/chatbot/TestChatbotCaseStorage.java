package com.axonivy.utils.smart.workflow.components.chatbot;

import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.PDF;
import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.invoiceJson;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.primefaces.event.FilesUploadEvent;
import org.primefaces.model.file.UploadedFile;
import org.primefaces.model.file.UploadedFiles;

import com.axonivy.utils.smart.workflow.client.OpenAiTestClient;
import com.axonivy.utils.smart.workflow.components.chatbot.TestChatbotUpload.ChosenFile;
import com.axonivy.utils.smart.workflow.components.chatbot.bean.ChatbotBean;
import com.axonivy.utils.smart.workflow.components.chatbot.mock.ChatbotChat;
import com.axonivy.utils.smart.workflow.components.chatbot.mock.InvoiceForm;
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

  @Test
  void answer_storesFileInCase_onlyOnceItIsRead() {
    ChatbotChat.answering("not an invoice");
    upload("invoice.pdf", "neverRead.pdf");

    read("invoice.pdf");

    assertThat(bean.getError()).isNotNull();
    assertThat(Ivy.wfCase().documents().getAll()).isEmpty();

    ChatbotChat.answering(invoiceJson("INV-108"));
    upload("invoice.pdf");
    read("invoice.pdf");

    assertThat(bean.getError()).isNull();
    assertThat(Ivy.wfCase().documents().getAll())
        .extracting(document -> document.getRelativePath().asString())
        .containsExactly("Chat Upload/" + Ivy.wfTask().getId() + "/invoice.pdf");
  }

  private void upload(String... fileNames) {
    List<UploadedFile> files = Stream.of(fileNames)
        .<UploadedFile>map(name -> new ChosenFile(name, PDF.length, PDF))
        .toList();
    bean.uploadFiles(new FilesUploadEvent(new UIOutput(), new UploadedFiles(files)));
  }

  private void read(String fileName) {
    bean.getAttachments().stream()
        .filter(file -> file.getName().equals(fileName))
        .findFirst()
        .ifPresent(file -> bean.sendFile(file.getId()));
    bean.answer(null, null, form.expression("invoice"), null, null);
  }
}
