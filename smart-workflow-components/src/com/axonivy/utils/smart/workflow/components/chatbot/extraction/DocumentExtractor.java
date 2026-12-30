package com.axonivy.utils.smart.workflow.components.chatbot.extraction;

import java.util.Map;

import com.axonivy.utils.smart.workflow.components.chatbot.extraction.ExtractionResult.Extracted;
import com.axonivy.utils.smart.workflow.components.chatbot.extraction.ExtractionResult.Failed;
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

  public static ExtractionResult performExtract(ChatbotFile document, Class<?> targetType, String instructions) {
    AgentResult result = AgentCall.ask(
        SIGNATURE,
        Map.of(
            Param.DOCUMENT, new Binary(document.getContent()),
            Param.RESULT_TYPE, targetType,
            Param.INSTRUCTIONS, instructions == null ? "" : instructions),
        Variable.RESULT,
        ChatbotError.EXTRACT_FAILED,
        document.getName());
    return switch (result) {
      case AgentResult.Failed failed -> new Failed(toExtractError(failed.error()), true);
      case AgentResult.Answered answered -> verifyTargetType(answered.value(), document.getName(), targetType);
    };
  }

  private static ExtractionResult verifyTargetType(Object extracted, String fileName, Class<?> targetType) {
    if (!targetType.isInstance(extracted)) {
      String returned = extracted == null ? "nothing" : extracted.getClass().getName();
      ChatbotError.EXTRACT_FAILED.log(fileName, "expected " + targetType.getName() + ", but the AI returned " + returned);
      return new Failed(ChatbotError.EXTRACT_FAILED, true);
    }
    return new Extracted(extracted);
  }

  private static ChatbotError toExtractError(ChatbotError error) {
    return switch (error) {
      case INPUT_GUARDRAIL, OUTPUT_GUARDRAIL -> ChatbotError.EXTRACT_GUARDRAIL;
      default -> error;
    };
  }
}
