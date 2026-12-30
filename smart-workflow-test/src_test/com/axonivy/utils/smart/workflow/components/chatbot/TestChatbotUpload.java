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
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.primefaces.event.FilesUploadEvent;
import org.primefaces.model.file.UploadedFile;
import org.primefaces.model.file.UploadedFiles;

import com.axonivy.utils.ai.Invoice;
import com.axonivy.utils.ai.mock.MockOpenAI;
import com.axonivy.utils.smart.workflow.client.OpenAiTestClient;
import com.axonivy.utils.smart.workflow.components.chatbot.bean.ChatbotBean;
import com.axonivy.utils.smart.workflow.components.chatbot.bean.ChatbotBean.ClientParam;
import com.axonivy.utils.smart.workflow.components.chatbot.message.MessageRole;
import com.axonivy.utils.smart.workflow.components.chatbot.message.SmartWorkflowMessage;
import com.axonivy.utils.smart.workflow.components.chatbot.mock.ChatbotChat;
import com.axonivy.utils.smart.workflow.components.chatbot.mock.InvoiceForm;
import com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFile;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFileBatch.BatchFile;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFileBatch.FileStatus;
import com.axonivy.utils.smart.workflow.components.constants.ChatbotConstant;
import com.axonivy.utils.smart.workflow.guardrails.GuardrailCollector;
import com.axonivy.utils.smart.workflow.model.openai.internal.OpenAiServiceConnector.OpenAiConf;

import ch.ivyteam.ivy.environment.AppFixture;
import ch.ivyteam.test.RestResourceTest;
import jakarta.el.ELContext;
import jakarta.el.MethodExpression;
import jakarta.el.MethodInfo;
import jakarta.faces.component.UIOutput;
import jakarta.ws.rs.core.Response;

@RestResourceTest
class TestChatbotUpload {

  private static final String UNSUPPORTED_TYPE = "PDF, PNG, JPG, JPEG";
  private static final String CONTENT_MISMATCH = "match its file type";
  private static final String CIRCUIT_BREAKER_ENABLED = "AI.CircuitBreaker.Enabled";
  private static final String INSTRUCTIONS = "totalAmount is the gross total including tax.";

  private final Map<String, Object> clientParams = new HashMap<>();
  private final InvoiceForm form = new InvoiceForm();
  private final RecordingListener listener = new RecordingListener(form);
  private ChatbotBean bean;

