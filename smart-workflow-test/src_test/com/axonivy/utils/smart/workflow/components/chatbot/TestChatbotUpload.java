package com.axonivy.utils.smart.workflow.components.chatbot;

import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.JPEG;
import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.PDF;
import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.PNG;
import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.TEXT;
import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.invoiceJson;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.primefaces.event.FilesUploadEvent;
import org.primefaces.model.file.UploadedFile;
import org.primefaces.model.file.UploadedFiles;

import com.axonivy.utils.ai.Invoice;
import com.axonivy.utils.ai.mock.MockOpenAI;
import com.axonivy.utils.smart.workflow.client.OpenAiTestClient;
import com.axonivy.utils.smart.workflow.components.chatbot.bean.ChatbotBean;
import com.axonivy.utils.smart.workflow.components.chatbot.bean.ChatbotBean.ClientFlag;
import com.axonivy.utils.smart.workflow.components.chatbot.extraction.DocumentExtractedEvent;
import com.axonivy.utils.smart.workflow.components.chatbot.message.MessageRole;
import com.axonivy.utils.smart.workflow.components.chatbot.message.ReadFile;
import com.axonivy.utils.smart.workflow.components.chatbot.message.SmartWorkflowMessage;
import com.axonivy.utils.smart.workflow.components.chatbot.mock.ChatbotChat;
import com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotAttachments;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFile;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFileType;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotReading.Item;
import com.axonivy.utils.smart.workflow.guardrails.GuardrailCollector;
import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiServiceConnector.OpenAiConf;

import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.test.RestResourceTest;
import jakarta.el.ELContext;
import jakarta.el.MethodExpression;
import jakarta.el.MethodInfo;
import jakarta.faces.component.UIOutput;
import jakarta.ws.rs.core.Response;
import tools.jackson.databind.json.JsonMapper;

@RestResourceTest
class TestChatbotUpload {

  private static final String INSTRUCTIONS = "totalAmount is the gross total including tax.";

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final Map<String, Boolean> flags = new HashMap<>();
  private final RecordingListener listener = new RecordingListener();
  private ChatbotBean bean;

  @BeforeEach
  void setup(AppFixture fixture) {
    fixture.var(OpenAiConf.BASE_URL, OpenAiTestClient.localMockApiUrl("chatbot-upload"));
    fixture.var(OpenAiConf.API_KEY, "");
    fixture.var(GuardrailCollector.DEFAULT_INPUT_GUARDRAILS, "");
    fixture.var(GuardrailCollector.DEFAULT_OUTPUT_GUARDRAILS, "");
    fixture.var("AI.CircuitBreaker.Enabled", "false");

    bean = new ChatbotBean() {
      @Override
      protected void report(String clientFlag, boolean value) {
        flags.put(clientFlag, value);
      }

      @Override
      protected ELContext elContext() {
        return null;
      }
    };
  }

  /* upload */

  @Test
  void upload_supportedFormats_areAttached() {
    upload(
        file("invoice.pdf", PDF),
        file("scan.png", PNG),
        file("photo.jpg", JPEG),
        file("PHOTO.JPEG", JPEG));

    assertThat(bean.getUploadNotices()).isEmpty();
    assertThat(bean.getAttachments())
        .extracting(ChatbotFile::getName, ChatbotFile::getTypeLabel)
        .containsExactly(
            tuple("invoice.pdf", "PDF"),
            tuple("scan.png", "PNG"),
            tuple("photo.jpg", "JPG"),
            tuple("PHOTO.JPEG", "JPEG"));
  }

  @Test
  void upload_unsupportedFormat_isRefusedWithNotice() {
    upload(
        file("notes.txt", TEXT),
        file("invoice.docx", PDF));

    assertThat(bean.getAttachments()).isEmpty();
    assertThat(bean.getUploadNotices()).hasSize(2)
        .allSatisfy(notice -> assertThat(notice).contains("PDF, PNG, JPG, JPEG"));
    assertThat(bean.getUploadNotices().getFirst()).contains("notes.txt");
  }

  @Test
  void upload_contentNotMatchingName_isRefusedWithNotice() {
    upload(
        file("scan.pdf", PNG),
        file("renamed.pdf", TEXT),
        file("empty.png", new byte[0]));

    assertThat(bean.getAttachments()).isEmpty();
    assertThat(bean.getUploadNotices()).hasSize(3)
        .allSatisfy(notice -> assertThat(notice).contains("match its file type"));
    assertThat(bean.getUploadNotices().getFirst()).contains("scan.pdf");
  }

