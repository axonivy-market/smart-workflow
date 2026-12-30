package com.axonivy.utils.smart.workflow.demo.webtest;

import static com.axonivy.utils.smart.workflow.demo.webtest.mock.WebTestMockRule.always;
import static com.axonivy.utils.smart.workflow.demo.webtest.mock.WebTestMockRule.whenRequestContains;
import static com.codeborne.selenide.ClickOptions.usingJavaScript;
import static com.codeborne.selenide.CollectionCondition.allMatch;
import static com.codeborne.selenide.CollectionCondition.size;
import static com.codeborne.selenide.CollectionCondition.sizeGreaterThan;
import static com.codeborne.selenide.CollectionCondition.texts;
import static com.codeborne.selenide.Condition.cssClass;
import static com.codeborne.selenide.Condition.disabled;
import static com.codeborne.selenide.Condition.enabled;
import static com.codeborne.selenide.Condition.exactValue;
import static com.codeborne.selenide.Condition.exist;
import static com.codeborne.selenide.Condition.text;
import static com.codeborne.selenide.Condition.value;
import static com.codeborne.selenide.Condition.visible;
import static com.codeborne.selenide.Selenide.$;
import static com.codeborne.selenide.Selenide.$$;
import static com.codeborne.selenide.Selenide.executeJavaScript;
import static com.codeborne.selenide.Selenide.open;
import static com.codeborne.selenide.Selenide.sleep;
import static com.codeborne.selenide.SetValueOptions.withDate;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import com.axonivy.ivy.webtest.IvyWebTest;
import com.axonivy.ivy.webtest.engine.EngineUrl;
import com.axonivy.ivy.webtest.engine.WebAppFixture;
import com.axonivy.utils.smart.workflow.demo.webtest.fixture.MockAiFixture;
import com.axonivy.utils.smart.workflow.demo.webtest.mock.WebTestMockRule.Failure;
import com.axonivy.utils.smart.workflow.demo.webtest.page.ChatbotPage;
import com.axonivy.utils.smart.workflow.demo.webtest.page.ChatbotPage.DraggedFile;
import com.axonivy.utils.smart.workflow.governance.webtest.fixture.LoginFixture;
import com.codeborne.selenide.ElementsCollection;
import com.codeborne.selenide.SelenideElement;

@IvyWebTest(browser = "chrome")
class ChatbotUploadWebIT implements LoginFixture, MockAiFixture {

  private static final String UPLOAD_PROCESS = "/smart-workflow-demo/19C4072A47E6F420/extractInChat.ivp";
  private static final Duration ANSWER_TIMEOUT = Duration.ofSeconds(30);

  private static final Path SAMPLES = Path.of("..", "smart-workflow-demo", "cms", "Features", "FileExtractionDemo");
  private static final File INVOICE_PDF = sample("InvoicePdf.pdf");
  private static final File INVOICE_PNG = sample("InvoiceImage.png");
  private static final File HOSTING_PDF = sample("HostingSetupPdf.pdf");
  private static final File FEATURE_PNG = sample("FeatureDevelopmentImage.png");

  private static final String EXTRACTION = "itemDetails";
  private static final String PDF_REQUEST = "application/pdf";
  private static final String PNG_REQUEST = "image/png";

  private static final String TYPED_TEXT = "not sent yet";
  private static final String ITEM = "Hosting Setup";
  private static final String INVOICE = invoice("INV-101", "Acme Corp");

  /** the sample invoices as a user drags them from the computer */
  private static final DraggedFile DRAGGED_PDF = DraggedFile.of(INVOICE_PDF, PDF_REQUEST);
  private static final DraggedFile DRAGGED_PNG = DraggedFile.of(INVOICE_PNG, PNG_REQUEST);

  private WebAppFixture fixture;
  private ChatbotPage chatbot;

  @BeforeEach
  void setup(WebAppFixture fixture) {
    this.fixture = fixture;
    login(fixture);
    useMockAi(fixture);
  }

  @AfterEach
  void reset() {
    resetMockAi(fixture);
  }

  @Test
  void showsTheIntro_untilTheFirstMessage() {
    mockAi(always().thenAnswer("Noted."));
    openChatbot();

    chatbot.intro().shouldBe(visible).shouldHave(text("Let's read your invoices"), text("Drop or attach an invoice."));
    $("[id$=':downloadDemoDocuments']").shouldBe(visible);

    chatbot.ask("Hello");

    chatbot.answers().shouldHave(size(1), ANSWER_TIMEOUT);
    chatbot.intro().shouldNot(exist);
  }

