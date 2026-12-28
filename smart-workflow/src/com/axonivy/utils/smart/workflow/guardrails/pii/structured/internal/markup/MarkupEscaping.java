package com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.markup;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.DecodedText;
import com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.Escaping;

public final class MarkupEscaping implements Escaping {

  private static final Pattern ENTITY = Pattern.compile("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[a-z]{2,6});");

  private static final Map<String, String> NAMED_ENTITIES = Map.of(
      "amp", "&", "lt", "<", "gt", ">", "quot", "\"", "apos", "'", "nbsp", " ", "commat", "@");

  @Override
  public DecodedText decode(String raw) {
    StringBuilder decoded = new StringBuilder();
    int[] offsets = new int[raw.length() + 1];
    Matcher entity = ENTITY.matcher(raw);
    for (int i = 0; i < raw.length();) {
      String character = raw.charAt(i) == '&' && entity.region(i, raw.length()).lookingAt()
          ? character(entity.group(1))
          : null;
      if (character == null) {
        offsets[decoded.length()] = i;
        decoded.append(raw.charAt(i++));
        continue;
      }
      for (char c : character.toCharArray()) {
        offsets[decoded.length()] = i;
        decoded.append(c);
      }
      i = entity.end();
    }
    offsets[decoded.length()] = raw.length();
    return new DecodedText(decoded.toString(), offsets);
  }

  @Override
  public String encode(String value) {
    return value.replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")
        .replace("\t", "&#9;")
        .replace("\n", "&#10;")
        .replace("\r", "&#13;");
  }

  private static String character(String entity) {
    if (entity.charAt(0) != '#') {
      return NAMED_ENTITIES.get(entity);
    }
    boolean hex = entity.charAt(1) == 'x' || entity.charAt(1) == 'X';
    int codePoint = Integer.parseInt(entity.substring(hex ? 2 : 1), hex ? 16 : 10);
    return Character.isValidCodePoint(codePoint) ? Character.toString(codePoint) : null;
  }
}
