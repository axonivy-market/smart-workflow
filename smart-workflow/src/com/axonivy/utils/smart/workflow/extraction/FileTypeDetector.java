package com.axonivy.utils.smart.workflow.extraction;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;

public final class FileTypeDetector {

  // "%PDF-", the PDF signature: https://mimesniff.spec.whatwg.org/#identifying-a-resource-with-an-unknown-mime-type
  private static final byte[] PDF_PREFIX = "%PDF-".getBytes(StandardCharsets.US_ASCII);
  // FF D8 FF, the JPEG start of image marker and the first byte of the next marker:
  // https://mimesniff.spec.whatwg.org/#matching-an-image-type-pattern
  private static final byte[] JPEG_PREFIX = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};

  public interface FILE_TYPES {
    String PNG = "png";
    String JPG = "jpg";
    String JPEG = "jpeg";
    String PDF = "pdf";
    String TXT = "txt";
    String MD = "md";
  }

  private FileTypeDetector() {
  }

  public static Optional<String> detectExtension(byte[] data) {
    try {
      String mime = URLConnection.guessContentTypeFromStream(new ByteArrayInputStream(data));
      return switch (mime != null ? mime : "") {
        case "image/png" -> Optional.of(FILE_TYPES.PNG);
        case "image/jpeg" -> Optional.of(FILE_TYPES.JPEG);
        default -> resolveJpegExtension(data).or(() -> resolvePdfExtension(data));
      };
    } catch (IOException e) {
      return Optional.empty();
    }
  }

  private static Optional<String> resolveJpegExtension(byte[] data) {
    return startsWith(data, JPEG_PREFIX) ? Optional.of(FILE_TYPES.JPEG) : Optional.empty();
  }

  private static Optional<String> resolvePdfExtension(byte[] data) {
    return startsWith(data, PDF_PREFIX) ? Optional.of(FILE_TYPES.PDF) : Optional.empty();
  }

  private static boolean startsWith(byte[] data, byte[] prefix) {
    return data.length >= prefix.length
        && Arrays.equals(data, 0, prefix.length, prefix, 0, prefix.length);
  }
}
