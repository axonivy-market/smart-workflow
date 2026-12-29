package com.axonivy.utils.smart.workflow.demo.webtest.page;

import static com.codeborne.selenide.Condition.text;
import static com.codeborne.selenide.Selenide.$;
import static com.codeborne.selenide.Selenide.$$;
import static com.codeborne.selenide.Selenide.executeJavaScript;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import com.codeborne.selenide.ElementsCollection;
import com.codeborne.selenide.SelenideElement;

public class ChatbotPage {

  interface Css {
    String QUESTION = ".chatbot textarea[id$=':question']";
    String SEND = ".chatbot [id$=':send']";
    String BOX = ".chatbot .chatbot-box";
    String INTRO = ".chatbot .chatbot-intro";
    String USER_MESSAGES = ".chatbot-message-user .chatbot-bubble";
    String FILE_MESSAGES = ".chatbot-message-user .chatbot-file";
    String AI_ANSWERS = ".chatbot-message-ai .chatbot-answer";
    String FILE_CARDS = ".chatbot-message-ai .chatbot-file-card";
    String MORE_FILES = ".chatbot-message-ai .chatbot-more-files";
    String FILE_DETAILS = ".chatbot .chatbot-file-details";
    String CLOSE_FILE_DETAILS = ".chatbot .chatbot-file-details-close";
    String ERROR = ".chatbot-error";
    String RETRY = ".chatbot-error [id$=':retry']";
    String RETRY_REQUEST = ".chatbot-request-error [id$=':retry-request']";
    String ATTACH = ".chatbot .chatbot-attach";
    String UPLOAD = ".chatbot .chatbot-upload input[type='file']";
    String ATTACHMENTS = ".chatbot-attachment";
    String ATTACHMENT_TOGGLE = ".chatbot .chatbot-attachment-toggle";
    String SEND_FILE = ".chatbot-send-file";
    String REMOVE_FILE = ".chatbot-remove-file";
    String SEND_ALL_FILES = ".chatbot .chatbot-send-all-files";
    String UPLOAD_NOTICES = ".chatbot .chatbot-upload-notice";
    String DROP_TARGET = ".chatbot .chatbot-drop";
  }

  /**
   * Fires one drag event the way the browser does while files from the computer are dragged; no files means a drag
   * of text. Each file is created in the page with the content of its source file, padded with zeros to its size.
   */
  private static final String DRAG = """
      var data = new DataTransfer();
      if (arguments[2].length === 0) {
        data.setData('text/plain', 'dragged text');
      }
      arguments[2].forEach(function(file) {
        var head = Uint8Array.from(atob(file.content), function(c) { return c.charCodeAt(0); });
        var bytes = new Uint8Array(Math.max(head.length, file.size));
        bytes.set(head);
        data.items.add(new File([bytes], file.name, { type: file.type }));
      });
      var event = new DragEvent(arguments[1], { bubbles: true, cancelable: true, dataTransfer: data });
      arguments[0].dispatchEvent(event);
      return event.defaultPrevented;
      """;

  /**
   * A file as a user drags it from the computer.
   *
   * @param size the size of the dragged file; larger than the source, it is padded with zeros
   */
  public record DraggedFile(File source, String type, long size) {

    public static DraggedFile of(File source, String type) {
      return new DraggedFile(source, type, source.length());
    }

    Map<String, Object> toScript() {
      try {
        String content = Base64.getEncoder().encodeToString(Files.readAllBytes(source.toPath()));
        return Map.of("name", source.getName(), "type", type, "size", size, "content", content);
      } catch (IOException ex) {
        throw new UncheckedIOException(ex);
      }
    }
  }

  public SelenideElement question() {
    return $(Css.QUESTION);
  }

  public SelenideElement send() {
    return $(Css.SEND);
  }

  /** the message box: the question and the buttons around it */
  public SelenideElement box() {
    return $(Css.BOX);
  }

  /** shown before the first message */
  public SelenideElement intro() {
    return $(Css.INTRO);
  }

  public ElementsCollection userMessages() {
    return $$(Css.USER_MESSAGES);
  }

  /** the files the user sent: one per message of a single file, one per file of a "read all" */
  public ElementsCollection fileMessages() {
    return $$(Css.FILE_MESSAGES);
  }

  public ElementsCollection answers() {
    return $$(Css.AI_ANSWERS);
  }

  /** the files that an answer reports as read or failed */
  public ElementsCollection fileCards() {
    return $$(Css.FILE_CARDS);
  }

  public SelenideElement moreFiles() {
    return $(Css.MORE_FILES);
  }

  public SelenideElement fileDetails() {
    return $(Css.FILE_DETAILS);
  }

  public SelenideElement error() {
    return $(Css.ERROR);
  }

  public SelenideElement retry() {
    return $(Css.RETRY);
  }

  /** shown when a request did not reach the server */
  public SelenideElement retryRequest() {
    return $(Css.RETRY_REQUEST);
  }

  public SelenideElement attach() {
    return $(Css.ATTACH);
  }

  /** the uploaded files that wait to be read */
  public ElementsCollection attachments() {
    return $$(Css.ATTACHMENTS);
  }

  /** opens and closes the list of attached files, from three files on */
  public SelenideElement attachmentToggle() {
    return $(Css.ATTACHMENT_TOGGLE);
  }

  public SelenideElement readAllFiles() {
    return $(Css.SEND_ALL_FILES);
  }

  public ElementsCollection uploadNotices() {
    return $$(Css.UPLOAD_NOTICES);
  }

  /** covers the chatbot while files are dragged over it */
  public SelenideElement dropTarget() {
    return $(Css.DROP_TARGET);
  }

  /**
   * Selenium cannot drag files from outside the browser, so the drag events are fired as the browser fires them.
   *
   * @param type the drag event: dragenter, dragover, dragleave or drop
   * @param files the dragged files; none for a drag of text
   * @return whether the page took the event. For a drop that the page did not take, the browser opens the file.
   */
  public static boolean drag(SelenideElement target, String type, DraggedFile... files) {
    List<Map<String, Object>> dragged = Arrays.stream(files).map(DraggedFile::toScript).toList();
    return executeJavaScript(DRAG, target.toWebElement(), type, dragged);
  }

  /** drags the files onto the chatbot and drops them, as a user does */
  public void dropFiles(DraggedFile... files) {
    drag($(".chatbot .chatbot-thread"), "dragenter", files);
    drag(dropTarget(), "dragover", files);
    drag(dropTarget(), "drop", files);
  }

  public void ask(String text) {
    question().setValue(text);
    send().click();
  }

  /** chooses the files as a user does in the file dialog of the attach button; they are uploaded at once */
  public void upload(File... files) {
    $(Css.UPLOAD).uploadFile(files);
  }

  public void read(String fileName) {
    attachment(fileName).$(Css.SEND_FILE).click();
  }

  public void remove(String fileName) {
    attachment(fileName).$(Css.REMOVE_FILE).click();
  }

  /** shows the details of a file that an answer reports */
  public void openFile(String fileName) {
    fileCards().findBy(text(fileName)).click();
  }

  public void closeFile() {
    $(Css.CLOSE_FILE_DETAILS).click();
  }

  private SelenideElement attachment(String fileName) {
    return attachments().findBy(text(fileName));
  }
}
