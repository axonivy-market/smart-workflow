package com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal;

public interface Escaping {

  DecodedText decode(String raw);

  String encode(String value);
}
