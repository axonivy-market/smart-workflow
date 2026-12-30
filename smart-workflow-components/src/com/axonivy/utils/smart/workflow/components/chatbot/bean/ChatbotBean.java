package com.axonivy.utils.smart.workflow.components.chatbot.bean;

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

import com.axonivy.utils.smart.workflow.components.chatbot.extraction.DocumentExtractor;
import com.axonivy.utils.smart.workflow.components.chatbot.extraction.ExtractedData;
import com.axonivy.utils.smart.workflow.components.chatbot.extraction.ExtractionResult;
import com.axonivy.utils.smart.workflow.components.chatbot.extraction.ExtractionResult.Extracted;
import com.axonivy.utils.smart.workflow.components.chatbot.extraction.ExtractionResult.Failed;
import com.axonivy.utils.smart.workflow.components.chatbot.message.ChatbotError;
import com.axonivy.utils.smart.workflow.components.chatbot.message.FileResult;
import com.axonivy.utils.smart.workflow.components.chatbot.message.SmartWorkflowErrorMessage;
import com.axonivy.utils.smart.workflow.components.chatbot.message.SmartWorkflowMessage;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotAttachments;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFile;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotReading;
import com.axonivy.utils.smart.workflow.components.chatbot.utils.AgentCall;
import com.axonivy.utils.smart.workflow.components.chatbot.utils.AgentResult;
import com.axonivy.utils.smart.workflow.components.chatbot.utils.ChatbotUtils;
import com.axonivy.utils.smart.workflow.components.chatbot.utils.ValueExpressionUtils;
import com.axonivy.utils.smart.workflow.components.constants.ChatbotConstant;
import com.axonivy.utils.smart.workflow.components.service.IvyDocumentService;

import ch.ivyteam.ivy.environment.Ivy;
import ch.ivyteam.ivy.workflow.ICase;
import jakarta.el.ELContext;
import jakarta.el.ELException;
import jakarta.el.MethodExpression;
import jakarta.el.ValueExpression;
import jakarta.faces.context.FacesContext;
import jakarta.faces.view.ViewScoped;
import jakarta.inject.Named;

@Named("chatbotBean")
@ViewScoped
public class ChatbotBean implements Serializable {
  private static final long serialVersionUID = 1L;

  private static final String CHAT_SIGNATURE = "askChatbotAgent(String,List<String>,String)";

  interface Param {
    String QUERY = "query";
    String TOOLS = "tools";
    String CUSTOM_SYSTEM_PROMPT = "customSystemPrompt";
  }

  public interface ClientParam {
    String ACCEPTED = "accepted";
    String EXTRACTED = "extracted";
    String BLOCKED_QUESTION = "blockedQuestion";
    String NEXT_FILE_PENDING = "nextFilePending";
    String READING_FINISHED = "readingFinished";
  }

  interface Variable {
    String ANSWER = "answer";
  }

  interface MessageUri {
    String DROP_HINT = "/Dialogs/com/axonivy/utils/ai/components/Chatbot/DropHint";
    String READ_FILES = "/Dialogs/com/axonivy/utils/ai/components/Chatbot/ReadFilesMessage";
    String READ_FILES_FAILED = "/Dialogs/com/axonivy/utils/ai/components/Chatbot/ReadFilesFailedMessage";
  }

  private final List<SmartWorkflowMessage> chatHistory = new ArrayList<>();
  private String userMessage;
  private SmartWorkflowErrorMessage error;