  @Test
  void readsUploadedInvoice_fillsForm() {
    mockAi(whenRequestContains(EXTRACTION).thenAnswer(INVOICE));
    openChatbot();

    chatbot.upload(INVOICE_PDF);
    chatbot.attachments().shouldHave(size(1));
    chatbot.attachments().first().shouldHave(text("InvoicePdf.pdf"), text("PDF"));
    chatbot.fileMessages().shouldHave(size(0));
    invoiceNumber().shouldHave(exactValue(""));
    chatbot.question().setValue(TYPED_TEXT);

    chatbot.read("InvoicePdf.pdf");

    chatbot.fileMessages().shouldHave(size(1));
    chatbot.fileMessages().first().shouldHave(text("InvoicePdf.pdf"), text("PDF"));
    chatbot.answers().shouldHave(size(1), ANSWER_TIMEOUT);
    chatbot.answers().first().shouldHave(text("Processed 1 file(s)"));
    chatbot.fileCards().shouldHave(texts("InvoicePdf.pdf"));
    chatbot.error().shouldNot(exist);
    chatbot.attachments().shouldHave(size(0));
    chatbot.question().shouldHave(exactValue(TYPED_TEXT));

    invoiceNumber().shouldHave(value("INV-101"));
    $("[id$=':customerName']").shouldHave(value("Acme Corp"));
    $("[id$=':invoiceDate']").shouldHave(value("2024-09-01"));
    $("[id$=':totalAmount']").shouldHave(text("119.00 USD"));
    $("[id$=':taxAmount']").shouldHave(text("19.00 USD"));
    items().shouldHave(size(1)).first().shouldHave(text(ITEM), text("No details yet"));
  }

  @Test
  void fileDetails_showTheExtractedData_untilClosed() {
    mockAi(whenRequestContains(EXTRACTION).thenAnswer(INVOICE));
    openChatbot();
    chatbot.upload(INVOICE_PDF);
    chatbot.read("InvoicePdf.pdf");
    chatbot.answers().shouldHave(size(1), ANSWER_TIMEOUT);
    chatbot.fileDetails().shouldNotBe(visible);

    chatbot.openFile("InvoicePdf.pdf");

    chatbot.fileDetails().shouldBe(visible)
        .shouldHave(text("File details"), text("InvoicePdf.pdf"), text("Extracted Data"), text("INV-101"));
    $("[id$=':download-file']").shouldBe(visible);

    chatbot.closeFile();
    chatbot.fileDetails().shouldNotBe(visible);

    chatbot.openFile("InvoicePdf.pdf");
    chatbot.fileDetails().shouldBe(visible);
    $(".chatbot-file-details-close").pressEscape();
    chatbot.fileDetails().shouldNotBe(visible);
  }

  @Test
  void readsAllFiles_showsThemInOneMessage_andAnswersOnce() {
    mockAi(
        whenRequestContains(PNG_REQUEST).thenAnswer(invoice("INV-PNG", "Image Corp")),
        whenRequestContains(PDF_REQUEST).thenAnswer(invoice("INV-PDF", "Paper Corp")));
    openChatbot();

    chatbot.upload(INVOICE_PNG, INVOICE_PDF);
    chatbot.attachments().shouldHave(size(2));
    chatbot.readAllFiles().shouldBe(visible).shouldHave(text("Read all (2)")).click();

    chatbot.answers().shouldHave(size(1), ANSWER_TIMEOUT);
    chatbot.answers().first().shouldHave(text("Processed 2 file(s)"));
    chatbot.fileCards().shouldHave(texts("InvoiceImage.png", "InvoicePdf.pdf"));
    chatbot.userMessages().shouldHave(size(1));
    chatbot.fileMessages().shouldHave(texts("InvoiceImage.png", "InvoicePdf.pdf"))
        .shouldHave(allMatch("is read", file -> file.getAttribute("class").contains("chatbot-file-read")));
    chatbot.attachments().shouldHave(size(0));
    chatbot.error().shouldNot(exist);

    // the form shows the invoice that was read last
    invoiceNumber().shouldHave(value("INV-PDF"));
    $("[id$=':customerName']").shouldHave(value("Paper Corp"));
  }

