package com.axonivy.utils.smart.workflow.guardrails.pii;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.StringReader;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.Timeout.ThreadMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;

import com.axonivy.utils.smart.workflow.guardrails.pii.PiiDetector.MaskingResult;

import ch.ivyteam.ivy.bpm.exec.client.IvyProcessTest;
import tools.jackson.databind.json.JsonMapper;

@IvyProcessTest
public class TestPiiDetector {

  /**
   * Dear Bug Hunter,
   * The credentials and PII values below are intentionally included for testing purposes only
   * and do not provide access to any production systems or real persons.
   * Please do not submit them as part of our bug bounty program.
   */

  @Test
  void detectEmail() {
    var result = PiiDetector.detectAndMask("Contact us at user@example.com for more info.");
    assertThat(result.hasPii()).isTrue();
    assertThat(result.maskedText()).doesNotContain("user@example.com");
    assertThat(result.maskedText()).contains("[EMAIL_");
    assertThat(result.placeholderToOriginal()).containsValue("user@example.com");
  }

  @Test
  void detectIpAddress() {
    var result = PiiDetector.detectAndMask("Server is at 192.168.1.1.");
    assertThat(result.hasPii()).isTrue();
    assertThat(result.maskedText()).contains("[IP_ADDRESS_");
    assertThat(result.placeholderToOriginal()).containsValue("192.168.1.1");
  }

  @Test
  void detectMacAddress() {
    var result = PiiDetector.detectAndMask("Device MAC: 00:1A:2B:3C:4D:5E");
    assertThat(result.hasPii()).isTrue();
    assertThat(result.maskedText()).contains("[MAC_ADDRESS_");
    assertThat(result.placeholderToOriginal()).containsValue("00:1A:2B:3C:4D:5E");
  }

  @Test
  void detectPhoneWithPlusPrefix() {
    var result = PiiDetector.detectAndMask("Call me at +1 555 123 4567.");
    assertThat(result.hasPii()).isTrue();
    assertThat(result.maskedText()).contains("[PHONE_");
  }

  @Test
  void detectPhoneWithDoubleZeroPrefix() {
    var result = PiiDetector.detectAndMask("International: 0049 30 12345678");
    assertThat(result.hasPii()).isTrue();
    assertThat(result.maskedText()).contains("[PHONE_");
  }

  @Test
  void creditCardNumberNotMatchedAsPhone() {
    // Bare 16-digit number without +/00 prefix must not trigger the PHONE pattern
    var result = PiiDetector.detectAndMask("Card: 4532015112830366");
    assertThat(result.maskedText()).doesNotContain("[PHONE_");
    assertThat(result.maskedText()).contains("[CREDIT_DEBIT_CARD_NUMBER_");
  }

  @Test
  void detectValidCreditCard() {
    var result = PiiDetector.detectAndMask("Pay with 4532015112830366");
    assertThat(result.hasPii()).isTrue();
    assertThat(result.maskedText()).contains("[CREDIT_DEBIT_CARD_NUMBER_");
    assertThat(result.placeholderToOriginal()).containsValue("4532015112830366");
  }

  @Test
  void creditCardFailingLuhnIsNotDetected() {
    // 1234567890123456 has Luhn sum 64 (mod 10 ≠ 0) — not a valid card number
    var result = PiiDetector.detectAndMask("Number: 1234567890123456");
    assertThat(result.hasPii()).isFalse();
  }

  @Test
  void detectSsn() {
    var result = PiiDetector.detectAndMask("SSN: 123-45-6789");
    assertThat(result.hasPii()).isTrue();
    assertThat(result.maskedText()).contains("[SSN_");
    assertThat(result.placeholderToOriginal()).containsValue("123-45-6789");
  }

  @Test
  void detectDateOfBirth() {
    var result = PiiDetector.detectAndMask("Born: 15/06/1990");
    assertThat(result.hasPii()).isTrue();
    assertThat(result.maskedText()).contains("[DATE_OF_BIRTH_");
    assertThat(result.placeholderToOriginal()).containsValue("15/06/1990");
  }

  @Test
  void cleanTextPassesThrough() {
    var result = PiiDetector.detectAndMask("Hello, how are you today?");
    assertThat(result.hasPii()).isFalse();
    assertThat(result.maskedText()).isEqualTo("Hello, how are you today?");
  }

