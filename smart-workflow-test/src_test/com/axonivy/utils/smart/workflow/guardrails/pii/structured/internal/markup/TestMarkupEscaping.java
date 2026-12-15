package com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.markup;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TestMarkupEscaping {

  private final MarkupEscaping escaping = new MarkupEscaping();

  @Test
  void decode_mapsEntitiesToTheirStart() {
    var decoded = escaping.decode("a&amp;b&#64;&#x41;c");

    assertThat(decoded.text()).isEqualTo("a&b@Ac");
    assertThat(decoded.offsets()).startsWith(0, 1, 6, 7, 12, 18, 19);
  }

  @Test
  void decode_mapsBothHalvesOfASurrogatePairToOneEntity() {
    var decoded = escaping.decode("&#128512;x");

    assertThat(decoded.text()).isEqualTo("\uD83D\uDE00x");
    assertThat(decoded.offsets()).startsWith(0, 0, 9, 10);
  }

  @ParameterizedTest
  @ValueSource(strings = {"&eacute;", "&unknown;", "&#9999999;", "& ", "&amp", ""})
  void decode_keepsWhatItDoesNotDecode(String raw) {
    var decoded = escaping.decode(raw);

    assertThat(decoded.text()).isEqualTo(raw);
    assertThat(decoded.sourceOffset(raw.length())).isEqualTo(raw.length());
  }

  @Test
  void encode_escapesForTextAndAttributes() {
    assertThat(escaping.encode("a<b>&\"c'\\d\te\nf\rg"))
        .isEqualTo("a&lt;b&gt;&amp;&quot;c&#39;\\d&#9;e&#10;f&#13;g");
  }
}