  @Test
  void manyFiles_areCollapsed_untilTheUserOpensTheList() {
    mockAi(whenRequestContains(EXTRACTION).thenAnswer(INVOICE));
    openChatbot();

    chatbot.upload(INVOICE_PNG, INVOICE_PDF, HOSTING_PDF);

    chatbot.attachmentToggle().shouldBe(visible).shouldHave(text("3 files attached"));
    chatbot.attachments().shouldHave(size(3)).filterBy(visible).shouldHave(size(0));
    chatbot.readAllFiles().shouldNotBe(visible);

    chatbot.attachmentToggle().click();

    chatbot.attachments().filterBy(visible).shouldHave(size(3));
    chatbot.readAllFiles().shouldBe(visible).shouldHave(text("Read all (3)")).click();

    chatbot.answers().shouldHave(size(1), ANSWER_TIMEOUT);
    chatbot.answers().first().shouldHave(text("Processed 3 file(s)"));
    chatbot.fileCards().shouldHave(size(3)).filterBy(visible).shouldHave(size(2));
    chatbot.moreFiles().shouldHave(text("Show 1 more")).click();
    chatbot.fileCards().filterBy(visible).shouldHave(size(3));
    chatbot.moreFiles().shouldHave(text("Show less"));
  }

  @Test
  void readsItemDocument_linksItsDetailsToTheInvoiceItem() {
    var otherItem = "Premium " + ITEM;
    mockAi(
        whenRequestContains(PDF_REQUEST).thenAnswer(INVOICE.replace("[{", "[{\"description\": \"%s\"}, {".formatted(otherItem))),
        whenRequestContains(otherItem + "; " + ITEM + "; ").thenAnswer(itemDetails(ITEM, "Servers set up and configured.")));
    openChatbot();
    chatbot.upload(INVOICE_PDF);
    chatbot.read("InvoicePdf.pdf");
    chatbot.answers().shouldHave(size(1), ANSWER_TIMEOUT);
    items().shouldHave(size(2)).last().shouldHave(text("No details yet"));
    dueDate().setValue(withDate(LocalDate.of(2024, 10, 15)));

    chatbot.upload(FEATURE_PNG);
    chatbot.read("FeatureDevelopmentImage.png");

    chatbot.answers().shouldHave(size(2), ANSWER_TIMEOUT);
    items().first().shouldHave(text(otherItem), text("No details yet"));
    items().last().shouldNotHave(text("No details yet"));
    items().last().$("a").shouldHave(text(ITEM)).click();
    $(".item-details-dialog").shouldBe(visible)
        .shouldHave(text(ITEM), text("Servers set up and configured."), text("2 days"));
    invoiceNumber().shouldHave(value("INV-101"));
    dueDate().shouldHave(value("2024-10-15"));
  }

  /**
   * The extract instructions name the items of the invoices read so far. An item document read before its invoice
   * is read again once the invoice named its item.
   */
  @Test
  void readsAll_itemDocumentBeforeItsInvoice_readsItAgain() {
    mockAi(
        whenRequestContains(PDF_REQUEST).thenAnswer(INVOICE),
        whenRequestContains(ITEM + "; ").thenAnswer(itemDetails(ITEM, "Servers set up and configured.")),
        whenRequestContains(EXTRACTION).thenAnswer("{}"));
    openChatbot();

    chatbot.upload(FEATURE_PNG, INVOICE_PDF);
    chatbot.readAllFiles().click();

    chatbot.answers().shouldHave(size(1), ANSWER_TIMEOUT);
    chatbot.answers().first().shouldHave(text("Processed 2 file(s)"));
    invoiceNumber().shouldHave(value("INV-101"));
    items().first().$("a").shouldHave(text(ITEM));
  }

  @Test
  void readsOnlyTheChosenFile() {
    mockAi(whenRequestContains(EXTRACTION).thenAnswer(INVOICE));
    openChatbot();

    chatbot.upload(INVOICE_PNG, INVOICE_PDF);
    chatbot.read("InvoiceImage.png");

    chatbot.answers().shouldHave(size(1), ANSWER_TIMEOUT);
    chatbot.fileCards().shouldHave(texts("InvoiceImage.png"));
    chatbot.attachments().shouldHave(size(1)).first().shouldHave(text("InvoicePdf.pdf"));

    chatbot.remove("InvoicePdf.pdf");
    chatbot.attachments().shouldHave(size(0));
    chatbot.answers().shouldHave(size(1));
  }

  @Test
  void refusesUnsupportedFile(@TempDir Path temp) throws IOException {
    File notes = Files.writeString(temp.resolve("notes.txt"), "not an invoice").toFile();
    openChatbot();

    chatbot.upload(notes, INVOICE_PDF);

    chatbot.attachments().shouldHave(size(1)).first().shouldHave(text("InvoicePdf.pdf"));
    chatbot.uploadNotices().shouldHave(size(1)).first().shouldHave(text("notes.txt"), text("PDF, PNG, JPG, JPEG"));
  }