  @Test
  void upload_tooLarge_isRefusedWithNotice() {
    upload(
        file("large.pdf", SampleDocuments.ofSize(ChatbotFileType.PDF, ChatbotAttachments.MAX_FILE_SIZE + 1)),
        file("fits.pdf", SampleDocuments.ofSize(ChatbotFileType.PDF, ChatbotAttachments.MAX_FILE_SIZE)));

    assertThat(bean.getAttachments()).extracting(ChatbotFile::getName).containsExactly("fits.pdf");
    assertThat(bean.getUploadNotices()).singleElement().asString()
        .contains("large.pdf")
        .contains("5 MB");
  }

  @Test
  void dropHint_namesTheFormatsAndTheSizeLimitOfAFile() {
    assertThat(bean.getDropHint())
        .as("shown while files are dragged over the chat")
        .isEqualTo("PDF, PNG, JPG, JPEG · up to 5 MB each");
  }

  @Test
  void upload_moreThanFitsInTotal_isRefusedWithNotice() {
    long filesThatFit = ChatbotAttachments.MAX_TOTAL_SIZE / ChatbotAttachments.MAX_FILE_SIZE;
    for (int i = 0; i < filesThatFit; i++) {
      upload(file("scan-" + i + ".pdf", SampleDocuments.ofSize(ChatbotFileType.PDF, ChatbotAttachments.MAX_FILE_SIZE)));
    }
    assertThat(bean.getUploadNotices()).isEmpty();

    upload(file("one-more.pdf", PDF));

    assertThat(bean.getAttachments()).hasSize((int) filesThatFit);
    assertThat(bean.getUploadNotices()).singleElement().asString()
        .contains("one-more.pdf")
        .contains("25 MB in total");

    bean.removeFile(bean.getAttachments().getFirst().getId());
    upload(file("one-more.pdf", PDF));

    assertThat(bean.getUploadNotices()).as("a removed file makes room").isEmpty();
    assertThat(bean.getAttachments()).hasSize((int) filesThatFit);
  }

  @Test
  void upload_moreFilesThanTheLimit_isRefusedWithNotice() {
    for (int i = 0; i <= ChatbotAttachments.MAX_FILES; i++) {
      upload(file("invoice-" + i + ".pdf", PDF));
    }

    assertThat(bean.getAttachments()).hasSize(ChatbotAttachments.MAX_FILES);
    assertThat(bean.getUploadNotices()).singleElement().asString()
        .contains("invoice-" + ChatbotAttachments.MAX_FILES + ".pdf");
  }

  @Test
  void uploadFiles_attachesChosenFiles_neverReadsOneItsNameOrSizeRulesOut() {
    var files = new UploadedFiles(List.of(
        new ChosenFile("invoice.pdf", PDF.length, PDF),
        new ChosenFile("large.pdf", ChatbotAttachments.MAX_FILE_SIZE + 1, null),
        new ChosenFile("notes.txt", ChatbotAttachments.MAX_FILE_SIZE, null)));
    upload(file("earlier.txt", TEXT));
    assertThat(bean.getUploadNotices()).hasSize(1);

    bean.uploadFiles(new FilesUploadEvent(new UIOutput(), files));

    assertThat(bean.getAttachments()).extracting(ChatbotFile::getName).containsExactly("invoice.pdf");
    assertThat(bean.getUploadNotices())
        .as("only the notices of this upload")
        .hasSize(2)
        .satisfiesExactly(
            tooLarge -> assertThat(tooLarge).contains("large.pdf").contains("5 MB"),
            unsupported -> assertThat(unsupported).contains("notes.txt"));
  }

  @Test
  void upload_fileNameWithPath_keepsOnlyTheName() {
    upload(file("C:\\fakepath\\invoice.pdf", PDF), file("/home/user/scan.png", PNG));

    assertThat(bean.getAttachments())
        .extracting(ChatbotFile::getName)
        .containsExactly("invoice.pdf", "scan.png");
  }