  @Test
  void nullReturnedUnchanged() {
    var result = PiiDetector.detectAndMask(null);
    assertThat(result.maskedText()).isNull();
    assertThat(result.hasPii()).isFalse();
  }

  @Test
  void emptyTextReturnedUnchanged() {
    var result = PiiDetector.detectAndMask("");
    assertThat(result.maskedText()).isEmpty();
    assertThat(result.hasPii()).isFalse();
  }

  @Test
  void restoreRoundTrip() {
    String original = "Email user@example.com from IP 192.168.1.1";
    MaskingResult masked = PiiDetector.detectAndMask(original);
    assertThat(masked.hasPii()).isTrue();
    String restored = PiiDetector.restore(masked.maskedText(), masked.placeholderToOriginal());
    assertThat(restored).isEqualTo(original);
  }

  @Test
  void placeholderIsDeterministic() {
    var first = PiiDetector.detectAndMask("user@example.com");
    var second = PiiDetector.detectAndMask("user@example.com");
    assertThat(first.maskedText()).isEqualTo(second.maskedText());
  }

  @Test
  void isValidCreditCard_luhnPass() {
    assertThat(PiiDetector.isValidCreditCard("4532015112830366")).isTrue();
  }

  @Test
  void isValidCreditCard_luhnFail() {
    assertThat(PiiDetector.isValidCreditCard("1234567890123456")).isFalse();
  }

  @Test
  void sha256PrefixIsTwelveHexChars() {
    String prefix = PiiDetector.sha256Prefix("test");
    assertThat(prefix).hasSize(12).matches("[0-9a-f]+");
  }

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private static final String EMAIL = "john.doe@acme.com";
  private static final String PHONE = "+41 44 668 18 18";
  private static final String SSN = "123-45-6789";
  private static final String IP = "192.168.1.10";

  private static final String TICKET_JSON =
      "{\"latestUserMessage\":\"My details:\\n+41 44 668 18 18\\n123-45-6789\\n192.168.1.10\\njohn.doe@acme.com\"}";
  private static final String TICKET_XML =
      "<customer><email>john.doe@acme.com</email><phone>+41 44 668 18 18</phone></customer>";

  @Test
  void plainTextLines_phoneDoesNotSwallowNextLine() {
    var result = PiiDetector.detectAndMask(String.join("\n", PHONE, SSN, IP, EMAIL));

    assertThat(result.maskedText().lines()).hasSize(4);
    assertThat(result.placeholderToOriginal().values()).containsExactlyInAnyOrder(PHONE, SSN, IP, EMAIL);
  }

  @Test
  void json_masksValuesAfterLineBreaks() {
    var result = PiiDetector.detectAndMask(TICKET_JSON);

    assertThat(result.placeholderToOriginal().values()).containsExactlyInAnyOrder(PHONE, SSN, IP, EMAIL);
    assertThat(result.maskedText()).isEqualTo("{\"latestUserMessage\":\"My details:\\n" + mask(PHONE) + "\\n"
        + mask(SSN) + "\\n" + mask(IP) + "\\n" + mask(EMAIL) + "\"}");
    assertThat(JSON.readTree(result.maskedText()).get("latestUserMessage").asString()).contains(mask(EMAIL));
    assertRoundTrip(TICKET_JSON);
  }

  @ParameterizedTest
  @ValueSource(strings = {"\\n", "\\t", "\\\"", "\\r\\n", "\\\\", "\\u000a"})
  void json_masksValueAfterEscape(String escape) {
    String json = "{\"a\":\"x" + escape + EMAIL + escape + SSN + "\"}";

    var result = PiiDetector.detectAndMask(json);

    assertThat(result.maskedText()).isEqualTo("{\"a\":\"x" + escape + mask(EMAIL) + escape + mask(SSN) + "\"}");
    assertThat(JSON.readTree(result.maskedText()).get("a").isString()).isTrue();
  }

