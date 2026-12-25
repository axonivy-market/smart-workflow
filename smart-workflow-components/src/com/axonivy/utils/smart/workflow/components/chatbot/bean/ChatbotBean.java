package com.axonivy.utils.smart.workflow.components.chatbot.bean;

import static com.axonivy.utils.smart.workflow.components.chatbot.utils.ChatbotUtils.cmsText;

import java.io.ByteArrayInputStream;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.primefaces.PrimeFaces;
import org.primefaces.event.FilesUploadEvent;
import org.primefaces.model.DefaultStreamedContent;
import org.primefaces.model.StreamedContent;
import org.primefaces.model.file.UploadedFile;

import com.axonivy.utils.smart.workflow.components.chatbot.extraction.DocumentExtractedEvent;
import com.axonivy.utils.smart.workflow.components.chatbot.extraction.DocumentExtractor;
import com.axonivy.utils.smart.workflow.components.chatbot.extraction.ExtractedData;
import com.axonivy.utils.smart.workflow.components.chatbot.extraction.ExtractionResult;
import com.axonivy.utils.smart.workflow.components.chatbot.extraction.ExtractionResult.Extracted;
import com.axonivy.utils.smart.workflow.components.chatbot.extraction.ExtractionResult.Failed;
import com.axonivy.utils.smart.workflow.components.chatbot.message.AnswerBlockReason;
import com.axonivy.utils.smart.workflow.components.chatbot.message.ReadFile;
import com.axonivy.utils.smart.workflow.components.chatbot.message.SmartWorkflowErrorMessage;
import com.axonivy.utils.smart.workflow.components.chatbot.message.SmartWorkflowMessage;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotAttachments;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFile;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFileType;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotReading;
import com.axonivy.utils.smart.workflow.components.chatbot.utils.AgentCall;
import com.axonivy.utils.smart.workflow.components.chatbot.utils.AgentResult;
import com.axonivy.utils.smart.workflow.components.chatbot.utils.ChatbotUtils;

import ch.ivyteam.ivy.environment.Ivy;
import jakarta.el.ELContext;
import jakarta.el.MethodExpression;
import jakarta.faces.context.FacesContext;
import jakarta.faces.view.ViewScoped;
import jakarta.inject.Named;

@Named("chatbotBean")
@ViewScoped
public class ChatbotBean implements Serializable {
  private static final long serialVersionUID = 1L;

  private static final String CHAT_SIGNATURE = "askChatbotAgent(String,List<String>,String)";

  static final int MAX_MESSAGE_LENGTH = 2000;

  interface Param {
    String QUERY = "query";
    String TOOLS = "tools";
    String CUSTOM_SYSTEM_PROMPT = "customSystemPrompt";
  }

  public interface ClientFlag {
    String ACCEPTED = "accepted";
    String EXTRACTED = "extracted";
    String NEXT_FILE_PENDING = "nextFilePending";
    String READING_FINISHED = "readingFinished";
  }

  interface Variable {
    String ANSWER = "answer";
  }

  interface Message {
    String ANSWER_FAILED = "Chatbot failed to answer the question.";
    String EMPTY_ANSWER = "Chatbot received an empty answer from the AI.";
  }

  interface Pattern {
    String ANSWER_BLOCKED = "Chatbot answer was blocked: %s";
    String LISTENER_FAILED = "Chatbot extracted the data of '%s', but its 'extractListener' %s failed.";
  }

  interface CmsKey {
    String ERROR = "ErrorMessage";
    String EMPTY_ANSWER = "EmptyAnswerMessage";
    String DROP_HINT = "DropHint";
    String READ_FILES = "ReadFilesMessage";
    String READ_FILES_FAILED = "ReadFilesFailedMessage";
  }

  private List<SmartWorkflowMessage> chatHistory = new ArrayList<>();
  private String userMessage;
  private SmartWorkflowErrorMessage error;

  private final ChatbotAttachments attachments = new ChatbotAttachments();
  private ChatbotReading reading;
  private ReadFile openFile;

  public List<SmartWorkflowMessage> getChatHistory() {
    return chatHistory;
  }

  public String getUserMessage() {
    return userMessage;
  }

  public void setUserMessage(String userMessage) {
    this.userMessage = userMessage;
  }

  public SmartWorkflowErrorMessage getError() {
    return error;
  }

  public int getMaxMessageLength() {
    return MAX_MESSAGE_LENGTH;
  }

  public void sendMessage() {
    String question = userMessage == null ? "" : userMessage.trim();
    if (question.isEmpty() || isReadingFiles()) {
      reportAccepted(false);
      return;
    }
    post(SmartWorkflowMessage.user(question));
    userMessage = "";
    reportAccepted(true);
  }

  public List<ChatbotFile> getAttachments() {
    return attachments.getFiles();
  }

