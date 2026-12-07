package com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal;

public final class NoEscaping implements Escaping {

  @Override
  public DecodedText decode(String raw) {
    int[] offsets = new int[raw.length() + 1];
    for (int i = 0; i < offsets.length; i++) {
      offsets[i] = i;
    }
    return new DecodedText(raw, offsets);
  }

  @Override
  public String encode(String value) {
    return value;
  }
}
