package com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal;

import com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.StructuredText.Edit;

public record DecodedText(String text, int[] offsets) {

  public int sourceOffset(int position) {
    return offsets[position];
  }

  Edit toSource(Edit edit, int rawStart, Escaping escaping) {
    return new Edit(rawStart + sourceOffset(edit.start()), rawStart + sourceOffset(edit.end()),
        escaping.encode(edit.replacement()));
  }
}
