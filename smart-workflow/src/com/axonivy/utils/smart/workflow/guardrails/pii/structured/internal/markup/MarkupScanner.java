package com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.markup;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.Escaping;
import com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.NoEscaping;
import com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.Scanner;

public final class MarkupScanner implements Scanner {

  private record Part(int start, int end, boolean markup) {}

  private static final Escaping MARKUP_ESCAPING = new MarkupEscaping();
  private static final Escaping NO_ESCAPING = new NoEscaping();

  private static final Pattern MARKUP = Pattern.compile(
      "(?<comment><!--)|(?<cdata><!\\[CDATA\\[)|(?<declaration><[!?][^<>]*+>)"
          + "|(?<close></[\\p{L}_][\\p{L}\\p{N}_.:\\-]*+\\s*+>)|<[\\p{L}_][\\p{L}\\p{N}_.:\\-]*+");

  private static final Pattern ATTRIBUTE = Pattern.compile(
      "\\s++[^\\s\"'<>/=,;+.\\-0-9][^\\s\"'<>/=,;]*+"
          + "(?:\\s*+=\\s*+(?:\"(?<quoted>[^\"]*+)\"|'(?<single>[^']*+)'|(?<bare>[^\\s\"'=<>`]++)))?");

  private static final Pattern CLOSE_TAG = Pattern.compile("</([\\p{L}_][\\p{L}\\p{N}_.:\\-]*+)\\s*+>");

  private static final Pattern TAG_END = Pattern.compile("\\s*+(?<empty>/?)>");

  @Override
  public Scan scan(String text, List<Span> claimed, boolean topLevel) {
    List<Value> values = parts(text, claimed).stream()
        .map(part -> new Value(part.start(), part.end(), MARKUP_ESCAPING,
            part.markup() ? MARKUP_ESCAPING : NO_ESCAPING))
        .toList();
    return new Scan(List.of(), values);
  }

  private static List<Part> parts(String text, List<Span> jsonBlocks) {
    char[] filled = text.toCharArray();
    jsonBlocks.forEach(b -> Arrays.fill(filled, b.start(), b.end(), '_'));
    String markup = new String(filled);
    List<Part> values = new ArrayList<>();
    Matcher token = MARKUP.matcher(markup);
    int textStart = 0;
    int openElements = 0;
    Set<String> unterminated = new HashSet<>();
    Map<String, Integer> lastClose = lastCloseTags(markup);
    for (int from = 0; token.find(from);) {
      List<Part> attributes = new ArrayList<>();
      int end = token.end();
      boolean opens = false;
      String terminator = token.group("comment") != null ? "-->" : token.group("cdata") != null ? "]]>" : null;
      if (terminator != null) {
        int close = unterminated.contains(terminator) ? -1 : markup.indexOf(terminator, end);
        if (close < 0) {
          unterminated.add(terminator);
          from = token.start() + 1;
          continue;
        }
        end = close + terminator.length();
      } else if (token.group("declaration") == null && token.group("close") == null) {
        Matcher attribute = ATTRIBUTE.matcher(markup).region(end, markup.length());
        while (attribute.lookingAt()) {
          for (String group : List.of("quoted", "single", "bare")) {
            if (attribute.start(group) >= 0) {
              attributes.add(new Part(attribute.start(group), attribute.end(group), true));
            }
          }
          end = attribute.end();
          attribute.region(end, markup.length());
        }
        Matcher tagEnd = TAG_END.matcher(markup).region(end, markup.length());
        if (!tagEnd.lookingAt()) {
          from = token.start() + 1;
          continue;
        }
        end = tagEnd.end();
        // void elements such as <br> and generics such as List<String> are never closed
        opens = tagEnd.group("empty").isEmpty()
            && lastClose.getOrDefault(token.group().substring(1), -1) >= end;
      }
      values.add(new Part(textStart, token.start(), openElements > 0));
      values.addAll(attributes);
      if (opens) {
        openElements++;
      } else if (token.group("close") != null && openElements > 0) {
        openElements--;
      }
      textStart = end;
      from = end;
    }
    values.add(new Part(textStart, text.length(), openElements > 0));
    return outside(values, jsonBlocks);
  }

  private static Map<String, Integer> lastCloseTags(String markup) {
    Map<String, Integer> lastClose = new HashMap<>();
    Matcher close = CLOSE_TAG.matcher(markup);
    while (close.find()) {
      lastClose.put(close.group(1), close.start());
    }
    return lastClose;
  }

  private static List<Part> outside(List<Part> values, List<Span> jsonBlocks) {
    List<Part> result = new ArrayList<>();
    int first = 0;
    for (Part value : values) {
      int start = value.start();
      while (first < jsonBlocks.size() && jsonBlocks.get(first).end() <= start) {
        first++;
      }
      for (int i = first; i < jsonBlocks.size() && jsonBlocks.get(i).start() < value.end(); i++) {
        Span block = jsonBlocks.get(i);
        if (start < block.start()) {
          result.add(new Part(start, block.start(), value.markup()));
        }
        start = block.end();
      }
      if (start < value.end()) {
        result.add(new Part(start, value.end(), value.markup()));
      }
    }
    return result;
  }
}