  @Test
  void removeFile_detachesOnlyThatFile() {
    upload(file("invoice.pdf", PDF), file("scan.png", PNG), file("notes.txt", TEXT));

    bean.removeFile(attachment("invoice.pdf").getId());

    assertThat(bean.getAttachments()).extracting(ChatbotFile::getName).containsExactly("scan.png");
    assertThat(bean.getUploadNotices()).isEmpty();
  }

  /* send */

  @Test
  void sendFile_showsFileAsUserMessage() {
    upload(file("invoice.pdf", PDF), file("scan.png", PNG));

    bean.sendFile(attachment("invoice.pdf").getId());

    assertThat(flags).containsEntry(ClientFlag.ACCEPTED, true);
    assertThat(bean.getAttachments()).extracting(ChatbotFile::getName).containsExactly("scan.png");
    var message = bean.getChatHistory().getLast();
    assertThat(message.isUser()).isTrue();
    assertThat(message.getFile().getName()).isEqualTo("invoice.pdf");
    assertThat(message.getFile().getTypeLabel()).isEqualTo("PDF");
  }

  @Test
  void sendFile_unknownFile_isRejected() {
    upload(file("invoice.pdf", PDF));

    bean.sendFile("unknown");

    assertThat(flags).containsEntry(ClientFlag.ACCEPTED, false);
    assertThat(bean.getChatHistory()).isEmpty();
    assertThat(bean.getAttachments()).hasSize(1);
  }

  @Test
  void sendAllFiles_withoutFiles_isRejected() {
    bean.sendAllFiles();

    assertThat(flags).containsEntry(ClientFlag.ACCEPTED, false);
    assertThat(bean.getChatHistory()).isEmpty();
  }

  /* read one file */

  @Test
  void answer_extractsFile_sendsObjectInEvent_reportsReadFile() {
    var ai = ChatbotChat.answering(invoiceJson("INV-101"));
    send("invoice.pdf", PDF);

    extract();

    assertThat(listener.events).singleElement().satisfies(event -> {
      assertThat(event.getFileName()).isEqualTo("invoice.pdf");
      assertThat(event.isReadAgain()).isFalse();
      Invoice invoice = event.getObject(Invoice.class);
      assertThat(invoice.getInvoiceNumber()).isEqualTo("INV-101");
      assertThat(invoice.getCustomerName()).isEqualTo("Acme Corp");
      assertThat(invoice.getTotalAmount()).isEqualTo(100.00);
      assertThat(invoice.getItems()).hasSize(1);
    });
    assertThat(bean.getError()).isNull();
    assertThat(flags).containsEntry(ClientFlag.EXTRACTED, true).doesNotContainKey(ClientFlag.NEXT_FILE_PENDING);
    assertThat(bean.getChatHistory())
        .extracting(SmartWorkflowMessage::getRole, SmartWorkflowMessage::getContent)
        .containsExactly(
            tuple(MessageRole.USER, "[uploaded document: invoice.pdf]"),
            tuple(MessageRole.AI, "Processed 1 file(s)\n• invoice.pdf"));
    assertThat(bean.getChatHistory().getFirst().getFile().getContent())
        .as("the upload is released after the extraction")
        .isNull();

    var report = bean.getChatHistory().getLast();
    assertThat(report.isFileReport()).isTrue();
    assertThat(report.getFailedFiles()).isEmpty();
    assertThat(report.getReadFiles()).singleElement().satisfies(read -> {
      assertThat(read.getName()).isEqualTo("invoice.pdf");
      assertThat(read.getExtractedData()).contains("\"invoiceNumber\"").contains("INV-101");
      assertThat(read.getContent()).as("kept for the download").isEqualTo(PDF);
    });

    assertThat(ai.requests()).hasSize(1);
    assertThat(ai.lastSystemMessage()).contains(INSTRUCTIONS);
    assertThat(ai.lastUserContent().toString())
        .as("the document itself is sent to the AI")
        .contains("data:application/pdf;base64,");
  }

  /**
   * The chatbot accepts a file by its own list of formats, Smart Workflow detects the format again when it builds
   * the request. A format they disagree on would be accepted and then left out of the request, without any error.
   */
  @ParameterizedTest
  @EnumSource(ChatbotFileType.class)
  void answer_everyAcceptedFormat_reachesTheAi(ChatbotFileType type) {
    var ai = ChatbotChat.answering(invoiceJson("INV-102"));

    for (String extension : type.getExtensions()) {
      String fileName = "document." + extension;
      send(fileName, SampleDocuments.of(type));
      assertThat(bean.getChatHistory().getLast().getFile().getType()).isEqualTo(type);
      extract();

      assertThat(bean.getError()).as(fileName).isNull();
      assertThat(ai.lastUserContent().toString())
          .as("the request for " + fileName + " contains the document, not its placeholder")
          .contains(";base64,")
          .doesNotContain("in.document");
    }
    assertThat(listener.events).hasSameSizeAs(type.getExtensions());
  }

