package com.axonivy.utils.smart.workflow.components.chatbot.bean;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.primefaces.PrimeFaces;
import org.primefaces.event.FilesUploadEvent;
import org.primefaces.model.file.UploadedFile;

import com.axonivy.utils.smart.workflow.components.chatbot.extraction.DocumentExtractor;
import com.axonivy.utils.smart.workflow.components.chatbot.extraction.ExtractedData;
import com.axonivy.utils.smart.workflow.components.chatbot.message.AgentResult;
import com.axonivy.utils.smart.workflow.components.chatbot.message.ChatbotError;
import com.axonivy.utils.smart.workflow.components.chatbot.message.SmartWorkflowErrorMessage;
import com.axonivy.utils.smart.workflow.components.chatbot.message.SmartWorkflowMessage;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotAttachments;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFile;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFileBatch;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFileBatch.BatchFile;
import com.axonivy.utils.smart.workflow.components.chatbot.utils.ChatbotUtils;
import com.axonivy.utils.smart.workflow.components.chatbot.utils.SubProcessCaller;
import com.axonivy.utils.smart.workflow.components.constants.ChatbotConstant;
import com.axonivy.utils.smart.workflow.components.service.IvyDocumentService;

import ch.ivyteam.ivy.environment.Ivy;
import ch.ivyteam.ivy.workflow.ICase;
import jakarta.el.ELContext;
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
  }

  interface Variable {
    String ANSWER = "answer";
  }

  interface MessageUri {
    String DROP_HINT = "/Dialogs/com/axonivy/utils/ai/components/Chatbot/DropHint";
  }

  private final List<SmartWorkflowMessage> chatHistory = new ArrayList<>();
  private String userMessage;
  private SmartWorkflowErrorMessage error;

  private final ChatbotAttachments attachments = new ChatbotAttachments();
  private ChatbotFileBatch batch;
  private BatchFile openFile;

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
        List.of(ChatbotUtils.displaySupportedFileTypes(), ChatbotConstant.MAX_FILE_SIZE_MB));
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
    startReading(attachments.removeFromList(id).stream().toList());
  }

  public void sendAllFiles() {
    if (isReadingFiles()) {
      reportAccepted(false);
      return;
    }
    startReading(attachments.getFiles());
    attachments.removeAllFromList();
  }

  private void startReading(List<ChatbotFile> files) {
    if (files.isEmpty()) {
      reportAccepted(false);
      return;
    }
    batch = new ChatbotFileBatch(files);
    post(SmartWorkflowMessage.userFiles(batch));
    reportAccepted(true);
  }

  private boolean isReadingFiles() {
    return batch != null && batch.isInProgress();
  }

  public BatchFile getOpenFile() {
    return openFile;
  }

  public void openFile(String id) {
    openFile = chatHistory.stream()
        .filter(SmartWorkflowMessage::isFileReport)
        .flatMap(message -> message.getBatch().getFiles().stream())
        .filter(file -> file.getId().equals(id))
        .findFirst()
        .orElse(null);
    reportAccepted(openFile != null);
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
    if (isReadingFiles()) {
      readNextFile(extractTo, extractInstructions, extractListener);
    } else if (isAnswerPending()) {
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
    AgentResult result = SubProcessCaller.callAgent(
        CHAT_SIGNATURE,
        Map.of(
            Param.QUERY, ChatbotUtils.toAgentQuery(chatHistory),
            Param.TOOLS, toolNames,
            Param.CUSTOM_SYSTEM_PROMPT, customSystemPrompt == null ? "" : customSystemPrompt),
        Variable.ANSWER,
        String.class,
        ChatbotError.ANSWER_FAILED);
    switch (result) {
      case AgentResult.Failed failed -> handleFailure(failed.error());
      case AgentResult.Answered answered -> handleAnswer((String) answered.value());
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

  private void handleAnswer(String answer) {
    if (answer.isBlank()) {
      ChatbotError.EMPTY_ANSWER.log();
      showError(ChatbotError.EMPTY_ANSWER, true);
      return;
    }
    chatHistory.add(SmartWorkflowMessage.ai(answer));
  }

  private void post(SmartWorkflowMessage message) {
    error = null;
    chatHistory.add(message);
  }

  private void showError(ChatbotError reason, boolean retryAllowed) {
    error = new SmartWorkflowErrorMessage(reason.getMessage(), retryAllowed);
  }

  private AgentResult read(ChatbotFile document, ValueExpression extractTo, String instructions,
      MethodExpression listener) {
    try {
      Class<?> targetType = Objects.requireNonNull(extractTo.getType(elContext()), "extractTo has no setter");
      AgentResult result = DocumentExtractor.performExtract(document, targetType, instructions);
      if (result instanceof AgentResult.Answered answered) {
        extractTo.setValue(elContext(), answered.value());
        notifyListener(listener);
      }
      return result;
    } catch (Exception e) {
      ChatbotError.EXTRACT_FAILED.log(e);
      return new AgentResult.Failed(ChatbotError.EXTRACT_FAILED);
    }
  }

  private void notifyListener(MethodExpression listener) {
    if (listener != null) {
      listener.invoke(elContext(), new Object[0]);
    }
  }

  private void storeInCase(ChatbotFile document) {
    ICase currentCase = ICase.current();
    if (currentCase != null) {
      IvyDocumentService.storeInCaseFolder(
          currentCase, ChatbotConstant.UPLOAD_FOLDER, document.getName(), document.getContent());
    }
  }

  private void readNextFile(ValueExpression extractTo, String instructions, MethodExpression listener) {
    batch.currentFile().ifPresent(file -> {
      switch (read(file, extractTo, instructions, listener)) {
        case AgentResult.Failed failed -> batch.markFailed(failed.error().getMessage(file.getName()));
        case AgentResult.Answered answered -> completeReading(file, answered.value());
      }
      file.release();
    });
    if (batch.isInProgress()) {
      reportToClient(ClientParam.NEXT_FILE_PENDING, true);
    } else {
      post(SmartWorkflowMessage.aiFileReport(batch));
    }
  }

  private void completeReading(ChatbotFile file, Object extracted) {
    storeInCase(file);
    batch.markRead(ExtractedData.toDisplayJson(extracted));
    reportToClient(ClientParam.EXTRACTED, true);
  }
}