  public List<String> getUploadNotices() {
    return attachments.getNotices();
  }

  public String getDropHint() {
    return cmsText(CmsKey.DROP_HINT, ChatbotFileType.supportedTypes(),
        String.valueOf(ChatbotAttachments.MAX_FILE_SIZE_MB));
  }

  public void uploadFiles(FilesUploadEvent event) {
    attachments.clearNotices();
    for (UploadedFile file : event.getFiles().getFiles()) {
      attachments.add(file.getFileName(), file.getSize(), file::getContent);
    }
  }

  public void removeFile(String id) {
    attachments.remove(id);
  }

  public void sendFile(String id) {
    if (isReadingFiles()) {
      reportAccepted(false);
      return;
    }
    Optional<ChatbotFile> file = attachments.take(id);
    file.ifPresent(this::postFile);
    reportAccepted(file.isPresent());
  }

  public void sendAllFiles() {
    if (isReadingFiles()) {
      reportAccepted(false);
      return;
    }
    List<ChatbotFile> files = attachments.takeAll();
    if (files.isEmpty()) {
      reportAccepted(false);
      return;
    }
    reading = new ChatbotReading(files);
    post(SmartWorkflowMessage.userFiles(reading));
    reportAccepted(true);
  }

  private boolean isReadingFiles() {
    return reading != null && !reading.isFinished();
  }

  public ReadFile getOpenFile() {
    return openFile;
  }

  public void openFile(String id) {
    openFile = chatHistory.stream()
        .flatMap(message -> Stream.concat(message.getReadFiles().stream(), message.getFailedFiles().stream()))
        .filter(file -> file.getId().equals(id))
        .findFirst()
        .orElse(null);
    reportAccepted(openFile != null);
  }

  public StreamedContent downloadOpenFile() {
    if (openFile == null || !openFile.isDownloadable()) {
      return null;
    }
    byte[] content = openFile.getContent();
    return DefaultStreamedContent.builder()
        .name(openFile.getName())
        .contentType(openFile.getMimeType())
        .contentLength((long) content.length)
        .stream(() -> new ByteArrayInputStream(content))
        .build();
  }

  protected void reportAccepted(boolean accepted) {
    report(ClientFlag.ACCEPTED, accepted);
  }

  protected void report(String clientFlag, boolean value) {
    PrimeFaces.current().ajax().addCallbackParam(clientFlag, value);
  }

  protected ELContext elContext() {
    return FacesContext.getCurrentInstance().getELContext();
  }

  public void retry() {
    if (error != null && error.isRetryAllowed()) {
      error = null;
    }
  }

  public void newConversation() {
    chatHistory = new ArrayList<>();
    userMessage = "";
    error = null;
    attachments.clear();
    reading = null;
    openFile = null;
  }

  public void answer() {
    answer(null, null);
  }

  public void answer(List<String> tools, String customSystemPrompt) {
    answer(tools, customSystemPrompt, null, null, null);
  }

  public void answer(List<String> tools, String customSystemPrompt, Object extractTo, String extractInstructions,
      MethodExpression extractListener) {
    var extraction = new Extraction(extractTo, extractInstructions, extractListener);
    if (isReadingFiles()) {
      readNextFile(extraction);
      return;
    }
    if (!isAnswerPending()) {
      return;
    }
    SmartWorkflowMessage latest = chatHistory.getLast();
    if (latest.hasFile()) {
      extract(latest.getFile(), extraction);
    } else {
      chat(tools, customSystemPrompt);
    }
  }

  private boolean isAnswerPending() {
    return error == null && !chatHistory.isEmpty() && chatHistory.getLast().isUser();
  }

  private void chat(List<String> tools, String customSystemPrompt) {
    // Callable processes only accept Ivy's own List type for List parameters.
    List<String> toolNames = ch.ivyteam.ivy.scripting.objects.List.create(
        String.class, tools == null ? List.of() : tools);
    AgentResult result = AgentCall.ask(
        CHAT_SIGNATURE,
        Map.of(
            Param.QUERY, ChatbotUtils.toAgentQuery(chatHistory),
            Param.TOOLS, toolNames,
            Param.CUSTOM_SYSTEM_PROMPT, customSystemPrompt == null ? "" : customSystemPrompt),
        Variable.ANSWER);
    switch (result) {
      case AgentResult.Failed failed -> {
        Ivy.log().error(Message.ANSWER_FAILED, failed.cause());
        showError(CmsKey.ERROR, true);
      }
      case AgentResult.Blocked blocked -> handleBlocked(blocked.reason());
      case AgentResult.Answered answered -> handleAnswer(answered.value());
    }
  }

