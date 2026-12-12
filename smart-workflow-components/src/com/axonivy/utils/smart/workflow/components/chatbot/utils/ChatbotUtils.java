package com.axonivy.utils.smart.workflow.components.chatbot.utils;
import java.util.List;
import java.util.Locale;

import com.axonivy.utils.smart.workflow.components.chatbot.message.SmartWorkflowMessage;

import ch.ivyteam.ivy.environment.Ivy;
import tools.jackson.databind.json.JsonMapper;

public final class ChatbotUtils {
  static final int MAX_HISTORY_MESSAGES = 20;

  private static final String CMS = "/Dialogs/com/axonivy/utils/ai/components/Chatbot/%s";

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private ChatbotUtils() {
  }

  record Turn(String role, String content) {}

  record AgentQuery(List<Turn> chatHistory, String latestUserMessage) {}

  public static String toAgentQuery(List<SmartWorkflowMessage> chatHistory) {
    // the last message is the one to answer; the ones before it are its context
    int latest = chatHistory.size() - 1;
    List<Turn> turns = chatHistory.subList(Math.max(0, latest - MAX_HISTORY_MESSAGES), latest)
        .stream()
        .map(message -> new Turn(message.getRole().name().toLowerCase(Locale.ROOT), message.getContent()))
        .toList();
    return JSON.writeValueAsString(new AgentQuery(turns, chatHistory.get(latest).getContent()));
  }

  public static String cmsText(String key, Object... args) {
    String uri = String.format(CMS, key);
    return args.length == 0 ? Ivy.cms().co(uri) : Ivy.cms().co(uri, List.of(args));
  }
}
