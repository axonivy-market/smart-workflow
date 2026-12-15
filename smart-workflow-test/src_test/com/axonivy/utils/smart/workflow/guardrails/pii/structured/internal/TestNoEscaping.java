package com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TestNoEscaping {

  private final Escaping escaping = new NoEscaping();

  @Test
  void decode_keepsTextAndPositions() {
    var decoded = escaping.decode("a&amp;\\n");

    assertThat(decoded.text()).isEqualTo("a&amp;\\n");
    assertThat(decoded.offsets()).containsExactly(0, 1, 2, 3, 4, 5, 6, 7, 8);
  }

  @Test
  void encode_isUnchanged() {
    String value = "a<b>&\"c'\\d\te\nf\rg";
    assertThat(escaping.encode(value)).isEqualTo(value);
  }
}
