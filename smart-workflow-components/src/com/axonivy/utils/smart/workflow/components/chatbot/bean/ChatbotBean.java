package com.axonivy.utils.smart.workflow.components.chatbot.bean;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.primefaces.PrimeFaces;
import org.primefaces.event.FilesUploadEvent;
import org.primefaces.model.file.UploadedFile;

import com.axonivy.utils.smart.workflow.components.chatbot.extraction.DocumentExtractedEvent;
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
import com.axonivy.utils.smart.workflow.components.constants.ChatbotConstant;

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

  interface Param {
    String QUERY = "query";
    String TOOLS = "tools";
    String CUSTOM_SYSTEM_PROMPT = "customSystemPrompt";
  }

  public interface ClientFlag {
    String ACCEPTED = "accepted";
    String EXTRACTED = "extracted";
    String BLOCKED_QUESTION = "blockedQuestion";
  }

  interface Variable {
    String ANSWER = "answer";
  }

  interface Message {
    String ANSWER_FAILED = "Chatbot failed to answer the question.";
    String EMPTY_ANSWER = "Chatbot received an empty answer from the AI.";
    String ANSWER_BLOCKED = "Chatbot answer was blocked: %s";
    String LISTENER_FAILED = "Chatbot extracted the data of '%s', but its 'extractListener' %s failed.";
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
    attachments.remove(id);
  }

  public void sendFile(String id) {
    Optional<ChatbotFile> file = attachments.take(id);
    file.ifPresent(this::postFile);
    reportAccepted(file.isPresent());
  }

  protected void reportAccepted(boolean accepted) {
    report(ClientFlag.ACCEPTED, accepted);
  }

  protected void report(String clientFlag, Object value) {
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

  public void answer() {
    answer(null, null);
  }

  public void answer(List<String> tools, String customSystemPrompt) {
    answer(tools, customSystemPrompt, null, null, null);
  }

  public void answer(List<String> tools, String customSystemPrompt, Object extractTo, String extractInstructions,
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
        Variable.ANSWER);
    switch (result) {
      case AgentResult.Failed failed -> {
        Ivy.log().error(Message.ANSWER_FAILED, failed.cause());
        showError(ChatbotError.ANSWER_FAILED, true);
      }
      case AgentResult.Blocked blocked -> handleBlocked(blocked.reason());
      case AgentResult.Answered answered -> handleAnswer(answered.value());
    }
  }

  private void handleBlocked(ChatbotError reason) {
    Ivy.log().warn(String.format(Message.ANSWER_BLOCKED, reason));
    boolean questionRejected = reason == ChatbotError.INPUT_GUARDRAIL;
    if (questionRejected) {
      userMessage = chatHistory.removeLast().getContent();
      report(ClientFlag.BLOCKED_QUESTION, userMessage);
    }
    showError(reason, !questionRejected);
  }

  private void handleAnswer(Object value) {
    if (!(value instanceof String answer) || answer.isBlank()) {
      Ivy.log().warn(Message.EMPTY_ANSWER);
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

  private void extract(ChatbotFile document, Object extractTo, String instructions, MethodExpression listener) {
    switch (DocumentExtractor.extract(document, extractTo, instructions)) {
      case Failed failed -> fail(document, failed.error(), failed.retryAllowed());
      case Extracted extracted -> {
        try {
          notifyListener(listener, document, extracted.object());
        } catch (Exception e) {
          Ivy.log().error(String.format(Message.LISTENER_FAILED, document.getName(), listener.getExpressionString()), e);
          fail(document, ChatbotError.EXTRACT_SETUP, false);
          return;
        }
        completeExtraction(document);
      }
    }
  }

  private void notifyListener(MethodExpression listener, ChatbotFile document, Object extracted) {
    if (listener != null) {
      listener.invoke(elContext(), new Object[] {new DocumentExtractedEvent(extracted, document.getName())});
    }
  }

  private void fail(ChatbotFile document, ChatbotError reason, boolean retryAllowed) {
    if (!retryAllowed) {
      document.release();
    }
    showError(reason, retryAllowed, document.getName());
  }

  private void completeExtraction(ChatbotFile document) {
    document.storeInCase();
    document.release();
    String content = Ivy.cms().co(MessageUri.READ_FILES, List.of(1)) + "\n• " + document.getName();
    chatHistory.add(SmartWorkflowMessage.aiFileReport(content, List.of(document)));
    report(ClientFlag.EXTRACTED, true);
  }

  private void postFile(ChatbotFile file) {
    post(SmartWorkflowMessage.userFile(file));
  }
}
