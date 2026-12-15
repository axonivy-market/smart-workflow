package com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.json;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TestJsonStringEscaping {

  private final JsonStringEscaping escaping = new JsonStringEscaping();

  @Test
  void decode_mapsEscapesToTheirStart() {
    var decoded = escaping.decode("a\\n\\\"b\\u0041c");

    assertThat(decoded.text()).isEqualTo("a\n\"bAc");
    assertThat(decoded.offsets()).startsWith(0, 1, 3, 5, 6, 12, 13);
    assertThat(decoded.sourceOffset(decoded.text().length())).isEqualTo(13);
  }

  @Test
  void decode_mapsEscapedSurrogatePair() {
    var decoded = escaping.decode("\\ud83d\\ude00x");

    assertThat(decoded.text()).isEqualTo("\uD83D\uDE00x");
    assertThat(decoded.offsets()).startsWith(0, 6, 12, 13);
  }

  @Test
  void encode_escapesQuotesBackslashesAndControlCharacters() {
    assertThat(escaping.encode("a<b>&\"c'\\d\te\nf\rg")).isEqualTo("a<b>&\\\"c'\\\\d\\te\\nf\\rg");
  }
}
