package com.axonivy.utils.smart.workflow.components.chatbot.extraction;

import java.util.Map;

import com.axonivy.utils.smart.workflow.components.chatbot.message.ChatbotError;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFile;
import com.axonivy.utils.smart.workflow.components.chatbot.utils.AgentCall;
import com.axonivy.utils.smart.workflow.components.chatbot.utils.AgentResult;

import ch.ivyteam.ivy.scripting.objects.Binary;

public final class DocumentExtractor {

  private static final String SIGNATURE = "extractData(Binary,Class,String)";

  interface Param {
    String DOCUMENT = "document";
    String RESULT_TYPE = "resultType";
    String INSTRUCTIONS = "instructions";
  }

  interface Variable {
    String RESULT = "result";
  }

  private DocumentExtractor() {
  }

  public static AgentResult performExtract(ChatbotFile document, Class<?> targetType, String instructions) {
    return AgentCall.ask(
        SIGNATURE,
        Map.of(
            Param.DOCUMENT, new Binary(document.getContent()),
            Param.RESULT_TYPE, targetType,
            Param.INSTRUCTIONS, instructions == null ? "" : instructions),
        Variable.RESULT,
        targetType,
        ChatbotError.EXTRACT_FAILED,
        document.getName());
  }
}
