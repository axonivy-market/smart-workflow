package com.axonivy.utils.smart.workflow.components.chatbot.bean;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.primefaces.PrimeFaces;
import org.primefaces.event.FilesUploadEvent;
import org.primefaces.model.file.UploadedFile;

import com.axonivy.utils.smart.workflow.components.chatbot.message.AnswerBlockReason;
import com.axonivy.utils.smart.workflow.components.chatbot.message.SmartWorkflowErrorMessage;
import com.axonivy.utils.smart.workflow.components.chatbot.message.SmartWorkflowMessage;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotAttachments;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFile;
import com.axonivy.utils.smart.workflow.components.chatbot.utils.ChatbotUtils;
import static com.axonivy.utils.smart.workflow.components.chatbot.utils.ChatbotUtils.cmsText;
import com.axonivy.utils.smart.workflow.components.chatbot.utils.SubProcessCaller;
import com.axonivy.utils.smart.workflow.components.constants.ChatbotConstant;

import ch.ivyteam.ivy.environment.Ivy;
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
    String ACCEPTED = "accepted"; // read by AiChatbot.afterSend in chatbot.js
  }

  interface Variable {
    String ANSWER = "answer";
    String BLOCK_REASON = "blockReason";
  }

  interface Message {
    String ANSWER_FAILED = "Chatbot failed to answer the question.";
    String EMPTY_ANSWER = "Chatbot received an empty answer from the AI.";
  }

  interface Pattern {
    String ANSWER_BLOCKED = "Chatbot answer was blocked: %s";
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
    error = null;
    chatHistory.add(SmartWorkflowMessage.user(question));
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

  protected void reportAccepted(boolean accepted) {
    PrimeFaces.current().ajax().addCallbackParam(Param.ACCEPTED, accepted);
  }

  public void retry() {
    if (error != null && error.isRetryAllowed()) {
      error = null;
    }
  }

  public void answer() {
    answer(null, null);
  }

  /**
   * @param tools names of the tools the agent may call; passed per call, since one bean instance can serve several
   *          chatbots of a view
   * @param customSystemPrompt instructions appended to the agent's system message, may be empty
   */
  public void answer(List<String> tools, String customSystemPrompt) {
    if (!isAnswerPending()) {
      return;
    }
    // Callable processes only accept Ivy's own List type for List parameters.
    List<String> toolNames = ch.ivyteam.ivy.scripting.objects.List.create(
        String.class, tools == null ? List.of() : tools);
    try {
      Map<String, Object> result = SubProcessCaller.call(
          CHAT_SIGNATURE,
          Map.of(
              Param.QUERY, ChatbotUtils.toAgentQuery(chatHistory),
              Param.TOOLS, toolNames,
              Param.CUSTOM_SYSTEM_PROMPT, customSystemPrompt == null ? "" : customSystemPrompt));
      handleResults(result);
    } catch (Exception e) {
      Ivy.log().error(Message.ANSWER_FAILED, e);
      error = new SmartWorkflowErrorMessage(cmsText("ErrorMessage"));
    }
  }

  // stays true while answer() runs, so this relies on p:remoteCommand queuing its requests;
  // after a failure, retry() clears the error to make the question pending again
  private boolean isAnswerPending() {
    return error == null && !chatHistory.isEmpty() && chatHistory.getLast().isUser();
  }

  private void handleResults(Map<String, Object> result) {
    if (result.get(Variable.BLOCK_REASON) instanceof AnswerBlockReason reason) {
      Ivy.log().warn(String.format(Pattern.ANSWER_BLOCKED, reason));
      boolean questionRejected = reason == AnswerBlockReason.INPUT_GUARDRAIL;
      if (questionRejected) {
        userMessage = chatHistory.removeLast().getContent();
      }
      error = new SmartWorkflowErrorMessage(cmsText(reason.getCmsKey()), !questionRejected);
      return;
    }
    String answer = (String) result.get(Variable.ANSWER);
    if (answer == null || answer.isBlank()) {
      Ivy.log().warn(Message.EMPTY_ANSWER);
      error = new SmartWorkflowErrorMessage(cmsText("EmptyAnswerMessage"));
      return;
    }
    chatHistory.add(SmartWorkflowMessage.ai(answer));
  }
}
