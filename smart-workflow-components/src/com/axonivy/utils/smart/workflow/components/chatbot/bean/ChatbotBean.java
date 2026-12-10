package com.axonivy.utils.smart.workflow.components.chatbot.bean;

import static com.axonivy.utils.smart.workflow.components.chatbot.utils.ChatbotUtils.cmsText;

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
import com.axonivy.utils.smart.workflow.components.chatbot.message.AnswerBlockReason;
import com.axonivy.utils.smart.workflow.components.chatbot.message.SmartWorkflowErrorMessage;
import com.axonivy.utils.smart.workflow.components.chatbot.message.SmartWorkflowMessage;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotAttachments;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFile;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFileType;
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
    String EXTRACT_SUCCESS = "ExtractSuccessMessage";
    String DROP_HINT = "DropHint";
  }

  private List<SmartWorkflowMessage> chatHistory = new ArrayList<>();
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
    return MAX_MESSAGE_LENGTH;
  }

  public void sendMessage() {
    String question = userMessage == null ? "" : userMessage.trim();
    if (question.isEmpty()) {
      reportAccepted(false);
      return;
    }
    post(SmartWorkflowMessage.user(question));
    attachments.stopSendingAll();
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
    attachments.stopSendingAll();
    Optional<ChatbotFile> file = attachments.take(id);
    file.ifPresent(this::postFile);
    reportAccepted(file.isPresent());
  }

  public void sendAllFiles() {
    Optional<ChatbotFile> first = attachments.startSendingAll();
    first.ifPresent(this::postFile);
    reportAccepted(first.isPresent());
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
  }

  public void answer() {
    answer(null, null);
  }

  public void answer(List<String> tools, String customSystemPrompt) {
    answer(tools, customSystemPrompt, null, null, null);
  }

  public void answer(List<String> tools, String customSystemPrompt,
      Object extractTo, String extractInstructions, MethodExpression extractListener) {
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

  private void extract(ChatbotFile document, Object extractTo, String instructions, MethodExpression listener) {
    switch (DocumentExtractor.extract(document, extractTo, instructions)) {
      case Failed failed -> fail(document, failed.cmsKey(), failed.retryAllowed());
      case Extracted extracted -> {
        try {
          notifyListener(listener, document, extracted.object());
        } catch (Exception e) {
          Ivy.log().error(String.format(Pattern.LISTENER_FAILED, document.getName(), listener.getExpressionString()), e);
          fail(document, DocumentExtractor.CmsKey.SETUP_ERROR, false);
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

  private void fail(ChatbotFile document, String cmsKey, boolean retryAllowed) {
    if (!retryAllowed) {
      document.release();
      attachments.stopSendingAll();
    }
    showError(cmsKey, retryAllowed, document.getName());
  }

  private void completeExtraction(ChatbotFile document) {
    document.release();
    chatHistory.add(SmartWorkflowMessage.ai(cmsText(CmsKey.EXTRACT_SUCCESS, document.getName())));
    report(ClientFlag.EXTRACTED, true);
    sendNextFile();
  }

  private void sendNextFile() {
    attachments.nextToSend().ifPresent(next -> {
      postFile(next);
      report(ClientFlag.NEXT_FILE_PENDING, true);
    });
  }

  private void postFile(ChatbotFile file) {
    post(SmartWorkflowMessage.userFile(file));
  }
}
