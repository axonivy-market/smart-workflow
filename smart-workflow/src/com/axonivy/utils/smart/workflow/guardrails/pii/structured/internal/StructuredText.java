package com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

import com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.Scanner.Scan;
import com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.Scanner.Span;
import com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.Scanner.Value;
import com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.json.JsonScanner;
import com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.markup.MarkupScanner;

public final class StructuredText {

  private static final int MAX_DEPTH = 16;

  private static final List<Scanner> SCANNERS = List.of(new JsonScanner(), new MarkupScanner());

  private StructuredText() {}

  public record Edit(int start, int end, String replacement) {}

  /**
   * @throws IllegalStateException if the text holds structured values encoded more than {@value #MAX_DEPTH}
   *         times: their encoded raw text could hide a value from the editor
   */
  public static String apply(String text, Function<String, List<Edit>> editor) {
    return applyEdits(text, edits(text, editor, 0));
  }

  private static List<Edit> edits(String text, Function<String, List<Edit>> editor, int depth) {
    List<Edit> edits = new ArrayList<>();
    List<Span> claimed = new ArrayList<>();
    List<Span> covered = new ArrayList<>();
    for (Scanner scanner : SCANNERS) {
      Scan scan = scanner.scan(text, List.copyOf(claimed), depth == 0);
      for (Value value : scan.values()) {
        DecodedText decoded = value.decoding().decode(text.substring(value.start(), value.end()));
        if (decoded.text().length() == text.length()) {
          continue;
        }
        if (depth >= MAX_DEPTH) {
          throw new IllegalStateException("Structured text is nested deeper than " + MAX_DEPTH + " levels");
        }
        nestedEdits(decoded, value.start(), value.encoding(), editor, depth, edits);
        covered.add(new Span(value.start(), value.end()));
      }
      claimed.addAll(scan.covered());
      claimed.sort(Comparator.comparingInt(Span::start));
      covered.addAll(scan.covered());
    }
    covered.sort(Comparator.comparingInt(Span::start));
    int position = 0;
    for (Span span : covered) {
      gapEdits(text, position, span.start(), editor, edits);
      position = Math.max(position, span.end());
    }
    gapEdits(text, position, text.length(), editor, edits);
    return edits;
  }

  private static void nestedEdits(DecodedText decoded, int rawStart, Escaping escaping,
      Function<String, List<Edit>> editor, int depth, List<Edit> edits) {
    for (Edit edit : edits(decoded.text(), editor, depth + 1)) {
      edits.add(decoded.toSource(edit, rawStart, escaping));
    }
  }

  private static void gapEdits(String text, int start, int end, Function<String, List<Edit>> editor,
      List<Edit> edits) {
    if (start < end) {
      editor.apply(text.substring(start, end)).forEach(edit -> edits.add(
          new Edit(start + edit.start(), start + edit.end(), edit.replacement())));
    }
  }

  private static String applyEdits(String text, List<Edit> edits) {
    List<Edit> ordered = new ArrayList<>(edits);
    ordered.sort(Comparator.comparingInt(Edit::start));
    StringBuilder result = new StringBuilder(text.length());
    int position = 0;
    for (Edit edit : ordered) {
      if (edit.start() < position || edit.end() < edit.start() || edit.end() > text.length()) {
        throw new IllegalArgumentException("Invalid edit [" + edit.start() + ", " + edit.end() + ") at position "
            + position + " of a text of length " + text.length());
      }
      result.append(text, position, edit.start()).append(edit.replacement());
      position = edit.end();
    }
    return result.append(text, position, text.length()).toString();
  }
}
