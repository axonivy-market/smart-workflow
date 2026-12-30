package com.axonivy.utils.smart.workflow.components.chatbot;

import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.PDF;
import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.invoiceJson;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.primefaces.event.FilesUploadEvent;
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
    bean.uploadFiles(new FilesUploadEvent(new UIOutput(), new UploadedFiles(List.of(
        new ChosenFile("invoice.pdf", PDF.length, PDF),
        new ChosenFile("neverRead.pdf", PDF.length, PDF)))));
    bean.sendFile(bean.getAttachments().getFirst().getId());

    read();

    assertThat(bean.getError()).isNotNull();
    assertThat(Ivy.wfCase().documents().getAll()).isEmpty();

    ChatbotChat.answering(invoiceJson("INV-108"));
    bean.retry();
    read();

    assertThat(bean.getError()).isNull();
    assertThat(Ivy.wfCase().documents().getAll())
        .extracting(document -> document.getRelativePath().asString())
        .containsExactly("Chat Upload/" + Ivy.wfTask().getId() + "/invoice.pdf");
  }

  private void read() {
    bean.answer(null, null, form.expression("invoice"), null, null);
  }
}
