package com.axonivy.utils.smart.workflow.components.chatbot.extraction;

import java.util.Map;

import com.axonivy.utils.smart.workflow.components.chatbot.extraction.ExtractionResult.Extracted;
import com.axonivy.utils.smart.workflow.components.chatbot.extraction.ExtractionResult.Failed;
import com.axonivy.utils.smart.workflow.components.chatbot.message.AnswerBlockReason;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFile;
import com.axonivy.utils.smart.workflow.components.chatbot.utils.AgentCall;
import com.axonivy.utils.smart.workflow.components.chatbot.utils.AgentResult;

import ch.ivyteam.ivy.environment.Ivy;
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

  public interface CmsKey {
    String SETUP_ERROR = "ExtractSetupErrorMessage";
    String ERROR = "ExtractErrorMessage";
    String GUARDRAIL = "ExtractGuardrailMessage";
  }

  interface Pattern {
    String RESULT_TYPE_INVALID = "Chatbot cannot extract the data of '%s': its attribute 'extractTo' must be a class or the name of a class, but is: %s";
    String FAILED = "Chatbot failed to extract the data of '%s'.";
    String BLOCKED = "Chatbot extraction of '%s' was blocked: %s";
    String MISMATCH = "Chatbot expected the data of '%s' to be extracted to %s, but the AI returned: %s";
  }

  private DocumentExtractor() {
  }

  public static ExtractionResult extract(ChatbotFile document, Object extractTo, String instructions) {
    Class<?> resultType;
    try {
      resultType = toClass(extractTo);
    } catch (IllegalArgumentException e) {
      Ivy.log().error(String.format(Pattern.RESULT_TYPE_INVALID, document.getName(), extractTo), e);
      return new Failed(CmsKey.SETUP_ERROR, false);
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
        Ivy.log().error(String.format(Pattern.FAILED, document.getName()), failed.cause());
        yield new Failed(CmsKey.ERROR, true);
      }
      case AgentResult.Blocked blocked -> {
        Ivy.log().warn(String.format(Pattern.BLOCKED, document.getName(), blocked.reason()));
        yield new Failed(blockedCmsKey(blocked.reason()), true);
      }
      case AgentResult.Answered answered -> check(answered.value(), document.getName(), resultType);
    };
  }

  private static ExtractionResult check(Object extracted, String fileName, Class<?> resultType) {
    if (!resultType.isInstance(extracted)) {
      String returned = extracted == null ? "nothing" : extracted.getClass().getName();
      Ivy.log().warn(String.format(Pattern.MISMATCH, fileName, resultType.getName(), returned));
      return new Failed(CmsKey.ERROR, true);
    }
    return new Extracted(extracted);
  }

  private static String blockedCmsKey(AnswerBlockReason reason) {
    return switch (reason) {
      case INPUT_GUARDRAIL, OUTPUT_GUARDRAIL -> CmsKey.GUARDRAIL;
      case CIRCUIT_BREAKER -> reason.getCmsKey();
    };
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