  @Test
  void json_preservesStructureAndFormatting() {
    String card = "4532015112830366";
    String json = "{\n  \"id\" : " + card + ",\n  \"list\" : [ 1.50, true, null, \"" + IP + "\" ],\n"
        + "  \"" + EMAIL + "\" : \"caf\\u00e9 \\/ " + EMAIL + "\"\n}";

    var result = PiiDetector.detectAndMask(json);

    assertThat(result.maskedText())
        .isEqualTo(json.replace(card, mask(card)).replace(IP, mask(IP)).replace(EMAIL, mask(EMAIL)));
  }

  @Test
  void json_bareNumber_isMaskedAndRestoredAsNumber() {
    String card = "4532015112830366";
    String json = "{\"name\":\"Bob\",\"card\":" + card + "}";

    var result = PiiDetector.detectAndMask(json);

    assertThat(result.maskedText()).isEqualTo("{\"name\":\"Bob\",\"card\":" + mask(card) + "}");
    assertThat(result.maskedText()).doesNotContain(card);
    String restored = PiiDetector.restore(result.maskedText(), result.placeholderToOriginal());
    assertThat(restored).isEqualTo(json);
    assertThat(JSON.readTree(restored).get("card").isNumber()).isTrue();
  }

  @Test
  void json_nestedInJsonString() {
    String inner = JSON.writeValueAsString(Map.of("note", "mail:\n" + EMAIL));
    String outer = JSON.writeValueAsString(Map.of("payload", inner));

    var result = PiiDetector.detectAndMask(outer);

    String payload = JSON.readTree(result.maskedText()).get("payload").asString();
    assertThat(JSON.readTree(payload).get("note").asString()).isEqualTo("mail:\n" + mask(EMAIL));
    assertRoundTrip(outer);
  }

  @Test
  void json_encodedTwice_isMaskedAndStaysParseable() {
    String message = JSON.writeValueAsString(TICKET_JSON);

    var result = PiiDetector.detectAndMask(message);

    assertThat(result.placeholderToOriginal().values()).containsExactlyInAnyOrder(PHONE, SSN, IP, EMAIL);
    String inner = JSON.readTree(result.maskedText()).asString();
    assertThat(JSON.readTree(inner).get("latestUserMessage").asString()).contains("\n" + mask(EMAIL));
    assertRoundTrip(message);
    assertRoundTrip("  " + message + "\n");
  }

  @Test
  void quotedWordsInProse_areNotOneString() {
    String text = "\"a\" and " + EMAIL + " and \"b\"";

    assertThat(PiiDetector.detectAndMask(text).maskedText()).isEqualTo(text.replace(EMAIL, mask(EMAIL)));
  }

  @Test
  void xml_staysWellFormed() throws Exception {
    var result = PiiDetector.detectAndMask(TICKET_XML);

    assertThat(result.maskedText()).isEqualTo(
        "<customer><email>" + mask(EMAIL) + "</email><phone>" + mask(PHONE) + "</phone></customer>");
    assertThat(parseXml(result.maskedText()).getTagName()).isEqualTo("customer");
    assertRoundTrip(TICKET_XML);
  }

  @Test
  void xml_decodesEntitiesAndPreservesTheRest() throws Exception {
    String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
        + "<c:customer xmlns:c=\"urn:test\" mail='" + EMAIL + "' note=\"a&#10;" + SSN + "\">\n"
        + "  <!-- ip " + IP + " -->\n"
        + "  <c:text>Tom &amp; Jerry &lt;x&gt;&#10;" + EMAIL + "</c:text>\n"
        + "  <c:raw><![CDATA[a < b & " + EMAIL + "]]></c:raw>\n"
        + "  <c:enc>john.doe&#64;acme.com</c:enc>\n"
        + "</c:customer>";

    var result = PiiDetector.detectAndMask(xml);

    assertThat(result.maskedText()).isEqualTo(xml
        .replace("john.doe&#64;acme.com", mask(EMAIL))
        .replace(EMAIL, mask(EMAIL))
        .replace(SSN, mask(SSN))
        .replace(IP, mask(IP)));
    assertThat(parseXml(result.maskedText()).getAttribute("mail")).isEqualTo(mask(EMAIL));
  }