  private void handleBlocked(AnswerBlockReason reason) {
    Ivy.log().warn(String.format(Pattern.ANSWER_BLOCKED, reason));
    boolean questionRejected = reason == AnswerBlockReason.INPUT_GUARDRAIL;
    if (questionRejected) {
      userMessage = chatHistory.removeLast().getContent();
    }
    showError(reason.getCmsKey(), !questionRejected);
  }

  private void handleAnswer(Object value) {
    if (!(value instanceof String answer) || answer.isBlank()) {
      Ivy.log().warn(Message.EMPTY_ANSWER);
      showError(CmsKey.EMPTY_ANSWER, true);
      return;
    }
    chatHistory.add(SmartWorkflowMessage.ai(answer));
  }

  private void post(SmartWorkflowMessage message) {
    error = null;
    releaseEarlierFiles();
    chatHistory.add(message);
  }

  private void releaseEarlierFiles() {
    chatHistory.stream()
        .filter(SmartWorkflowMessage::hasFile)
        .forEach(earlier -> earlier.getFile().release());
  }

  private void showError(String cmsKey, boolean retryAllowed, Object... args) {
    error = new SmartWorkflowErrorMessage(cmsText(cmsKey, args), retryAllowed);
  }

  private record Extraction(Object to, String instructions, MethodExpression listener) {}

  private void extract(ChatbotFile document, Extraction extraction) {
    switch (read(document, extraction, false)) {
      case Failed failed -> fail(document, failed.cmsKey(), failed.retryAllowed());
      case Extracted extracted -> completeExtraction(document, extracted);
    }
  }

  private ExtractionResult read(ChatbotFile document, Extraction extraction, boolean readAgain) {
    return switch (DocumentExtractor.extract(document, extraction.to(), extraction.instructions())) {
      case Failed failed -> failed;
      case Extracted extracted -> handOver(extraction.listener(), document, extracted, readAgain);
    };
  }

  private ExtractionResult handOver(MethodExpression listener, ChatbotFile document, Extracted extracted,
      boolean readAgain) {
    var event = new DocumentExtractedEvent(extracted.object(), document.getName(), readAgain);
    try {
      notifyListener(listener, event);
    } catch (Exception e) {
      Ivy.log().error(String.format(Pattern.LISTENER_FAILED, document.getName(), listener.getExpressionString()), e);
      return new Failed(DocumentExtractor.CmsKey.SETUP_ERROR, false);
    }
    report(ClientFlag.EXTRACTED, true);
    return extracted;
  }

  private void notifyListener(MethodExpression listener, DocumentExtractedEvent event) {
    if (listener != null) {
      listener.invoke(elContext(), new Object[] {event});
    }
  }

  private void fail(ChatbotFile document, String cmsKey, boolean retryAllowed) {
    if (!retryAllowed) {
      document.release();
    }
    showError(cmsKey, retryAllowed, document.getName());
  }

  private void completeExtraction(ChatbotFile document, Extracted extracted) {
    var read = ReadFile.read(document, ExtractedData.toDisplayJson(extracted.object()));
    document.release();
    chatHistory.add(fileReport(List.of(read), List.of()));
  }

  private void readNextFile(Extraction extraction) {
    reading.noteInstructions(extraction.instructions());
    if (!reading.isInProgress() && !reading.rereadChanged(extraction.instructions())) {
      finishReading();
      return;
    }
    reading.currentFile().ifPresent(file -> {
      switch (read(file, extraction, reading.isCurrentReadAgain())) {
        case Failed failed -> reading.markFailed(cmsText(failed.cmsKey(), file.getName()), failed.retryAllowed());
        case Extracted extracted -> reading.markRead(ExtractedData.toDisplayJson(extracted.object()));
      }
    });
    report(ClientFlag.NEXT_FILE_PENDING, true);
  }

  private void finishReading() {
    reading.finish();
    post(fileReport(reading.readFiles(), reading.failedFiles()));
    reading.keptFiles().forEach(attachments::restore);
    report(ClientFlag.READING_FINISHED, true);
  }

  private static SmartWorkflowMessage fileReport(List<ReadFile> read, List<ReadFile> failed) {
    List<String> parts = new ArrayList<>();
    if (!read.isEmpty()) {
      parts.add(cmsText(CmsKey.READ_FILES, read.size()) + "\n" + lines(read));
    }
    if (!failed.isEmpty()) {
      parts.add(cmsText(CmsKey.READ_FILES_FAILED) + "\n" + lines(failed));
    }
    return SmartWorkflowMessage.aiFileReport(String.join("\n\n", parts), read, failed);
  }

  private static String lines(List<ReadFile> files) {
    return files.stream().map(ReadFile::toLine).collect(Collectors.joining("\n"));
  }

  private void postFile(ChatbotFile file) {
    post(SmartWorkflowMessage.userFile(file));
  }
}
