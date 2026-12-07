package com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.json;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.Escaping;
import com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.NoEscaping;
import com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.Scanner;
import com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.Scanner.Scan;
import com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.Scanner.Span;
import com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.Scanner.Value;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.json.JsonMapper;

public final class JsonScanner implements Scanner {

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private static final Escaping JSON_STRING = new JsonStringEscaping();

  private static final Escaping NO_ESCAPING = new NoEscaping();

  @Override
  public Scan scan(String text, List<Span> claimed, boolean topLevel) {
    List<Span> blocks = blocks(text, topLevel);
    List<Value> values = new ArrayList<>();
    for (Span block : blocks) {
      for (Span string : strings(text, block)) {
        values.add(new Value(string.start(), string.end(), JSON_STRING, JSON_STRING));
      }
      // a masked number becomes a bare placeholder, as in plain text: the block is no longer valid JSON,
      // but restoring puts the original number back as a number
      for (Span number : numbers(text, block)) {
        values.add(new Value(number.start(), number.end(), NO_ESCAPING, NO_ESCAPING));
      }
    }
    return new Scan(blocks, values);
  }

  private static List<Span> blocks(String text, boolean topLevel) {
    if (isStringLiteral(text.strip())) {
      int start = text.indexOf('"');
      return List.of(new Span(start, start + text.strip().length()));
    }
    List<Span> blocks = new ArrayList<>();
    char[] chars = text.toCharArray();
    int[] candidates = bracketEnds(chars);
    int[] ends = new int[chars.length];
    int wholeLength = topLevel ? text.strip().length() : -1;
    int quote = -1;
    for (int i = 0; i < chars.length; i++) {
      if (candidates[i] == 0) {
        continue;
      }
      if (ends[i] == 0) {
        parseJson(chars, i, candidates[i], ends);
      }
      int end = ends[i];
      if (end < 0) {
        continue;
      }
      if (quote < i) {
        quote = text.indexOf('"', i);
        quote = quote < 0 ? chars.length : quote;
      }

      if (quote < end || end - i == wholeLength) {
        blocks.add(new Span(i, end));
        i = end - 1;
      }
    }
    return blocks;
  }

  private static boolean isStringLiteral(String text) {
    if (!text.startsWith("\"") || !text.endsWith("\"")) {
      return false;
    }
    try {
      return JSON.readTree(text).isString();
    } catch (RuntimeException ex) {
      return false;
    }
  }

  private static int[] bracketEnds(char[] chars) {
    int maxDepth = JSON.tokenStreamFactory().streamReadConstraints().getMaxNestingDepth();
    int[] ends = new int[chars.length];
    List<Deque<int[]>> open = List.of(new ArrayDeque<>(), new ArrayDeque<>());
    int quotes = 0;
    int backslashes = 0;
    for (int i = 0; i < chars.length; i++) {
      char c = chars[i];
      if (c == '"' && backslashes % 2 == 0) {
        quotes ^= 1;
      }
      backslashes = c == '\\' ? backslashes + 1 : 0;
      Deque<int[]> stack = open.get(quotes);
      if (c == '{' || c == '[') {
        stack.push(new int[] {i, 1});
      } else if ((c == '}' || c == ']') && !stack.isEmpty()) {
        int[] opener = stack.pop();
        if (chars[opener[0]] != (c == '}' ? '{' : '[')) {
          stack.clear();
          continue;
        }
        if (opener[1] <= maxDepth) {
          ends[opener[0]] = i + 1;
        }
        if (!stack.isEmpty()) {
          stack.peek()[1] = Math.max(stack.peek()[1], opener[1] + 1);
        }
      }
    }
    return ends;
  }

  private static void parseJson(char[] chars, int start, int end, int[] ends) {
    Deque<Integer> open = new ArrayDeque<>();
    try (JsonParser parser = JSON.createParser(chars, start, end - start)) {
      do {
        JsonToken token = parser.nextToken();
        if (token == null) {
          break;
        }
        if (token.isStructStart()) {
          open.push(start + (int) parser.currentTokenLocation().getCharOffset());
        } else if (token.isStructEnd()) {
          ends[open.pop()] = start + (int) parser.currentLocation().getCharOffset();
        } else if (token == JsonToken.VALUE_STRING) {
          parser.getString();
        }
      } while (!open.isEmpty());
    } catch (RuntimeException ex) {
    }
    open.forEach(position -> ends[position] = -1);
    if (ends[start] == 0) {
      ends[start] = -1;
    }
  }

  private static List<Span> numbers(String text, Span block) {
    List<Span> numbers = new ArrayList<>();
    try (JsonParser parser = JSON.createParser(text.substring(block.start(), block.end()))) {
      for (JsonToken token = parser.nextToken(); token != null; token = parser.nextToken()) {
        if (token.isNumeric()) {
          int start = block.start() + (int) parser.currentTokenLocation().getCharOffset();
          numbers.add(new Span(start, start + parser.getString().length()));
        }
      }
    } catch (RuntimeException ex) {
      // the block was validated before, keep the numbers found so far
    }
    return numbers;
  }

  private static List<Span> strings(String text, Span block) {
    List<Span> strings = new ArrayList<>();

    for (int i = text.indexOf('"', block.start()); i >= 0 && i < block.end(); i = text.indexOf('"', i + 1)) {
      int start = i + 1;
      int end = start;
      while (text.charAt(end) != '"') {
        end += text.charAt(end) == '\\' ? 2 : 1;
      }
      strings.add(new Span(start, end));
      i = end;
    }
    return strings;
  }
}
