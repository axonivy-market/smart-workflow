package com.axonivy.utils.smart.workflow.components.chatbot.mock;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;

public interface SampleDocuments {

  byte[] PDF = "%PDF-1.4 sample invoice".getBytes(StandardCharsets.US_ASCII);
  byte[] PNG = HexFormat.of().parseHex("89504E470D0A1A0A0000000D49484452");
  // without a JFIF or Exif segment
  byte[] JPEG = HexFormat.of().parseHex("FFD8FFDB004300080606070605080707");
  byte[] TEXT = "just a text".getBytes(StandardCharsets.US_ASCII);

  static byte[] pdfOfSize(long size) {
    return Arrays.copyOf(PDF, Math.toIntExact(size));
  }
}
