package com.axonivy.utils.smart.workflow.components.chatbot.mock;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFileType;

/**
 * Smallest contents that pass as the document formats a chatbot accepts, and an invoice as the AI returns it.
 */
public interface SampleDocuments {

  byte[] PDF = "%PDF-1.4 sample invoice".getBytes(StandardCharsets.US_ASCII);
  byte[] PNG = HexFormat.of().parseHex("89504E470D0A1A0A0000000D49484452");
  /** starts with a quantization table instead of a JFIF or Exif segment */
  byte[] JPEG = HexFormat.of().parseHex("FFD8FFDB004300080606070605080707");
  byte[] TEXT = "just a text".getBytes(StandardCharsets.US_ASCII);

  /**
   * @return a document in the format; a format that is added to the chatbot needs a sample here
   */
  static byte[] of(ChatbotFileType type) {
    return switch (type) {
      case PDF -> PDF;
      case PNG -> PNG;
      case JPEG -> JPEG;
    };
  }

  /**
   * @return a document in the format, padded to the size
   */
  static byte[] ofSize(ChatbotFileType type, long size) {
    byte[] document = new byte[Math.toIntExact(size)];
    System.arraycopy(of(type), 0, document, 0, of(type).length);
    return document;
  }

  static String invoiceJson(String invoiceNumber) {
    return """
        {"invoiceNumber":"%s","customerName":"Acme Corp","invoiceDate":"2024-09-01","dueDate":"2024-09-30",\
        "items":[{"description":"Widget","quantity":5,"unitPrice":20.00,"total":100.00,"currency":"USD"}],\
        "totalAmount":100.00}""".formatted(invoiceNumber);
  }
}
