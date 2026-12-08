package com.axonivy.utils.smart.workflow.guardrails.pii;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.StructuredText;
import com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.StructuredText.Edit;
import com.axonivy.utils.smart.workflow.guardrails.pii.structured.internal.json.JsonScanner;

public class PiiDetector {

  static final Pattern PLACEHOLDER = JsonScanner.PLACEHOLDER;

  public record MaskingResult(String maskedText, Map<String, String> placeholderToOriginal) {
    public boolean hasPii() {
      return !placeholderToOriginal.isEmpty();
    }
  }

  public static MaskingResult detectAndMask(String text) {
    if (text == null || text.isEmpty()) {
      return new MaskingResult(text, Map.of());
    }

    Map<String, String> placeholderToOriginal = new LinkedHashMap<>();
    String masked = StructuredText.apply(text, plain -> maskingEdits(plain, placeholderToOriginal));

    return new MaskingResult(masked, Map.copyOf(placeholderToOriginal));
  }

  public static String restore(String text, Map<String, String> placeholderToOriginal) {
    if (text == null || placeholderToOriginal == null || placeholderToOriginal.isEmpty()) {
      return text;
    }
    try {
      return StructuredText.apply(text, plain -> restoringEdits(plain, placeholderToOriginal));
    } catch (IllegalStateException ex) {
      return PLACEHOLDER.matcher(text).replaceAll(
          match -> Matcher.quoteReplacement(placeholderToOriginal.getOrDefault(match.group(), match.group())));
    }
  }

  /** Runs all masking rules on a plain text and returns what they replaced. */
  private static List<Edit> maskingEdits(String text, Map<String, String> placeholderToOriginal) {
    Map<String, String> found = new LinkedHashMap<>();
    String masked = text;
    for (MaskingRule rule : PiiMaskingRuleRegistry.getRules()) {
      masked = rule.mask(masked, found);
    }
    placeholderToOriginal.putAll(found);

    // locate each placeholder of the masked text in the original one
    List<Edit> edits = new ArrayList<>();
    Matcher placeholder = PLACEHOLDER.matcher(masked);
    int original = 0;
    int copied = 0;
    while (placeholder.find()) {
      original += placeholder.start() - copied;
      copied = placeholder.end();
      String value = found.get(placeholder.group());
      if (value != null && text.startsWith(value, original)) {
        edits.add(new Edit(original, original + value.length(), placeholder.group()));
        original += value.length();
      } else {
        original += placeholder.group().length(); // placeholder-like text of the message itself
      }
    }
    return edits;
  }

  private static List<Edit> restoringEdits(String text, Map<String, String> placeholderToOriginal) {
    return PLACEHOLDER.matcher(text).results()
        .filter(match -> placeholderToOriginal.containsKey(match.group()))
        .map(match -> new Edit(match.start(), match.end(), placeholderToOriginal.get(match.group())))
        .toList();
  }

  static boolean isValidCreditCard(String raw) {
    String digits = raw.replaceAll("[\\s\\-]", "");
    if (digits.length() < 13 || digits.length() > 19) {
      return false;
    }
    int sum = 0;
    boolean alternate = false;
    for (int i = digits.length() - 1; i >= 0; i--) {
      char c = digits.charAt(i);
      if (c < '0' || c > '9') {
        return false;
      }
      int n = c - '0';
      if (alternate) {
        n *= 2;
        if (n > 9) {
          n -= 9;
        }
      }
      sum += n;
      alternate = !alternate;
    }
    return sum % 10 == 0;
  }

  static String sha256Prefix(String value) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
      StringBuilder hex = new StringBuilder();
      for (byte b : hash) {
        hex.append(String.format("%02x", b));
      }
      return hex.substring(0, 12);
    } catch (NoSuchAlgorithmException e) {
      return Integer.toHexString(value.hashCode());
    }
  }
}