  @Test
  void answer_classGivenByName_extractsFile() {
    ChatbotChat.answering(invoiceJson("INV-103"));
    send("scan.png", PNG);

    bean.answer(null, null, " com.axonivy.utils.ai.Invoice ", null, listener);

    assertThat(bean.getError()).isNull();
    assertThat(listener.events).singleElement()
        .satisfies(event -> assertThat(event.getObject()).isInstanceOf(Invoice.class));
  }

  @Test
  void answer_withoutListener_stillExtractsFile() {
    ChatbotChat.answering(invoiceJson("INV-104"));
    send("invoice.pdf", PDF);

    bean.answer(null, null, Invoice.class, null, null);

    assertThat(bean.getError()).isNull();
    assertThat(bean.getChatHistory().getLast().getReadFiles())
        .extracting(ReadFile::getName)
        .containsExactly("invoice.pdf");
  }

  /* failures the user can retry */

  @Test
  void answer_aiFailure_keepsFileForRetry_sendsNoEvent() {
    MockOpenAI.defineChat(_ -> Response.status(Response.Status.BAD_REQUEST).entity("{}").build());
    send("invoice.pdf", PDF);

    extract();

    assertThat(listener.events).isEmpty();
    assertThat(flags).doesNotContainKey(ClientFlag.EXTRACTED);
    assertThat(bean.getError().isRetryAllowed()).isTrue();
    assertThat(bean.getError().getContent()).contains("couldn't read invoice.pdf");
    assertThat(bean.getChatHistory()).hasSize(1);
    assertThat(bean.getChatHistory().getFirst().getFile().getContent()).isEqualTo(PDF);

    ChatbotChat.answering(invoiceJson("INV-105"));
    bean.retry();
    extract();

    assertThat(bean.getError()).isNull();
    assertThat(listener.events).singleElement()
        .satisfies(event -> assertThat(event.getObject(Invoice.class).getInvoiceNumber()).isEqualTo("INV-105"));
    assertThat(bean.getChatHistory()).hasSize(2);
  }

  @Test
  void answer_notTheExpectedData_keepsFileForRetry_sendsNoEvent() {
    ChatbotChat.answering("This is not an invoice.");
    send("invoice.pdf", PDF);

    extract();

    assertThat(listener.events).isEmpty();
    assertThat(bean.getError().isRetryAllowed()).isTrue();
    assertThat(bean.getError().getContent()).contains("couldn't read invoice.pdf");
    assertThat(bean.getChatHistory()).hasSize(1);
  }

  @Test
  void answer_inputGuardrail_blocksExtraction_sendsNoEvent(AppFixture fixture) {
    fixture.var(GuardrailCollector.DEFAULT_INPUT_GUARDRAILS, "DummyInputGuardrail");
    var ai = ChatbotChat.answering(invoiceJson("unused"));
    send("invoice.pdf", PDF);

    extract();

    assertThat(ai.requests()).isEmpty();
    assertThat(listener.events).isEmpty();
    assertThat(bean.getError().getContent())
        .contains("invoice.pdf")
        .contains("didn't pass a safety check");
    assertThat(bean.getError().isRetryAllowed())
        .as("unlike a question, a file cannot be rephrased, so it stays in the chat for a retry")
        .isTrue();
    assertThat(bean.getChatHistory()).hasSize(1);
    assertThat(bean.getChatHistory().getFirst().getFile().getContent()).isEqualTo(PDF);
    assertThat(bean.getUserMessage()).isNull();
  }