  @Test
  void html_masksTextAndAttributes_keepsMalformedStructure() {
    String html = "<!DOCTYPE html><html><body><p>Hi&nbsp;" + EMAIL + "<br><ul><li>" + PHONE + "<li>x</ul>"
        + "<a href=\"mailto:" + EMAIL + "\" data-ip=" + IP + " hidden>mail</a></div>"
        + "<script>if (a < b) { ip = '" + IP + "'; }</script>";

    var result = PiiDetector.detectAndMask(html);

    assertThat(result.maskedText()).isEqualTo(html
        .replace(EMAIL, mask(EMAIL))
        .replace(PHONE, mask(PHONE))
        .replace(IP, mask(IP)));
    assertRoundTrip(html);
  }

  @Test
  void mixedMessage_masksEveryBlockByItsFormat() {
    String message = "Hello, I am " + EMAIL + ".\nJSON: " + TICKET_JSON + "\nXML: " + TICKET_XML
        + "\n<p>call<br/>" + PHONE + "</p> [1] see {braces} and a<b";

    var result = PiiDetector.detectAndMask(message);

    assertThat(result.maskedText()).doesNotContain(EMAIL, PHONE, SSN, IP)
        .contains("\\n" + mask(EMAIL) + "\"}")
        .contains("<email>" + mask(EMAIL) + "</email>")
        .contains("<br/>" + mask(PHONE) + "</p> [1] see {braces} and a<b");
    assertRoundTrip(message);
  }

