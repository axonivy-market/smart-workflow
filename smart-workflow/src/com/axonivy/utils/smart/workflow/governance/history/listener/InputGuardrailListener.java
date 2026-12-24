package com.axonivy.utils.smart.workflow.governance.history.listener;

import java.util.Optional;
import java.util.stream.Collectors;

import com.axonivy.utils.smart.workflow.governance.history.recorder.GuardrailExecutionRecorder;
import com.axonivy.utils.smart.workflow.guardrails.adapter.GuardrailInspectionText;
import com.axonivy.utils.smart.workflow.guardrails.pii.PiiDetector;

import dev.langchain4j.guardrail.GuardrailResult.Failure;
import dev.langchain4j.observability.api.event.InputGuardrailExecutedEvent;
import dev.langchain4j.observability.api.listener.InputGuardrailExecutedListener;

public class InputGuardrailListener implements InputGuardrailExecutedListener {

  private final GuardrailExecutionRecorder recorder;

  public InputGuardrailListener(GuardrailExecutionRecorder recorder) {
    this.recorder = recorder;
  }

  @Override
  public void onEvent(InputGuardrailExecutedEvent event) {
    String guardrailName = event.guardrailName();
    String result = event.result().result().name();
    String rawMessage = Optional.ofNullable(event.request())
        .map(r -> r.userMessage())
        .map(GuardrailInspectionText::text)
        .orElse(null);

    String message = maskForHistory(rawMessage);
    String failureMessage = event.result().failures().stream()
        .map(Failure::message)
        .filter(m -> m != null && !m.isBlank())
        .collect(Collectors.joining("; "));
    long durationMs = event.duration().toMillis();
    recorder.recordGuardrail(guardrailName, "INPUT", result, message,
        failureMessage.isEmpty() ? null : failureMessage, durationMs);
  }

  private static String maskForHistory(String rawMessage) {
    try {
      return rawMessage != null ? PiiDetector.detectAndMask(rawMessage).maskedText() : null;
    } catch (IllegalStateException ex) {
      return null;
    }
  }
}