  @Test
  void answer_outputGuardrail_blocksExtraction_sendsNoEvent(AppFixture fixture) {
    fixture.var(GuardrailCollector.DEFAULT_OUTPUT_GUARDRAILS, "SensitiveDataOutputGuardrail");
    ChatbotChat.answering(invoiceJson("sk-proj-abcdefghijklmnopqrstuvwxyz123456"));
    send("invoice.pdf", PDF);

    extract();

    assertThat(listener.events).isEmpty();
    assertThat(bean.getError().isRetryAllowed()).isTrue();
    assertThat(bean.getError().getContent()).contains("invoice.pdf").contains("isn't used");
    assertThat(bean.getChatHistory()).hasSize(1);

    ChatbotChat.answering(invoiceJson("INV-106"));
    bean.retry();
    extract();

    assertThat(bean.getError()).isNull();
    assertThat(listener.events).hasSize(1);
  }

  @Test
  void answer_circuitBreaker_blocksExtraction_sendsNoEvent(AppFixture fixture) {
    fixture.var("AI.CircuitBreaker.Enabled", "true");
    var ai = ChatbotChat.answering(invoiceJson("unused"));
    send("invoice.pdf", PDF);

    extract();

    assertThat(ai.requests()).isEmpty();
    assertThat(listener.events).isEmpty();
    assertThat(bean.getError().isRetryAllowed()).isTrue();
    assertThat(bean.getError().getContent()).contains("switched off");
    assertThat(bean.getChatHistory()).hasSize(1);
  }