  @Test
  void refusesAllChosenFiles_whenOneNameIsInvalid(@TempDir Path temp) throws IOException {
    File notes = Files.writeString(temp.resolve("notes.txt"), "not an invoice").toFile();
    File invalidName = Files.copy(INVOICE_PDF.toPath(), temp.resolve("Invoice%20May.pdf")).toFile();
    openChatbot();
    chatbot.upload(notes);
    chatbot.uploadNotices().shouldHave(size(1));

    chatbot.upload(invalidName, INVOICE_PDF);

    chatbot.uploadNotices().first().shouldHave(text("No files were attached."), text("Invoice%20May.pdf"));
    chatbot.uploadNotices().shouldHave(size(1));
    chatbot.attachments().shouldHave(size(0));
  }

  @Test
  void refusesTooLargeFile(@TempDir Path temp) throws IOException {
    File large = temp.resolve("large.pdf").toFile();
    try (var file = new RandomAccessFile(large, "rw")) {
      file.setLength(6L * 1024 * 1024);
    }
    openChatbot();

    chatbot.upload(large, INVOICE_PDF);

    chatbot.attachments().shouldHave(size(1)).first().shouldHave(text("InvoicePdf.pdf"));
    chatbot.uploadNotices().shouldHave(size(1)).first().shouldHave(text("large.pdf"), text("5 MB"));

    chatbot.upload(large);

    chatbot.uploadNotices().shouldHave(size(1)).first().shouldHave(text("large.pdf"));
    chatbot.attachments().shouldHave(size(1));
  }

  @Test
  void failedExtraction_sendsNoData_canBeRetried() {
    mockAi(always().thenFail(Failure.SERVER_ERROR));
    openChatbot();
    chatbot.upload(INVOICE_PDF);
    chatbot.read("InvoicePdf.pdf");

    chatbot.error().shouldBe(visible, ANSWER_TIMEOUT).shouldHave(text("couldn't read InvoicePdf.pdf"));
    chatbot.answers().shouldHave(size(0));
    chatbot.fileMessages().shouldHave(size(1));
    invoiceNumber().shouldHave(exactValue(""));

    mockAi(whenRequestContains(EXTRACTION).thenAnswer(INVOICE));
    chatbot.retry().click();

    chatbot.answers().shouldHave(size(1), ANSWER_TIMEOUT);
    chatbot.error().shouldNot(exist);
    chatbot.fileMessages().shouldHave(size(1));
    invoiceNumber().shouldHave(value("INV-101"));
  }

  @Test
  void connectionLostWhileReading_retryReadsTheFile_keepsTypedText() {
    mockAi(whenRequestContains(EXTRACTION).thenAnswer(INVOICE));
    openChatbot();
    chatbot.upload(INVOICE_PDF);
    chatbot.question().setValue(TYPED_TEXT);
    loseConnectionOfNextAnswer();

    chatbot.read("InvoicePdf.pdf");

    chatbot.retryRequest().shouldBe(visible, enabled).click(usingJavaScript());
    chatbot.answers().shouldHave(size(1), ANSWER_TIMEOUT);
    chatbot.fileCards().shouldHave(texts("InvoicePdf.pdf"));
    chatbot.question().shouldHave(exactValue(TYPED_TEXT));
  }

  @Test
  void readsAll_failedFile_isReported_andStaysAttached() {
    mockAi(
        whenRequestContains(PNG_REQUEST).thenFail(Failure.SERVER_ERROR),
        whenRequestContains(EXTRACTION).thenAnswer(INVOICE));
    openChatbot();

    chatbot.upload(INVOICE_PNG, INVOICE_PDF);
    chatbot.readAllFiles().click();

    chatbot.answers().shouldHave(size(1), ANSWER_TIMEOUT);
    chatbot.answers().first().shouldHave(text("Processed 1 file(s)"), text("I had trouble with these"));
    chatbot.error().shouldNot(exist);
    $$(".chatbot-file-card-failed").shouldHave(texts("InvoiceImage.png"));
    $(".chatbot-files .chatbot-file-failed").shouldHave(text("InvoiceImage.png"));
    chatbot.attachments().shouldHave(size(1)).first().shouldHave(text("InvoiceImage.png"));
    invoiceNumber().shouldHave(value("INV-101"));

    chatbot.openFile("InvoiceImage.png");
    chatbot.fileDetails().shouldBe(visible)
        .shouldHave(text("Why I couldn't read it"), text("couldn't read InvoiceImage.png"));
  }