  private final ChatbotAttachments attachments = new ChatbotAttachments();
  private ChatbotReading reading;
  private FileResult openFile;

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
    return ChatbotConstant.MAX_MESSAGE_LENGTH;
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
    return Ivy.cms().co(MessageUri.DROP_HINT,
        List.of(ChatbotAttachments.supportedTypes(), ChatbotConstant.MAX_FILE_SIZE_MB));
  }

  public void uploadFiles(FilesUploadEvent event) {
    attachments.clearNotices();
    for (UploadedFile file : event.getFiles().getFiles()) {
      attachments.add(file.getFileName(), file.getSize(), file::getContent);
    }
  }

  public void removeFile(String id) {
    attachments.deleteFile(id);
  }

  public void sendFile(String id) {
    if (isReadingFiles()) {
      reportAccepted(false);
      return;
    }
    Optional<ChatbotFile> file = attachments.removeFromList(id);
    file.ifPresent(this::postFile);
    reportAccepted(file.isPresent());
  }

  public void sendAllFiles() {
    if (isReadingFiles()) {
      reportAccepted(false);
      return;
    }
    List<ChatbotFile> files = attachments.removeAllFromList();
    if (files.isEmpty()) {
      reportAccepted(false);
      return;
    }
    reading = new ChatbotReading(files);
    post(SmartWorkflowMessage.userFiles(reading));
    reportAccepted(true);
  }

  private boolean isReadingFiles() {
    return reading != null && reading.isInProgress();
  }

  public FileResult getOpenFile() {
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
    reportToClient(ClientParam.ACCEPTED, accepted);
  }

  protected void reportToClient(String clientParam, Object value) {
    PrimeFaces.current().ajax().addCallbackParam(clientParam, value);
  }

  protected ELContext elContext() {
    return FacesContext.getCurrentInstance().getELContext();
  }

  public void retry() {
    if (error != null && error.isRetryAllowed()) {
      error = null;
    }
  }

  public void answer() {
    answer(null, null);
  }

  public void answer(List<String> tools, String customSystemPrompt) {
    answer(tools, customSystemPrompt, null, null, null);
  }

  public void answer(List<String> tools, String customSystemPrompt, ValueExpression extractTo, String extractInstructions,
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
        Variable.ANSWER,
        ChatbotError.ANSWER_FAILED);
    switch (result) {
      case AgentResult.Failed failed -> handleFailure(failed.error());
      case AgentResult.Answered answered -> handleAnswer(answered.value());
    }
  }

  private void handleFailure(ChatbotError reason) {
    boolean questionRejected = reason == ChatbotError.INPUT_GUARDRAIL;
    if (questionRejected) {
      userMessage = chatHistory.removeLast().getContent();
      reportToClient(ClientParam.BLOCKED_QUESTION, userMessage);
    }
    showError(reason, !questionRejected);
  }

  private void handleAnswer(Object value) {
    if (!(value instanceof String answer) || answer.isBlank()) {
      ChatbotError.EMPTY_ANSWER.log();
      showError(ChatbotError.EMPTY_ANSWER, true);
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

  private void showError(ChatbotError reason, boolean retryAllowed, Object... params) {
    error = new SmartWorkflowErrorMessage(reason.getMessage(params), retryAllowed);
  }

  private record Extraction(ValueExpression to, String instructions, MethodExpression listener) {}

  private void extract(ChatbotFile document, Extraction extraction) {
    switch (read(document, extraction)) {
      case Failed failed -> failExtraction(document, failed.error(), failed.retryAllowed());
      case Extracted extracted -> completeExtraction(document, extracted);
    }
  }

  private ExtractionResult read(ChatbotFile document, Extraction extraction) {
    Class<?> targetType;
    try {
      targetType = ValueExpressionUtils.findWritableType(elContext(), extraction.to());
    } catch (ELException e) {
      return failSetup(e, document, extraction);
    }
    return switch (DocumentExtractor.extract(document, targetType, extraction.instructions())) {
      case Failed failed -> failed;
      case Extracted extracted -> setExtractedObject(extracted, document, extraction);
    };
  }

  private ExtractionResult setExtractedObject(Extracted extracted, ChatbotFile document, Extraction extraction) {
    try {
      extraction.to().setValue(elContext(), extracted.object());
      notifyListener(extraction.listener());
    } catch (Exception e) {
      return failSetup(e, document, extraction);
    }
    reportToClient(ClientParam.EXTRACTED, true);
    return extracted;
  }

  private static Failed failSetup(Exception cause, ChatbotFile document, Extraction extraction) {
    MethodExpression listener = extraction.listener();
    ChatbotError.EXTRACT_SETUP.log(cause, document.getName(), "extractTo " + extraction.to().getExpressionString(),
        "extractListener " + (listener == null ? "none" : listener.getExpressionString()));
    return new Failed(ChatbotError.EXTRACT_SETUP, false);
  }

  private void notifyListener(MethodExpression listener) {
    if (listener != null) {
      listener.invoke(elContext(), new Object[0]);
    }
  }

  private void failExtraction(ChatbotFile document, ChatbotError reason, boolean retryAllowed) {
    if (!retryAllowed) {
      document.release();
    }
    showError(reason, retryAllowed, document.getName());
  }

  private void completeExtraction(ChatbotFile document, Extracted extracted) {
    var result = FileResult.read(document, ExtractedData.toDisplayJson(extracted.object()));
    storeInCase(document);
    document.release();
    chatHistory.add(fileReport(List.of(result), List.of()));
  }

  private void storeInCase(ChatbotFile document) {
    ICase currentCase = ICase.current();
    if (currentCase != null) {
      IvyDocumentService.storeInCaseFolder(
          currentCase, ChatbotConstant.UPLOAD_FOLDER, document.getName(), document.getContent());
    }
  }

  private void readNextFile(Extraction extraction) {
    reading.currentFile().ifPresent(file -> {
      switch (read(file, extraction)) {
        case Failed failed -> failReading(file, failed.error(), failed.retryAllowed());
        case Extracted extracted -> completeReading(file, extracted);
      }
    });
    if (reading.isInProgress()) {
      reportToClient(ClientParam.NEXT_FILE_PENDING, true);
    } else {
      finishReading();
    }
  }

  private void failReading(ChatbotFile file, ChatbotError reason, boolean retryAllowed) {
    reading.markFailed(reason.getMessage(file.getName()), retryAllowed);
    if (!retryAllowed) {
      file.release();
    }
  }

  private void completeReading(ChatbotFile file, Extracted extracted) {
    storeInCase(file);
    reading.markRead(ExtractedData.toDisplayJson(extracted.object()));
    file.release();
  }

  private void finishReading() {
    post(fileReport(reading.readFiles(), reading.failedFiles()));
    reading.filesToRetry().forEach(attachments::restore);
    reportToClient(ClientParam.READING_FINISHED, true);
  }

  private static SmartWorkflowMessage fileReport(List<FileResult> read, List<FileResult> failed) {
    List<String> parts = new ArrayList<>();
    if (!read.isEmpty()) {
      parts.add(Ivy.cms().co(MessageUri.READ_FILES, List.of(read.size())) + "\n" + lines(read));
    }
    if (!failed.isEmpty()) {
      parts.add(Ivy.cms().co(MessageUri.READ_FILES_FAILED) + "\n" + lines(failed));
    }
    return SmartWorkflowMessage.aiFileReport(String.join("\n\n", parts), read, failed);
  }

  private static String lines(List<FileResult> files) {
    return files.stream().map(FileResult::toLine).collect(Collectors.joining("\n"));
  }

  private void postFile(ChatbotFile file) {
    post(SmartWorkflowMessage.userFile(file));
  }
}
