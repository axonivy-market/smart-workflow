package com.axonivy.utils.smart.workflow.components.chatbot.bean;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.primefaces.PrimeFaces;
import org.primefaces.event.FilesUploadEvent;
import org.primefaces.model.file.UploadedFile;

import com.axonivy.utils.smart.workflow.components.chatbot.extraction.DocumentExtractor;
import com.axonivy.utils.smart.workflow.components.chatbot.extraction.ExtractionResult.Extracted;
import com.axonivy.utils.smart.workflow.components.chatbot.extraction.ExtractionResult.Failed;
import com.axonivy.utils.smart.workflow.components.chatbot.message.ChatbotError;
import com.axonivy.utils.smart.workflow.components.chatbot.message.SmartWorkflowErrorMessage;
import com.axonivy.utils.smart.workflow.components.chatbot.message.SmartWorkflowMessage;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotAttachments;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFile;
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
  }

  interface Variable {
    String ANSWER = "answer";
  }

  interface MessageUri {
    String READ_FILES = "/Dialogs/com/axonivy/utils/ai/components/Chatbot/ReadFilesMessage";
  }

  private final List<SmartWorkflowMessage> chatHistory = new ArrayList<>();
  private String userMessage;
  private SmartWorkflowErrorMessage error;

  private final ChatbotAttachments attachments = new ChatbotAttachments();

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
    if (question.isEmpty()) {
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
    Optional<ChatbotFile> file = attachments.removeFromList(id);
    file.ifPresent(this::postFile);
    reportAccepted(file.isPresent());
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
    if (!isAnswerPending()) {
      return;
    }
    SmartWorkflowMessage latest = chatHistory.getLast();
    if (latest.hasFile()) {
      extract(latest.getFile(), extractTo, extractInstructions, extractListener);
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

  private void extract(ChatbotFile document, ValueExpression extractTo, String instructions, MethodExpression listener) {
    Class<?> targetType;
    try {
      targetType = ValueExpressionUtils.findWritableType(elContext(), extractTo);
    } catch (ELException e) {
      failSetup(e, document, extractTo, listener);
      return;
    }
    switch (DocumentExtractor.performExtract(document, targetType, instructions)) {
      case Failed failed -> failExtraction(document, failed.error(), failed.retryAllowed());
      case Extracted extracted -> {
        try {
          extractTo.setValue(elContext(), extracted.object());
          notifyListener(listener);
        } catch (Exception e) {
          failSetup(e, document, extractTo, listener);
          return;
        }
        completeExtraction(document);
      }
    }
  }

  private void notifyListener(MethodExpression listener) {
    if (listener != null) {
      listener.invoke(elContext(), new Object[0]);
    }
  }

  private void failSetup(Exception cause, ChatbotFile document, ValueExpression extractTo, MethodExpression listener) {
    ChatbotError.EXTRACT_SETUP.log(cause, document.getName(), "extractTo " + extractTo.getExpressionString(),
        "extractListener " + (listener == null ? "none" : listener.getExpressionString()));
    failExtraction(document, ChatbotError.EXTRACT_SETUP, false);
  }

  private void failExtraction(ChatbotFile document, ChatbotError reason, boolean retryAllowed) {
    if (!retryAllowed) {
      document.release();
    }
    showError(reason, retryAllowed, document.getName());
  }

  private void completeExtraction(ChatbotFile document) {
    ICase currentCase = ICase.current();
    if (currentCase != null) {
      IvyDocumentService.storeInCaseFolder(
          currentCase, ChatbotConstant.UPLOAD_FOLDER, document.getName(), document.getContent());
    }
    document.release();
    String content = Ivy.cms().co(MessageUri.READ_FILES, List.of(1)) + "\n• " + document.getName();
    chatHistory.add(SmartWorkflowMessage.aiFileReport(content, List.of(document)));
    reportToClient(ClientParam.EXTRACTED, true);
  }

  private void postFile(ChatbotFile file) {
    post(SmartWorkflowMessage.userFile(file));
  }
}