  @Test
  void documentOfAnotherKind_leavesTheFormAsItIs() {
    mockAi(
        whenRequestContains(PDF_REQUEST).thenAnswer(INVOICE),
        whenRequestContains(EXTRACTION).thenAnswer("{}"));
    openChatbot();
    chatbot.upload(INVOICE_PDF);
    chatbot.read("InvoicePdf.pdf");
    chatbot.answers().shouldHave(size(1), ANSWER_TIMEOUT);
    $$(".invoice-just-filled").shouldHave(sizeGreaterThan(0));
    invoiceNumber().setValue("typed by hand");

    chatbot.upload(INVOICE_PNG);
    chatbot.read("InvoiceImage.png");

    chatbot.answers().shouldHave(size(2), ANSWER_TIMEOUT);
    $$(".invoice-just-filled").shouldHave(size(0));
    invoiceNumber().shouldHave(value("typed by hand"));
    items().shouldHave(size(1)).first().shouldHave(text(ITEM));
  }

  /**
   * An upload is sent past the queue of the other requests of the page, so the chat must not send anything else
   * while it is on its way. The test reports the start and the end of an upload the way the upload itself does.
   */
  @Test
  void whileFilesUpload_nothingElseCanBeSent() {
    openChatbot();
    chatbot.upload(INVOICE_PNG, INVOICE_PDF);
    chatbot.attachments().shouldHave(size(2));
    chatbot.question().setValue("Hello");
    chatbot.send().shouldBe(enabled);
    String chatbotId = $(".chatbot").getAttribute("id");

    executeJavaScript("AiChatbot.uploadStarted(arguments[0]);", chatbotId);

    chatbot.send().shouldBe(disabled);
    chatbot.attach().shouldBe(disabled);
    chatbot.readAllFiles().shouldBe(disabled);
    chatbot.attachments().first().$$("button").filterBy(enabled).shouldHave(size(0));
    chatbot.question().pressEnter();
    chatbot.userMessages().shouldHave(size(0));

    executeJavaScript("AiChatbot.afterUpload(arguments[0]);", chatbotId);

    chatbot.send().shouldBe(enabled);
    chatbot.attach().shouldBe(enabled);
    chatbot.readAllFiles().shouldBe(enabled);
  }

  @Test
  void dropsFiles_onTheChat_attachesThemWithoutSendingThem() {
    openChatbot();
    chatbot.dropTarget().shouldNotBe(visible);

    assertTrue(ChatbotPage.drag($(".chatbot-thread"), "dragenter", DRAGGED_PDF, DRAGGED_PNG));
    chatbot.dropTarget().shouldBe(visible)
        .shouldHave(text("Drop files to attach"), text("PDF, PNG, JPG, JPEG · up to 5 MB each"));
    assertTrue(ChatbotPage.drag(chatbot.dropTarget(), "dragover", DRAGGED_PDF, DRAGGED_PNG));
    assertTrue(ChatbotPage.drag(chatbot.dropTarget(), "drop", DRAGGED_PDF, DRAGGED_PNG),
        "the chat takes the drop, so the browser does not open the files");

    chatbot.dropTarget().shouldNotBe(visible);
    chatbot.attachments().shouldHave(size(2));
    chatbot.attachments().get(0).shouldHave(text("InvoicePdf.pdf"), text("PDF"));
    chatbot.attachments().get(1).shouldHave(text("InvoiceImage.png"), text("PNG"));
    chatbot.fileMessages().shouldHave(size(0));
  }

  @Test
  void dragOfText_leavesTheChatAsItIs() {
    openChatbot();

    assertFalse(ChatbotPage.drag($(".chatbot-thread"), "dragenter"), "text is dragged as usual");

    $(".chatbot").shouldNotHave(cssClass("chatbot-dragging"));
    chatbot.dropTarget().shouldNotBe(visible);
  }

  @Test
  void dragLeavingTheChat_hidesTheDropTarget() {
    openChatbot();
    ChatbotPage.drag($(".chatbot-thread"), "dragenter", DRAGGED_PDF);
    chatbot.dropTarget().shouldBe(visible);

    ChatbotPage.drag(chatbot.dropTarget(), "dragleave", DRAGGED_PDF);

    chatbot.dropTarget().shouldNotBe(visible);
    chatbot.attachments().shouldHave(size(0));
  }

