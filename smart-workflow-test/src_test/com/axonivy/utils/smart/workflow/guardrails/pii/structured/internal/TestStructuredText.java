package com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.StructuredText.Edit;

class TestStructuredText {

  @Test
  void appliesEditsGivenInAnyOrder() {
    var edits = List.of(new Edit(4, 6, "D"), new Edit(0, 1, "AAA"), new Edit(1, 2, ""), new Edit(6, 6, "!"));

    assertThat(StructuredText.apply("abcdef", text -> edits)).isEqualTo("AAAcdD!");
  }

  @Test
  void withoutEdits_keepsText() {
    assertThat(StructuredText.apply("abc", text -> List.of())).isEqualTo("abc");
  }

  static Stream<List<Edit>> invalidEdits() {
    return Stream.of(
        List.of(new Edit(0, 3, "x"), new Edit(2, 4, "y")),
        List.of(new Edit(-1, 1, "x")),
        List.of(new Edit(2, 1, "x")),
        List.of(new Edit(5, 7, "x")));
  }

  @ParameterizedTest
  @MethodSource("invalidEdits")
  void rejectsOverlapAndOutOfRange_withoutRevealingContent(List<Edit> edits) {
    assertThatThrownBy(() -> StructuredText.apply("secret", text -> edits))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageNotContaining("secret");
  }
}
