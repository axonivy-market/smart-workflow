package com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.StructuredText.Edit;
import com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.json.JsonStringEscaping;

class TestDecodedText {

  @Test
  void toSource_shiftsByTheRawStartAndEncodes() {
    var decoded = new JsonStringEscaping().decode("x\\nabc");

    var edit = decoded.toSource(new Edit(2, 5, "\"q\""), 10, new JsonStringEscaping());

    assertThat(edit).isEqualTo(new Edit(13, 16, "\\\"q\\\""));
  }
}
