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

  public static ExtractionResult extract(ChatbotFile document, Object extractTo, String instructions) {
    Class<?> resultType;
    try {
      resultType = toClass(extractTo);
    } catch (IllegalArgumentException e) {
      ChatbotError.EXTRACT_SETUP.log(e, document.getName(), "extractTo " + extractTo);
      return new Failed(ChatbotError.EXTRACT_SETUP, false);
    }
    AgentResult result = AgentCall.ask(
        SIGNATURE,
        Map.of(
            Param.DOCUMENT, new Binary(document.getContent()),
            Param.RESULT_TYPE, resultType,
            Param.INSTRUCTIONS, instructions == null ? "" : instructions),
        Variable.RESULT);
    return switch (result) {
      case AgentResult.Failed failed -> {
        ChatbotError.EXTRACT_FAILED.log(failed.cause(), document.getName());
        yield new Failed(ChatbotError.EXTRACT_FAILED, true);
      }
      case AgentResult.Blocked blocked -> {
        blocked.reason().log(document.getName());
        yield new Failed(toExtractError(blocked.reason()), true);
      }
      case AgentResult.Answered answered -> verifyResultType(answered.value(), document.getName(), resultType);
    };
  }

  private static ExtractionResult verifyResultType(Object extracted, String fileName, Class<?> resultType) {
    if (!resultType.isInstance(extracted)) {
      String returned = extracted == null ? "nothing" : extracted.getClass().getName();
      ChatbotError.EXTRACT_FAILED.log(fileName, "expected " + resultType.getName() + ", but the AI returned " + returned);
      return new Failed(ChatbotError.EXTRACT_FAILED, true);
    }
    return new Extracted(extracted);
  }

  private static ChatbotError toExtractError(ChatbotError reason) {
    return reason == ChatbotError.CIRCUIT_BREAKER ? reason : ChatbotError.EXTRACT_GUARDRAIL;
  }

  private static Class<?> toClass(Object type) {
    if (type instanceof Class<?> clazz) {
      return clazz;
    }
    if (type instanceof String name && !name.isBlank()) {
      return loadClass(name.trim());
    }
    throw new IllegalArgumentException("Neither a class nor the name of a class: " + type);
  }

  private static Class<?> loadClass(String name) {
    try {
      return Class.forName(name, true, Thread.currentThread().getContextClassLoader());
    } catch (ClassNotFoundException | LinkageError notInRequestProject) {
      try {
        return Class.forName(name, true, DocumentExtractor.class.getClassLoader());
      } catch (ClassNotFoundException | LinkageError notFound) {
        throw new IllegalArgumentException("Class not found: " + name, notFound);
      }
    }
  }
}