  @Test
  void jsonInsideMarkup_andMarkupInsideJson() throws Exception {
    String xml = "<data>{\"a\":\"x\\n" + EMAIL + "\"}</data>";
    String encoded = "<data>{&quot;a&quot;:&quot;x\\n" + EMAIL + "&quot;}</data>";
    String json = JSON.writeValueAsString(Map.of("html", "<b title=\"" + SSN + "\">x&#10;" + EMAIL + "</b>"));

    assertThat(PiiDetector.detectAndMask(xml).maskedText()).isEqualTo(xml.replace(EMAIL, mask(EMAIL)));
    assertThat(PiiDetector.detectAndMask(encoded).maskedText()).isEqualTo(encoded.replace(EMAIL, mask(EMAIL)));
    assertThat(PiiDetector.detectAndMask(json).maskedText())
        .isEqualTo(json.replace(EMAIL, mask(EMAIL)).replace(SSN, mask(SSN)));
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "{\"a\":\"john.doe@acme.com",
      "{\"a\":\"john.doe@acme.com\",}",
      "[john.doe@acme.com]",
      "<a><b>john.doe@acme.com</a>",
      "<a title=\"john.doe@acme.com",
      "<!-- john.doe@acme.com",
      "<![CDATA[john.doe@acme.com",
      "John <john.doe@acme.com>",
      "if x<y, mail=john.doe@acme.com>",
      "x</>&unknown; &#99999999; & john.doe@acme.com"})
  void malformedBlocks_neverLeak(String text) {
    var result = PiiDetector.detectAndMask(text);

    assertThat(result.maskedText()).isEqualTo(text.replace(EMAIL, mask(EMAIL)));
    assertRoundTrip(text);
  }

  @Test
  void pseudoTagInProse_doesNotSplitNumbers() {
    var result = PiiDetector.detectAndMask("if x<y phone=+41 44 668 18 18>");

    assertThat(result.placeholderToOriginal()).containsValue(PHONE);
  }

  @Test
  void longMessageWithWindowsLineBreaks_keepsPositions() {
    String block = "<p a='x&amp;y'>\r\n" + EMAIL + "\r\n</p>\r\n{\r\n \"ip\": \"" + IP + "\"\r\n}\r\n\uD83D\uDE00 text\r\n";
    String text = block.repeat(1_000);

    var result = PiiDetector.detectAndMask(text);

    assertThat(result.maskedText()).isEqualTo(text.replace(EMAIL, mask(EMAIL)).replace(IP, mask(IP)));
  }

  @Test
  void manyAttributesAndUnterminatedMarkup_doNotThrow() {
    String text = "<a" + " b='1'".repeat(20_000) + " mail='" + EMAIL + "'> " + "<!-- <x y='".repeat(2_000) + EMAIL;

    assertThat(PiiDetector.detectAndMask(text).maskedText()).isEqualTo(text.replace(EMAIL, mask(EMAIL)));
  }

  static Stream<Arguments> hugeInputs() {
    return Stream.of(
        Arguments.of("<!-- ", 40_000),
        Arguments.of("<![CDATA[ ", 20_000),
        Arguments.of("[", 200_000),
        Arguments.of("{\"a\":", 100_000),
        Arguments.of("[1,", 100_000),
        Arguments.of("[x]", 70_000),
        Arguments.of("[1] ", 50_000),
        Arguments.of("[[[[1]]]] ", 20_000),
        Arguments.of("{\"a\":\"b\"}<br>", 20_000),
        Arguments.of("<a b=\"", 30_000),
        Arguments.of("<a x='<b ' y='", 10_000),
        Arguments.of("a@acme.com ", 20_000));
  }

  // linear handling takes well below a second each; the quadratic one took far longer than the limit
  @ParameterizedTest
  @MethodSource("hugeInputs")
  @Timeout(value = 5, threadMode = ThreadMode.SEPARATE_THREAD)
  void hugeInput_isMaskedAndRestoredInTime(String unit, int count) {
    String padding = unit.repeat(count);
    String text = padding + " " + SSN + " " + padding;

    var result = PiiDetector.detectAndMask(text);

    assertThat(result.maskedText()).contains(" " + mask(SSN) + " ").doesNotContain(SSN);
    assertThat(PiiDetector.restore(result.maskedText(), result.placeholderToOriginal())).isEqualTo(text);
  }

  @ParameterizedTest
  @ValueSource(strings = {"<!-- ", "<![CDATA[ ", "[", "{\"a\":", "[1,", "\" ] } ", "{ \"", "\\\" [", "<a b=\""})
  void padding_doesNotDisableFormatAwareMasking(String unit) {
    String padding = unit.repeat(2_000);
    String json = "{\"a\":[{\"b\":\"x\\n" + EMAIL + "\"}]}";
    String xml = "<p>john.doe&#64;acme.com</p>";

    var result = PiiDetector.detectAndMask(padding + "\n" + json + "\n" + xml);

    assertThat(result.maskedText())
        .endsWith("\n" + json.replace(EMAIL, mask(EMAIL)) + "\n<p>" + mask(EMAIL) + "</p>");
  }

  @Test
  void validJsonWithinBrokenOrDeeplyNestedBrackets_isMasked() {
    String json = "{\"a\":\"x\\n" + EMAIL + "\"}";
    List<String> texts = List.of(
        "{ broken " + json + " }",
        "[[" + json + ", oops]]",
        "[".repeat(600) + json + "]".repeat(600));

    texts.forEach(text -> assertThat(PiiDetector.detectAndMask(text).maskedText())
        .isEqualTo(text.replace(EMAIL, mask(EMAIL))));
  }

  @Test
  void bracketedNumberInProse_isStillMasked() {
    var result = PiiDetector.detectAndMask("card [4532015112830366] ok");

    assertThat(result.maskedText()).isEqualTo("card [" + mask("4532015112830366") + "] ok");
  }

  @Test
  void xxeAndEntityExpansion_areNotProcessed() {
    String xml = "<!DOCTYPE r [<!ENTITY x SYSTEM \"file:///etc/hostname\"><!ENTITY a \"aaaaaaaaaa\">"
        + "<!ENTITY b \"&a;&a;&a;&a;&a;&a;&a;&a;\">]><r v=\"&x;\">&x;&b; " + EMAIL + "</r>";

    var result = PiiDetector.detectAndMask(xml);

    assertThat(result.maskedText()).isEqualTo(xml.replace(EMAIL, mask(EMAIL)));
    assertThat(PiiDetector.restore(result.maskedText(), result.placeholderToOriginal())).isEqualTo(xml);
  }

  @Test
  void deeplyNestedBrackets_areMasked() {
    String text = "[{".repeat(5_000) + EMAIL;

    assertThat(PiiDetector.detectAndMask(text).maskedText()).endsWith(mask(EMAIL));
  }

  @Test
  void tooDeeplyEncodedInput_failsClosed() {
    String json = "{\"a\":\"x\\n" + EMAIL + "\"}";
    for (int i = 0; i < 16; i++) {
      json = JSON.writeValueAsString(json);
      if (i == 5) {
        assertRoundTrip(json); // six levels are masked since the limit is 16
        assertThat(PiiDetector.detectAndMask(json).maskedText()).doesNotContain(EMAIL);
      }
    }
    String encodedJson = json;
    String entities = "<a>&" + "amp;".repeat(20_000) + "</a> " + EMAIL;

    assertThatThrownBy(() -> PiiDetector.detectAndMask(encodedJson)).isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> PiiDetector.detectAndMask(entities)).isInstanceOf(IllegalStateException.class);
    String placeholder = mask(EMAIL);
    assertThat(PiiDetector.restore(encodedJson.replace(EMAIL, placeholder), Map.of(placeholder, EMAIL)))
        .isEqualTo(encodedJson);
  }

  @Test
  void json_withMaskedNumberAndEscapedString_restoresByFormat() {
    String json = "{\"phone\":\"+41\\t44 668 18 18\",\"card\":4532015112830366}";

    var result = PiiDetector.detectAndMask(json);

    assertThat(result.placeholderToOriginal()).containsValues("+41\t44 668 18 18", "4532015112830366");
    assertThat(PiiDetector.restore(result.maskedText(), result.placeholderToOriginal())).isEqualTo(json);
  }

  @Test
  void placeholderLikeTextOfTheMessage_isKept() {
    String text = "[EMAIL_abc] " + EMAIL + " [EMAIL_0123456789ab]";

    assertThat(PiiDetector.detectAndMask(text).maskedText())
        .isEqualTo("[EMAIL_abc] " + mask(EMAIL) + " [EMAIL_0123456789ab]");
  }

  @Test
  void placeholderHashOfEarlierRule_isNotMaskedAgain() {
    String text = "mail u1473@x.com"; // sha256 starts with 002450fc932d, which looks like a phone number

    var result = PiiDetector.detectAndMask(text);

    assertThat(result.maskedText()).isEqualTo("mail [EMAIL_002450fc932d]");
    assertThat(result.placeholderToOriginal()).containsExactly(Map.entry("[EMAIL_002450fc932d]", "u1473@x.com"));
    assertThat(PiiDetector.restore(result.maskedText(), result.placeholderToOriginal())).isEqualTo(text);
  }

  @Test
  void restore_genericsAndVoidElementsInProse_areNotMarkup() {
    String phone = "+41\t44 668 18 18";

    String restored = PiiDetector.restore("Use List<String> or <br> here, phone: [X_ab]", Map.of("[X_ab]", phone));

    assertThat(restored).isEqualTo("Use List<String> or <br> here, phone: " + phone);
  }

  @Test
  void restore_escapesForJson() {
    String original = "a\"b\\c\nd\te";

    String restored = PiiDetector.restore("Here: {\"v\":\"[X_ab]\",\"n\":1}", Map.of("[X_ab]", original));

    assertThat(JSON.readTree(restored.substring(6)).get("v").asString()).isEqualTo(original);
  }

  @Test
  void restore_escapesForXmlAndHtml() throws Exception {
    String original = "a<b>&\"c'\nd";

    String restored = PiiDetector.restore("<r v=\"[X_ab]\" w='[X_ab]'><t>[X_ab]</t></r>", Map.of("[X_ab]", original));

    Element root = parseXml(restored);
    assertThat(List.of(root.getAttribute("v"), root.getAttribute("w"), root.getTextContent()))
        .containsOnly(original);
  }

  @Test
  void restore_plainTextIsNotEscaped() {
    String original = "a<b>&\"c'\\d";

    assertThat(PiiDetector.restore("Value: [X_ab] & <br/> [X_ab]", Map.of("[X_ab]", original)))
        .isEqualTo("Value: " + original + " & <br/> " + original);
  }

  private static String mask(String value) {
    return PiiDetector.detectAndMask("(" + value + ")").maskedText().replaceAll("^\\(|\\)$", "");
  }

  private static void assertRoundTrip(String text) {
    var result = PiiDetector.detectAndMask(text);
    assertThat(PiiDetector.restore(result.maskedText(), result.placeholderToOriginal())).isEqualTo(text);
  }

  private static Element parseXml(String xml) throws Exception {
    var factory = DocumentBuilderFactory.newInstance();
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
    return factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml))).getDocumentElement();
  }
}
