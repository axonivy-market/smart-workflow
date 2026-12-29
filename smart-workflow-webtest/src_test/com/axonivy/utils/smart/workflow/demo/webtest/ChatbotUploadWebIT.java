package com.axonivy.utils.smart.workflow.demo.webtest;

import static com.axonivy.utils.smart.workflow.demo.webtest.mock.WebTestMockRule.always;
import static com.codeborne.selenide.CollectionCondition.size;
import static com.codeborne.selenide.Condition.disabled;
import static com.codeborne.selenide.Condition.enabled;
import static com.codeborne.selenide.Condition.exist;
import static com.codeborne.selenide.Condition.text;
import static com.codeborne.selenide.Condition.visible;
import static com.codeborne.selenide.Selenide.$;
import static com.codeborne.selenide.Selenide.executeJavaScript;
import static com.codeborne.selenide.Selenide.open;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import com.axonivy.ivy.webtest.IvyWebTest;
import com.axonivy.ivy.webtest.engine.EngineUrl;
import com.axonivy.ivy.webtest.engine.WebAppFixture;
import com.axonivy.utils.smart.workflow.demo.webtest.fixture.MockAiFixture;
import com.axonivy.utils.smart.workflow.demo.webtest.page.ChatbotPage;
import com.axonivy.utils.smart.workflow.governance.webtest.fixture.LoginFixture;

@IvyWebTest(browser = "chrome")
class ChatbotUploadWebIT implements LoginFixture, MockAiFixture {

  private static final String UPLOAD_PROCESS = "/smart-workflow-demo/19C4072A47E6F420/extractInChat.ivp";
  private static final Duration ANSWER_TIMEOUT = Duration.ofSeconds(30);

  private static final Path SAMPLES = Path.of("..", "smart-workflow-demo", "cms", "Features", "FileExtractionDemo");
  private static final File INVOICE_PDF = sample("InvoicePdf.pdf");
  private static final File INVOICE_PNG = sample("InvoiceImage.png");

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

    chatbot.intro().shouldBe(visible).shouldHave(text("Let's read your invoices"), text("Attach an invoice."));
    $("[id$=':downloadDemoDocuments']").shouldBe(visible);

    chatbot.ask("Hello");

    chatbot.answers().shouldHave(size(1), ANSWER_TIMEOUT);
    chatbot.intro().shouldNot(exist);
  }

  @Test
  void attachedFile_canBeRemoved() {
    openChatbot();

    chatbot.upload(INVOICE_PNG, INVOICE_PDF);
    chatbot.attachments().shouldHave(size(2));
    chatbot.attachments().first().shouldHave(text("InvoiceImage.png"), text("PNG"));

    chatbot.remove("InvoicePdf.pdf");
    chatbot.attachments().shouldHave(size(1)).first().shouldHave(text("InvoiceImage.png"));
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
  void refusesTooLargeFile_withoutSendingIt(@TempDir Path temp) throws IOException {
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
    chatbot.attachments().first().$$("button").filterBy(enabled).shouldHave(size(0));
    chatbot.question().pressEnter();
    chatbot.userMessages().shouldHave(size(0));

    executeJavaScript("AiChatbot.afterUpload(arguments[0]);", chatbotId);

    chatbot.send().shouldBe(enabled);
    chatbot.attach().shouldBe(enabled);
  }

  private void openChatbot() {
    open(EngineUrl.createProcessUrl(UPLOAD_PROCESS));
    chatbot = new ChatbotPage();
    chatbot.question().shouldBe(visible);
    chatbot.attach().shouldBe(visible);
  }

  private static File sample(String name) {
    return SAMPLES.resolve(name).toAbsolutePath().toFile();
  }
}