  /* failures no retry can repair: mistakes in the dialog that uses the chatbot */

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"com.acme.Missing", "  "})
  void answer_extractToIsNoClass_isNotBlamedOnTheAi_cannotBeRetried(String extractTo) {
    var ai = ChatbotChat.answering(invoiceJson("unused"));
    send("invoice.pdf", PDF);

    bean.answer(null, null, extractTo, null, listener);

    assertThat(ai.requests()).isEmpty();
    assertThat(listener.events).isEmpty();
    assertThat(bean.getError().getContent())
        .contains("invoice.pdf")
        .contains("isn't set up correctly")
        .doesNotContain("AI");
    assertThat(bean.getError().isRetryAllowed()).isFalse();
    assertThat(bean.getChatHistory().getFirst().getFile().getContent()).as("nothing is kept for a retry").isNull();

    bean.retry();
    bean.answer(null, null, extractTo, null, listener);

    assertThat(ai.requests()).isEmpty();
    assertThat(bean.getError().isRetryAllowed()).isFalse();
  }

  @Test
  void answer_extractToIsNeitherClassNorName_cannotBeRetried() {
    ChatbotChat.answering(invoiceJson("unused"));
    send("invoice.pdf", PDF);

    bean.answer(null, null, 42, null, listener);

    assertThat(bean.getError().getContent()).contains("isn't set up correctly");
    assertThat(bean.getError().isRetryAllowed()).isFalse();
  }

  @Test
  void answer_listenerFails_isNotBlamedOnTheAi_asksTheAiOnlyOnce() {
    var ai = ChatbotChat.answering(invoiceJson("INV-107"));
    listener.failure = new IllegalStateException("the host dialog failed");
    send("invoice.pdf", PDF);

    extract();

    assertThat(ai.requests()).hasSize(1);
    assertThat(bean.getError().getContent())
        .contains("invoice.pdf can't be used")
        .doesNotContain("AI");
    assertThat(bean.getError().isRetryAllowed()).isFalse();
    assertThat(flags).doesNotContainKey(ClientFlag.EXTRACTED);
    assertThat(bean.getChatHistory()).as("the chat does not say that the file was read").hasSize(1);
    assertThat(bean.getChatHistory().getFirst().getFile().getContent()).isNull();

    bean.retry();
    extract();

    assertThat(ai.requests()).as("the document is not sent to the AI again").hasSize(1);
    assertThat(bean.getError().isRetryAllowed()).isFalse();
  }

  /* read all */

  @Test
  void sendAllFiles_showsFilesInOneMessage_readsThemOneByOne() {
    var ai = ChatbotChat.answering(invoiceJson("INV-1"), invoiceJson("INV-2"), invoiceJson("INV-3"));
    upload(file("first.pdf", PDF), file("second.png", PNG), file("third.jpg", JPEG));

    bean.sendAllFiles();

    assertThat(flags).containsEntry(ClientFlag.ACCEPTED, true);
    assertThat(bean.getAttachments()).isEmpty();
    var files = bean.getChatHistory().getLast();
    assertThat(files.getContent()).isEqualTo("[uploaded documents: first.pdf, second.png, third.jpg]");
    assertThat(states(files)).containsExactly("reading", "waiting", "waiting");

    assertThat(extractWhileNextFileIsPending()).as("one answer per file, and one for the report").isEqualTo(4);

    assertThat(ai.requests()).hasSize(3);
    assertThat(flags).containsEntry(ClientFlag.READING_FINISHED, true);
    assertThat(bean.getError()).isNull();
    assertThat(states(files)).containsExactly("read", "read", "read");
    assertThat(listener.events)
        .extracting(DocumentExtractedEvent::getFileName, event -> event.getObject(Invoice.class).getInvoiceNumber(),
            DocumentExtractedEvent::isReadAgain)
        .containsExactly(
            tuple("first.pdf", "INV-1", false),
            tuple("second.png", "INV-2", false),
            tuple("third.jpg", "INV-3", false));
    assertThat(bean.getChatHistory())
        .extracting(SmartWorkflowMessage::getContent)
        .containsExactly(
            "[uploaded documents: first.pdf, second.png, third.jpg]",
            "Processed 3 file(s)\n• first.pdf\n• second.png\n• third.jpg");
    assertThat(bean.getChatHistory().getLast().getReadFiles())
        .extracting(ReadFile::getName)
        .containsExactly("first.pdf", "second.png", "third.jpg");
  }

  @Test
  void sendAllFiles_failedFile_isReported_staysAttachedForAnotherTry() {
    ChatbotChat.answering(invoiceJson("INV-1"), "not an invoice", invoiceJson("INV-3"));
    upload(file("first.pdf", PDF), file("second.png", PNG), file("third.jpg", JPEG));

    bean.sendAllFiles();
    assertThat(extractWhileNextFileIsPending()).as("a failure does not stop the others").isEqualTo(4);

    assertThat(bean.getError()).as("the report tells about the failure").isNull();
    assertThat(listener.events).extracting(DocumentExtractedEvent::getFileName).containsExactly("first.pdf", "third.jpg");
    var report = bean.getChatHistory().getLast();
    assertThat(report.getReadFiles()).extracting(ReadFile::getName).containsExactly("first.pdf", "third.jpg");
    assertThat(report.getFailedFiles()).singleElement().satisfies(failed -> {
      assertThat(failed.getName()).isEqualTo("second.png");
      assertThat(failed.getReason()).contains("couldn't read second.png");
      assertThat(failed.isDownloadable()).isTrue();
    });
    assertThat(report.getContent())
        .startsWith("Processed 2 file(s)\n• first.pdf\n• third.jpg\n\n")
        .contains("• second.png: The AI couldn't read second.png.");
    assertThat(bean.getAttachments()).extracting(ChatbotFile::getName).containsExactly("second.png");

    ChatbotChat.answering(invoiceJson("INV-2"));
    bean.sendFile(attachment("second.png").getId());
    extract();

    assertThat(bean.getError()).isNull();
    assertThat(listener.events)
        .extracting(DocumentExtractedEvent::getFileName)
        .containsExactly("first.pdf", "third.jpg", "second.png");
  }

  @Test
  void sendAllFiles_failureThatARetryCannotRepair_dropsTheFiles() {
    var ai = ChatbotChat.answering(invoiceJson("INV-1"));
    listener.failure = new IllegalStateException("the host dialog failed");
    upload(file("first.pdf", PDF), file("second.png", PNG));

    bean.sendAllFiles();
    extractWhileNextFileIsPending();

    assertThat(ai.requests()).hasSize(2);
    assertThat(bean.getError()).isNull();
    assertThat(bean.getChatHistory().getLast().getFailedFiles())
        .extracting(ReadFile::getName, failed -> failed.getReason().contains("can't be used"))
        .containsExactly(tuple("first.pdf", true), tuple("second.png", true));
    assertThat(bean.getAttachments()).isEmpty();
  }

  /**
   * The instructions of a host dialog can depend on what it received from earlier files, e.g. the names of the items
   * of an invoice. A file that was read before they changed is read once more, after the others.
   */
  @Test
  void sendAllFiles_instructionsChangedByALaterFile_readsTheEarlierFileAgain() {
    var ai = ChatbotChat.answering(invoiceJson("ITEM-1"), invoiceJson("INV-1"), invoiceJson("ITEM-2"));
    upload(file("item.pdf", PDF), file("invoice.pdf", PDF));
    bean.sendAllFiles();

    extract("items: ");
    extract("items: ");
    assertThat(flags).containsEntry(ClientFlag.NEXT_FILE_PENDING, true);
    extract("items: Widget; ");
    assertThat(flags).containsEntry(ClientFlag.NEXT_FILE_PENDING, true);
    assertThat(ai.lastSystemMessage()).contains("items: Widget; ");
    extract("items: Widget; ");

    assertThat(flags).containsEntry(ClientFlag.READING_FINISHED, true).doesNotContainKey(ClientFlag.NEXT_FILE_PENDING);
    assertThat(ai.requests()).hasSize(3);
    assertThat(listener.events)
        .extracting(DocumentExtractedEvent::getFileName, event -> event.getObject(Invoice.class).getInvoiceNumber(),
            DocumentExtractedEvent::isReadAgain)
        .containsExactly(
            tuple("item.pdf", "ITEM-1", false),
            tuple("invoice.pdf", "INV-1", false),
            tuple("item.pdf", "ITEM-2", true));
    assertThat(bean.getChatHistory().getLast().getReadFiles())
        .as("each file once, with the data of its last read")
        .extracting(ReadFile::getName, read -> read.getExtractedData().contains("ITEM-2"))
        .containsExactly(tuple("item.pdf", true), tuple("invoice.pdf", false));
  }

  @Test
  void sendAllFiles_whileReading_isRejected() {
    ChatbotChat.answering(invoiceJson("INV-1"));
    upload(file("first.pdf", PDF), file("second.png", PNG));
    bean.sendAllFiles();
    upload(file("third.jpg", JPEG));

    bean.sendAllFiles();

    assertThat(flags).containsEntry(ClientFlag.ACCEPTED, false);
    assertThat(bean.getAttachments()).extracting(ChatbotFile::getName).containsExactly("third.jpg");
    assertThat(bean.getChatHistory()).hasSize(1);
  }

  @Test
  void sendFile_extractsOnlyThatFile() {
    var ai = ChatbotChat.answering(invoiceJson("INV-1"));
    upload(file("first.pdf", PDF), file("second.png", PNG));

    bean.sendFile(attachment("second.png").getId());
    assertThat(extractWhileNextFileIsPending()).isEqualTo(1);

    assertThat(ai.requests()).hasSize(1);
    assertThat(listener.events).extracting(DocumentExtractedEvent::getFileName).containsExactly("second.png");
    assertThat(bean.getAttachments()).extracting(ChatbotFile::getName).containsExactly("first.pdf");
  }

  /* file details */

  @Test
  void openFile_showsAReadFile_offersItsDownload() throws Exception {
    ChatbotChat.answering(invoiceJson("INV-1"));
    send("invoice.pdf", PDF);
    extract();
    var read = bean.getChatHistory().getLast().getReadFiles().getFirst();

    bean.openFile(read.getId());

    assertThat(flags).containsEntry(ClientFlag.ACCEPTED, true);
    assertThat(bean.getOpenFile()).isSameAs(read);
    var download = bean.downloadOpenFile();
    assertThat(download.getName()).isEqualTo("invoice.pdf");
    assertThat(download.getContentType()).isEqualTo("application/pdf");
    try (var stream = download.getStream().get()) {
      assertThat(stream.readAllBytes()).isEqualTo(PDF);
    }
  }

  @Test
  void openFile_unknownFile_isRejected() {
    bean.openFile("unknown");

    assertThat(flags).containsEntry(ClientFlag.ACCEPTED, false);
    assertThat(bean.getOpenFile()).isNull();
    assertThat(bean.downloadOpenFile()).isNull();
  }

  /* chat and files */

  @Test
  void question_afterFile_knowsThatFileWasRead() {
    var ai = ChatbotChat.answering(invoiceJson("INV-1"), "It is in the form.");
    send("invoice.pdf", PDF);
    extract();

    bean.setUserMessage("Where is the data?");
    bean.sendMessage();
    extract();

    var query = JSON.readTree(ai.lastUserMessage());
    assertThat(query.get("latestUserMessage").asString()).isEqualTo("Where is the data?");
    assertThat(query.get("chatHistory"))
        .extracting(turn -> turn.get("content").asString())
        .containsExactly("[uploaded document: invoice.pdf]", "Processed 1 file(s)\n• invoice.pdf");
    assertThat(bean.getChatHistory().getLast().getContent()).isEqualTo("It is in the form.");
    assertThat(listener.events).hasSize(1);
  }

  @Test
  void question_afterFailedFile_dropsThatFile() {
    ChatbotChat.answering("not an invoice");
    send("invoice.pdf", PDF);
    extract();
    assertThat(bean.getError()).isNotNull();

    bean.setUserMessage("Hello");
    bean.sendMessage();

    assertThat(bean.getError()).isNull();
    assertThat(bean.getChatHistory().getFirst().getFile().getContent()).isNull();
  }

  @Test
  void newConversation_dropsFilesNoticesAndTheOpenFile() {
    var ai = ChatbotChat.answering(invoiceJson("INV-1"));
    send("invoice.pdf", PDF);
    extract();
    bean.openFile(bean.getChatHistory().getLast().getReadFiles().getFirst().getId());
    upload(file("first.pdf", PDF), file("second.png", PNG), file("notes.txt", TEXT));
    bean.sendAllFiles();

    bean.newConversation();
    extract();

    assertThat(bean.getAttachments()).isEmpty();
    assertThat(bean.getUploadNotices()).isEmpty();
    assertThat(bean.getChatHistory()).isEmpty();
    assertThat(bean.getOpenFile()).isNull();
    assertThat(ai.requests()).hasSize(1);
  }

  private void send(String fileName, byte[] content) {
    upload(file(fileName, content));
    bean.sendFile(attachment(fileName).getId());
  }

  private void upload(UploadedFile... files) {
    bean.uploadFiles(new FilesUploadEvent(new UIOutput(), new UploadedFiles(List.of(files))));
  }

  private static ChosenFile file(String name, byte[] content) {
    return new ChosenFile(name, content.length, content);
  }

  private ChatbotFile attachment(String fileName) {
    return bean.getAttachments().stream()
        .filter(file -> file.getName().equals(fileName))
        .findFirst()
        .orElseThrow();
  }

  private static List<String> states(SmartWorkflowMessage files) {
    return files.getReading().getItems().stream().map(Item::getState).toList();
  }

  private void extract() {
    extract(INSTRUCTIONS);
  }

  private void extract(String instructions) {
    flags.clear();
    bean.answer(null, null, Invoice.class, instructions, listener);
  }

  /**
   * Answers like chatbot.js does: again for as long as the bean reports that the next file is pending.
   *
   * @return the number of answer requests
   */
  private int extractWhileNextFileIsPending() {
    int answers = 0;
    do {
      extract();
      answers++;
    } while (Boolean.TRUE.equals(flags.get(ClientFlag.NEXT_FILE_PENDING)));
    return answers;
  }

  /** a file as the upload hands it over; one without content fails when it is read */
  private record ChosenFile(String name, long size, byte[] content) implements UploadedFile {

    @Override
    public String getFileName() {
      return name;
    }

    @Override
    public long getSize() {
      return size;
    }

    @Override
    public byte[] getContent() {
      if (content == null) {
        throw new IllegalStateException(name + " must not be read");
      }
      return content;
    }

    @Override
    public InputStream getInputStream() {
      return new ByteArrayInputStream(getContent());
    }

    @Override
    public String getContentType() {
      return "application/octet-stream";
    }

    @Override
    public String getWebkitRelativePath() {
      return null;
    }

    @Override
    public File write(String directoryPath) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void delete() {
      // nothing is stored
    }
  }

  /** stands for the method of the host dialog that the chatbot's extractListener names */
  private static class RecordingListener extends MethodExpression {
    private static final long serialVersionUID = 1L;

    private final transient List<DocumentExtractedEvent> events = new ArrayList<>();
    private RuntimeException failure;

    @Override
    public Object invoke(ELContext context, Object[] params) {
      if (failure != null) {
        throw failure;
      }
      events.add((DocumentExtractedEvent) params[0]);
      return null;
    }

    @Override
    public MethodInfo getMethodInfo(ELContext context) {
      return new MethodInfo("fillInvoice", void.class, new Class<?>[] {DocumentExtractedEvent.class});
    }

    @Override
    public String getExpressionString() {
      return "#{logic.fillInvoice}";
    }

    @Override
    public boolean isLiteralText() {
      return false;
    }

    @Override
    public boolean equals(Object other) {
      return other == this;
    }

    @Override
    public int hashCode() {
      return System.identityHashCode(this);
    }
  }
}