  @Test
  void droppedFileThatIsTooLarge_isNotSent() {
    openChatbot();

    chatbot.dropFiles(new DraggedFile(INVOICE_PDF, PDF_REQUEST, 6L * 1024 * 1024), DRAGGED_PNG);

    chatbot.attachments().shouldHave(size(1)).first().shouldHave(text("InvoiceImage.png"));
    chatbot.uploadNotices().shouldHave(size(1)).first().shouldHave(text("InvoicePdf.pdf"), text("5 MB"));
  }

  @Test
  void whileTheChatIsBusy_droppedFilesAreNotTaken() {
    openChatbot();
    String chatbotId = $(".chatbot").getAttribute("id");
    executeJavaScript("AiChatbot.uploadStarted(arguments[0]);", chatbotId);

    ChatbotPage.drag($(".chatbot-thread"), "dragenter", DRAGGED_PDF);
    chatbot.dropTarget().shouldBe(visible).shouldHave(text("The chat is busy"));
    assertTrue(ChatbotPage.drag(chatbot.dropTarget(), "drop", DRAGGED_PDF),
        "the browser does not open the file either");
    executeJavaScript("AiChatbot.afterUpload(arguments[0]);", chatbotId);

    chatbot.dropTarget().shouldNotBe(visible);
    sleep(1000); // an upload would have listed the file by now
    chatbot.attachments().shouldHave(size(0));
  }

  @Test
  void fileDroppedNextToTheChat_isNotOpenedByTheBrowser() {
    openChatbot();
    var form = $(".invoice-data");

    assertTrue(ChatbotPage.drag(form, "dragover", DRAGGED_PDF), "the page refuses the drag next to the chat");
    assertTrue(ChatbotPage.drag(form, "drop", DRAGGED_PDF), "so the browser does not open the file");
    assertFalse(ChatbotPage.drag(form, "dragover"), "a drag of text is left alone");

    chatbot.dropTarget().shouldNotBe(visible);
    chatbot.attachments().shouldHave(size(0));
  }

  @Test
  void chatAnswer_keepsWhatTheUserTypedIntoTheForm() {
    var question = "What can you do?";
    mockAi(whenRequestContains(question).thenAnswer("I read invoices."));
    openChatbot();
    executeJavaScript("arguments[0].value = 'typed by hand';", invoiceNumber());

    chatbot.ask(question);

    chatbot.answers().shouldHave(size(1), ANSWER_TIMEOUT);
    invoiceNumber().shouldHave(value("typed by hand"));
  }

  private void openChatbot() {
    open(EngineUrl.createProcessUrl(UPLOAD_PROCESS));
    chatbot = new ChatbotPage();
    chatbot.question().shouldBe(visible);
    chatbot.attach().shouldBe(visible);
  }

  private static void loseConnectionOfNextAnswer() {
    executeJavaScript("""
        var command = document.querySelector('.chatbot').getAttribute('data-chatbot') + '_getAnswer';
        var getAnswer = window[command];
        var send = XMLHttpRequest.prototype.send;
        window[command] = function() {
          window[command] = getAnswer;
          XMLHttpRequest.prototype.send = function(body) {
            XMLHttpRequest.prototype.send = send;
            this.open('POST', 'http://127.0.0.1:1');
            this.send(body);
          };
          getAnswer.apply(this, arguments);
        };""");
  }

  private static SelenideElement invoiceNumber() {
    return $("[id$=':invoiceNumber']");
  }

  private static SelenideElement dueDate() {
    return $("[id$=':dueDate']");
  }

  private static ElementsCollection items() {
    return $$("[id$=':items_data'] tr");
  }

  private static File sample(String name) {
    return SAMPLES.resolve(name).toAbsolutePath().toFile();
  }

  private static String invoice(String number, String customer) {
    return """
        {"invoice": {"invoiceNumber": "%s", "customerName": "%s", "invoiceDate": "2024-09-01",
         "dueDate": "2024-09-30", "currency": "USD", "totalAmount": 119.0, "taxAmount": 19.0,
         "items": [{"description": "%s", "quantity": 1, "unitPrice": 100.0, "total": 100.0, "currency": "USD"}]}}"""
        .formatted(number, customer, ITEM);
  }

  private static String itemDetails(String itemName, String summary) {
    return """
        {"itemDetails": {"itemName": "%s", "summary": "%s", "duration": "2 days"}}"""
        .formatted(itemName, summary);
  }
}