  @BeforeEach
  void setup(AppFixture fixture) {
    fixture.var(OpenAiConf.BASE_URL, OpenAiTestClient.localMockApiUrl("chatbot-upload"));
    fixture.var(OpenAiConf.API_KEY, "");
    fixture.var(GuardrailCollector.DEFAULT_INPUT_GUARDRAILS, "");
    fixture.var(GuardrailCollector.DEFAULT_OUTPUT_GUARDRAILS, "");
    fixture.var(CIRCUIT_BREAKER_ENABLED, "false");

    bean = new ChatbotBean() {
      @Override
      protected void reportToClient(String clientParam, Object value) {
        clientParams.put(clientParam, value);
      }

      @Override
      protected ELContext elContext() {
        return form.elContext();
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
        .extracting(ChatbotFile::getName)
        .containsExactly("invoice.pdf", "scan.png", "photo.jpg", "PHOTO.JPEG");
  }

  static Stream<Arguments> filesOfWrongType() {
    return Stream.of(
        Arguments.of("notes.txt", TEXT, UNSUPPORTED_TYPE),
        Arguments.of("invoice.pdf.exe", PDF, UNSUPPORTED_TYPE),
        Arguments.of("pdf", PDF, UNSUPPORTED_TYPE),
        Arguments.of("scan.pdf", PNG, CONTENT_MISMATCH),
        Arguments.of("photo.jpg", PNG, CONTENT_MISMATCH),
        Arguments.of("renamed.pdf", TEXT, CONTENT_MISMATCH),
        Arguments.of("empty.png", new byte[0], CONTENT_MISMATCH));
  }

  @ParameterizedTest
  @MethodSource("filesOfWrongType")
  void upload_wrongType_isRefusedWithNotice(String fileName, byte[] content, String reason) {
    upload(file(fileName, content));

    assertThat(bean.getAttachments()).isEmpty();
    assertThat(bean.getUploadNotices()).singleElement().asString()
        .contains(fileName)
        .contains(reason);
  }

  @Test
  void upload_tooLarge_isRefusedWithNotice() {
    upload(
        file("large.pdf", SampleDocuments.pdfOfSize(ChatbotConstant.MAX_FILE_SIZE + 1)),
        file("fits.pdf", SampleDocuments.pdfOfSize(ChatbotConstant.MAX_FILE_SIZE)));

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
    long filesThatFit = ChatbotConstant.MAX_TOTAL_SIZE / ChatbotConstant.MAX_FILE_SIZE;
    for (int i = 0; i < filesThatFit; i++) {
      upload(file("scan-" + i + ".pdf", SampleDocuments.pdfOfSize(ChatbotConstant.MAX_FILE_SIZE)));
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
    for (int i = 0; i <= ChatbotConstant.MAX_FILES; i++) {
      upload(file("invoice-" + i + ".pdf", PDF));
    }

    assertThat(bean.getAttachments()).hasSize(ChatbotConstant.MAX_FILES);
    assertThat(bean.getUploadNotices()).singleElement().asString()
        .contains("invoice-" + ChatbotConstant.MAX_FILES + ".pdf");
  }

  @Test
  void uploadFiles_attachesChosenFiles_neverReadsOneItsNameOrSizeRulesOut() {
    var files = new UploadedFiles(List.of(
        new ChosenFile("invoice.pdf", PDF.length, PDF),
        new ChosenFile("large.pdf", ChatbotConstant.MAX_FILE_SIZE + 1, null),
        new ChosenFile("notes.txt", ChatbotConstant.MAX_FILE_SIZE, null)));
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
  void removeFile_detachesOnlyThatFile() throws IOException {
    upload(file("invoice.pdf", PDF), file("scan.png", PNG), file("notes.txt", TEXT));

    String removedId = attachment("invoice.pdf").getId();
    bean.removeFile(removedId);

    assertThat(bean.getAttachments()).extracting(ChatbotFile::getName).containsExactly("scan.png");
    assertThat(bean.getUploadNotices()).isEmpty();
    assertThat(new ch.ivyteam.ivy.scripting.objects.File("chatbot/" + removedId, true).getJavaFile()).doesNotExist();
  }

  /* send */

  @Test
  void sendFile_showsFileAsUserMessage() {
    upload(file("invoice.pdf", PDF), file("scan.png", PNG));

    bean.sendFile(attachment("invoice.pdf").getId());

    assertThat(clientParams).containsEntry(ClientParam.ACCEPTED, true);
    assertThat(bean.getAttachments()).extracting(ChatbotFile::getName).containsExactly("scan.png");
    var message = bean.getChatHistory().getLast();
    assertThat(message.isUser()).isTrue();
    assertThat(message.getFile().getName()).isEqualTo("invoice.pdf");
  }

  @Test
  void sendFile_unknownFile_isRejected() {
    upload(file("invoice.pdf", PDF));

    bean.sendFile("unknown");

    assertThat(clientParams).containsEntry(ClientParam.ACCEPTED, false);
    assertThat(bean.getChatHistory()).isEmpty();
    assertThat(bean.getAttachments()).hasSize(1);
  }

  @Test
  void sendAllFiles_withoutFiles_isRejected() {
    bean.sendAllFiles();

    assertThat(clientParams).containsEntry(ClientParam.ACCEPTED, false);
    assertThat(bean.getChatHistory()).isEmpty();
  }

  /* read one file */

  @Test
  void answer_extractsFile_fillsForm_callsListener_reportsReadFile() {
    var ai = ChatbotChat.answering(invoiceJson("INV-101"));
    send("invoice.pdf", PDF);

    extract();

    Invoice invoice = form.getInvoice();
    assertThat(invoice.getInvoiceNumber()).isEqualTo("INV-101");
    assertThat(invoice.getCustomerName()).isEqualTo("Acme Corp");
    assertThat(invoice.getTotalAmount()).isEqualTo(100.00);
    assertThat(invoice.getItems()).hasSize(1);
    assertThat(listener.invoices).as("the form is filled before the listener is called").containsExactly(invoice);
    assertThat(bean.getError()).isNull();
    assertThat(clientParams)
        .containsEntry(ClientParam.EXTRACTED, true)
        .doesNotContainKey(ClientParam.NEXT_FILE_PENDING);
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
    assertThat(report.getBatch().getFailedFiles()).isEmpty();
    assertThat(report.getBatch().getReadFiles()).singleElement().satisfies(read -> {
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
  @MethodSource("acceptedFormats")
  void answer_everyAcceptedFormat_reachesTheAi(String fileName, byte[] content) {
    var ai = ChatbotChat.answering(invoiceJson("INV-102"));
    send(fileName, content);

    extract();

    assertThat(bean.getError()).isNull();
    assertThat(ai.lastUserContent().toString())
        .as("the request contains the document, not its placeholder")
        .contains(";base64,")
        .doesNotContain("in.document");
    assertThat(listener.invoices).hasSize(1);
  }

  static Stream<Arguments> acceptedFormats() {
    return Stream.of(
        Arguments.of("document.pdf", PDF),
        Arguments.of("document.png", PNG),
        Arguments.of("document.jpg", JPEG),
        Arguments.of("document.jpeg", JPEG));
  }

  @Test
  void answer_withoutListener_fillsForm() {
    ChatbotChat.answering(invoiceJson("INV-104"));
    send("invoice.pdf", PDF);

    bean.answer(null, null, form.expression("invoice"), null, null);

    assertThat(bean.getError()).isNull();
    assertThat(form.getInvoice().getInvoiceNumber()).isEqualTo("INV-104");
    assertThat(bean.getChatHistory().getLast().getBatch().getReadFiles())
        .extracting(BatchFile::getName)
        .containsExactly("invoice.pdf");
  }

  /* failures */

  static Stream<Arguments> extractionFailures() {
    Runnable serviceError = () -> MockOpenAI.defineChat(_ -> Response.status(Response.Status.BAD_REQUEST).entity("{}").build());
    Runnable wrongData = () -> ChatbotChat.answering("This is not an invoice.");
    Runnable invoice = () -> ChatbotChat.answering(invoiceJson("unused"));
    return Stream.of(
        Arguments.of(CIRCUIT_BREAKER_ENABLED, "false", serviceError, "couldn't read invoice.pdf"),
        Arguments.of(CIRCUIT_BREAKER_ENABLED, "false", wrongData, "couldn't read invoice.pdf"),
        Arguments.of(CIRCUIT_BREAKER_ENABLED, "true", invoice, "switched off"),
        Arguments.of(GuardrailCollector.DEFAULT_INPUT_GUARDRAILS, "DummyInputGuardrail", invoice,
            "invoice.pdf didn't pass a safety check"));
  }

  @ParameterizedTest
  @MethodSource("extractionFailures")
  void answer_extractionFails_dropsFile_doesNotCallListener(String variable, String value, Runnable ai, String message,
      AppFixture fixture) {
    fixture.var(variable, value);
    ai.run();
    send("invoice.pdf", PDF);

    extract();

    assertFileDropped();
    assertThat(bean.getError().getContent()).contains(message);
    assertThat(listener.invoices).isEmpty();
    assertThat(bean.getUserMessage()).as("only a question goes back into the message box").isNull();
  }

  @ParameterizedTest
  @ValueSource(strings = {"missing", "readOnlyInvoice"})
  void answer_propertyCannotBeSet_isNotBlamedOnTheAi(String property) {
    var ai = ChatbotChat.answering(invoiceJson("unused"));
    send("invoice.pdf", PDF);

    bean.answer(null, null, form.expression(property), null, listener);

    assertFileDropped();
    assertThat(ai.requests()).isEmpty();
    assertThat(listener.invoices).isEmpty();
    assertThat(bean.getError().getContent())
        .contains("invoice.pdf")
        .contains("isn't set up correctly")
        .doesNotContain("AI");
  }

  @Test
  void answer_listenerFails_isNotBlamedOnTheAi() {
    ChatbotChat.answering(invoiceJson("INV-107"));
    listener.failure = new IllegalStateException("the host dialog failed");
    send("invoice.pdf", PDF);

    extract();

    assertFileDropped();
    assertThat(bean.getError().getContent())
        .contains("invoice.pdf can't be used")
        .doesNotContain("AI");
  }

  private void assertFileDropped() {
    assertThat(bean.getError().isRetryAllowed()).isFalse();
    assertThat(clientParams).doesNotContainKey(ClientParam.EXTRACTED);
    assertThat(bean.getChatHistory()).as("the chat does not say that the file was read").hasSize(1);
    assertThat(bean.getChatHistory().getFirst().getFile().getContent()).isNull();
  }

  /* read all */

  @Test
  void sendAllFiles_showsFilesInOneMessage_readsThemOneByOne() {
    var ai = ChatbotChat.answering(invoiceJson("INV-1"), invoiceJson("INV-2"), invoiceJson("INV-3"));
    upload(file("first.pdf", PDF), file("second.png", PNG), file("third.jpg", JPEG));

    bean.sendAllFiles();

    assertThat(clientParams).containsEntry(ClientParam.ACCEPTED, true);
    assertThat(bean.getAttachments()).isEmpty();
    var files = bean.getChatHistory().getLast();
    assertThat(files.getContent()).isEqualTo("[uploaded documents: first.pdf, second.png, third.jpg]");
    assertThat(statuses(files)).containsExactly(FileStatus.READING, FileStatus.WAITING, FileStatus.WAITING);

    assertThat(extractWhileNextFileIsPending()).as("one answer per file").isEqualTo(3);

    assertThat(ai.requests()).hasSize(3);
    assertThat(clientParams).containsEntry(ClientParam.READING_FINISHED, true);
    assertThat(bean.getError()).isNull();
    assertThat(statuses(files)).containsExactly(FileStatus.READ, FileStatus.READ, FileStatus.READ);
    assertThat(listener.invoices).extracting(Invoice::getInvoiceNumber).containsExactly("INV-1", "INV-2", "INV-3");
    assertThat(bean.getChatHistory())
        .extracting(SmartWorkflowMessage::getContent)
        .containsExactly(
            "[uploaded documents: first.pdf, second.png, third.jpg]",
            "Processed 3 file(s)\n• first.pdf\n• second.png\n• third.jpg");
    assertThat(bean.getChatHistory().getLast().getBatch().getReadFiles())
        .extracting(BatchFile::getName)
        .containsExactly("first.pdf", "second.png", "third.jpg");
  }

  @Test
  void sendAllFiles_failedFile_isReportedAndDropped() {
    ChatbotChat.answering(invoiceJson("INV-1"), "not an invoice", invoiceJson("INV-3"));
    upload(file("first.pdf", PDF), file("second.png", PNG), file("third.jpg", JPEG));

    bean.sendAllFiles();
    assertThat(extractWhileNextFileIsPending()).as("a failure does not stop the others").isEqualTo(3);

    assertThat(bean.getError()).as("the report tells about the failure").isNull();
    assertThat(listener.invoices).extracting(Invoice::getInvoiceNumber).containsExactly("INV-1", "INV-3");
    var report = bean.getChatHistory().getLast();
    assertThat(report.getBatch().getReadFiles()).extracting(BatchFile::getName).containsExactly("first.pdf", "third.jpg");
    assertThat(report.getBatch().getFailedFiles()).singleElement().satisfies(failed -> {
      assertThat(failed.getName()).isEqualTo("second.png");
      assertThat(failed.getReason()).contains("couldn't read second.png");
      assertThat(failed.isDownloadable()).isTrue();
    });
    assertThat(report.getContent())
        .startsWith("Processed 2 file(s)\n• first.pdf\n• third.jpg\n\n")
        .contains("• second.png: The AI couldn't read second.png.");
    assertThat(bean.getAttachments()).isEmpty();
  }

  @Test
  void sendAllFiles_whileReading_isRejected() {
    ChatbotChat.answering(invoiceJson("INV-1"));
    upload(file("first.pdf", PDF), file("second.png", PNG));
    bean.sendAllFiles();
    upload(file("third.jpg", JPEG));

    bean.sendAllFiles();

    assertThat(clientParams).containsEntry(ClientParam.ACCEPTED, false);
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
    assertThat(bean.getChatHistory().getLast().getBatch().getReadFiles())
        .extracting(BatchFile::getName)
        .containsExactly("second.png");
    assertThat(bean.getAttachments()).extracting(ChatbotFile::getName).containsExactly("first.pdf");
  }

  /* file details */

  @Test
  void openFile_showsAReadFile_offersItsDownload() throws Exception {
    ChatbotChat.answering(invoiceJson("INV-1"));
    send("invoice.pdf", PDF);
    extract();
    var read = bean.getChatHistory().getLast().getBatch().getReadFiles().getFirst();

    bean.openFile(read.getId());

    assertThat(clientParams).containsEntry(ClientParam.ACCEPTED, true);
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

    assertThat(clientParams).containsEntry(ClientParam.ACCEPTED, false);
    assertThat(bean.getOpenFile()).isNull();
    assertThat(bean.downloadOpenFile()).isNull();
  }

  /* chat and files */

  @Test
  void question_afterFile_isAnsweredByChatAgent() {
    ChatbotChat.answering(invoiceJson("INV-1"), "It is in the form.");
    send("invoice.pdf", PDF);
    extract();

    bean.setUserMessage("Where is the data?");
    bean.sendMessage();
    extract();

    assertThat(bean.getChatHistory().getLast().getContent()).isEqualTo("It is in the form.");
    assertThat(listener.invoices).hasSize(1);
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

  private static List<FileStatus> statuses(SmartWorkflowMessage files) {
    return files.getBatch().getFiles().stream().map(BatchFile::getStatus).toList();
  }

  private void extract() {
    clientParams.clear();
    bean.answer(null, null, form.expression("invoice"), INSTRUCTIONS, listener);
  }

  private int extractWhileNextFileIsPending() {
    int answers = 0;
    do {
      extract();
      answers++;
    } while (Boolean.TRUE.equals(clientParams.get(ClientParam.NEXT_FILE_PENDING)));
    return answers;
  }

  /** a file as the upload hands it over; one without content fails when it is read */
  record ChosenFile(String name, long size, byte[] content) implements UploadedFile {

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

    private final transient InvoiceForm form;
    private final transient List<Invoice> invoices = new ArrayList<>();
    private RuntimeException failure;

    RecordingListener(InvoiceForm form) {
      this.form = form;
    }

    @Override
    public Object invoke(ELContext context, Object[] params) {
      if (failure != null) {
        throw failure;
      }
      invoices.add(form.getInvoice());
      return null;
    }

    @Override
    public MethodInfo getMethodInfo(ELContext context) {
      return new MethodInfo("fillInvoice", void.class, new Class<?>[0]);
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
