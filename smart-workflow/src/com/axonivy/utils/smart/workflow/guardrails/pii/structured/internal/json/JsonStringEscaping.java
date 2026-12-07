package com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.json;

import com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.DecodedText;
import com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.Escaping;

import tools.jackson.databind.json.JsonMapper;

public final class JsonStringEscaping implements Escaping {

  private static final JsonMapper JSON = JsonMapper.builder().build();

  @Override
  public DecodedText decode(String raw) {
    StringBuilder decoded = new StringBuilder();
    int[] offsets = new int[raw.length() + 1];
    for (int i = 0; i < raw.length(); i++) {
      offsets[decoded.length()] = i;
      char c = raw.charAt(i);
      if (c == '\\') {
        char escape = raw.charAt(++i);
        switch (escape) {
          case 'b' -> c = '\b';
          case 'f' -> c = '\f';
          case 'n' -> c = '\n';
          case 'r' -> c = '\r';
          case 't' -> c = '\t';
          case 'u' -> {
            c = (char) Integer.parseInt(raw.substring(i + 1, i + 5), 16);
            i += 4;
          }
          default -> c = escape;
        }
      }
      decoded.append(c);
    }
    offsets[decoded.length()] = raw.length();
    return new DecodedText(decoded.toString(), offsets);
  }

  @Override
  public String encode(String value) {
    String quoted = JSON.writeValueAsString(value);
    return quoted.substring(1, quoted.length() - 1);
  }
}
