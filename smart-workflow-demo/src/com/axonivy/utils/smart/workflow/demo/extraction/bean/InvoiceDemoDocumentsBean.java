package com.axonivy.utils.smart.workflow.demo.extraction.bean;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.primefaces.model.DefaultStreamedContent;
import org.primefaces.model.StreamedContent;

import com.axonivy.utils.smart.workflow.demo.utils.FileProcessingUtils;

import jakarta.enterprise.context.RequestScoped;
import jakarta.inject.Named;

@Named
@RequestScoped
public class InvoiceDemoDocumentsBean {

  private static final String ZIP_FILE_NAME = "Invoice-Demo-Documents.zip";
  private static final String ZIP_CONTENT_TYPE = "application/zip";
  private static final String CMS_FOLDER = "/Features/FileExtractionDemo/";

  private record DemoDocument(String cmsName, String fileName) {}

  private static final List<DemoDocument> DOCUMENTS = List.of(
      new DemoDocument("InvoicePdf", "invoice.pdf"),
      new DemoDocument("CloudSubscriptionPdf", "item-cloud-subscription.pdf"),
      new DemoDocument("FeatureDevelopmentImage", "item-feature-development.png"),
      new DemoDocument("SystemIntegrationPdf", "item-system-integration.pdf"),
      new DemoDocument("TechnicalDocumentationImage", "item-technical-documentation.jpg"),
      new DemoDocument("HostingSetupPdf", "item-hosting-setup.pdf"));

  public StreamedContent downloadAll() throws IOException {
    byte[] zip = zipDocuments();
    return DefaultStreamedContent.builder()
        .name(ZIP_FILE_NAME)
        .contentType(ZIP_CONTENT_TYPE)
        .stream(() -> new ByteArrayInputStream(zip))
        .build();
  }

  private static byte[] zipDocuments() throws IOException {
    var bytes = new ByteArrayOutputStream();
    try (var zip = new ZipOutputStream(bytes)) {
      for (DemoDocument document : DOCUMENTS) {
        try (InputStream content = FileProcessingUtils.loadInputStreamFromCms(CMS_FOLDER + document.cmsName())) {
          zip.putNextEntry(new ZipEntry(document.fileName()));
          content.transferTo(zip);
          zip.closeEntry();
        }
      }
    }
    return bytes.toByteArray();
  }
}
