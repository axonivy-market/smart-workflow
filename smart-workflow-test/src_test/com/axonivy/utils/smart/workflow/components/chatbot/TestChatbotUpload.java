package com.axonivy.utils.smart.workflow.components.chatbot;

import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.JPEG;
import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.PDF;
import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.PNG;
import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.TEXT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.primefaces.event.FilesUploadEvent;
import org.primefaces.model.file.UploadedFile;
import org.primefaces.model.file.UploadedFiles;

import com.axonivy.utils.smart.workflow.components.chatbot.bean.ChatbotBean;
import com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotAttachments;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFile;

import ch.ivyteam.ivy.environment.IvyTest;
import jakarta.faces.component.UIOutput;

@IvyTest
class TestChatbotUpload {

  private static final String UNSUPPORTED_TYPE = "PDF, PNG, JPG, JPEG";
  private static final String CONTENT_MISMATCH = "match its file type";

  private ChatbotBean bean;

  @BeforeEach
  void setup() {
    bean = new ChatbotBean();
  }

  @Test
  void upload_supportedFormats_areAttached() {
    upload(
        file("invoice.pdf", PDF),
        file("scan.png", PNG),
        file("photo.jpg", JPEG),
        file("PHOTO.JPEG", JPEG));

    assertThat(bean.getUploadNotices()).isEmpty();
    assertThat(bean.getAttachments())
        .extracting(ChatbotFile::getName, ChatbotFile::getTypeLabel)
        .containsExactly(
            tuple("invoice.pdf", "PDF"),
            tuple("scan.png", "PNG"),
            tuple("photo.jpg", "JPG"),
            tuple("PHOTO.JPEG", "JPEG"));
  }

  static Stream<Arguments> filesOfWrongType() {
    return Stream.of(
        Arguments.of("notes.txt", TEXT, UNSUPPORTED_TYPE),
        Arguments.of("invoice.pdf.exe", PDF, UNSUPPORTED_TYPE),
        Arguments.of("pdf", PDF, UNSUPPORTED_TYPE),
        Arguments.of("scan.pdf", PNG, CONTENT_MISMATCH),
        Arguments.of("photo.jpg", PNG, CONTENT_MISMATCH),
        Arguments.of("renamed.pdf", TEXT, CONTENT_MISMATCH),
        Arguments.of("empty.png", new byte[0], CONTENT_MISMATCH));
  }

  @ParameterizedTest
  @MethodSource("filesOfWrongType")
  void upload_wrongType_isRefusedWithNotice(String fileName, byte[] content, String reason) {
    upload(file(fileName, content));

    assertThat(bean.getAttachments()).isEmpty();
    assertThat(bean.getUploadNotices()).singleElement().asString()
        .contains(fileName)
        .contains(reason);
  }

  @Test
  void upload_tooLarge_isRefusedWithNotice() {
    upload(
        file("large.pdf", SampleDocuments.pdfOfSize(ChatbotAttachments.MAX_FILE_SIZE + 1)),
        file("fits.pdf", SampleDocuments.pdfOfSize(ChatbotAttachments.MAX_FILE_SIZE)));

    assertThat(bean.getAttachments()).extracting(ChatbotFile::getName).containsExactly("fits.pdf");
    assertThat(bean.getUploadNotices()).singleElement().asString()
        .contains("large.pdf")
        .contains("5 MB");
  }

  @Test
  void upload_moreThanFitsInTotal_isRefusedWithNotice() {
    long filesThatFit = ChatbotAttachments.MAX_TOTAL_SIZE / ChatbotAttachments.MAX_FILE_SIZE;
    for (int i = 0; i < filesThatFit; i++) {
      upload(file("scan-" + i + ".pdf", SampleDocuments.pdfOfSize(ChatbotAttachments.MAX_FILE_SIZE)));
    }
    assertThat(bean.getUploadNotices()).isEmpty();

    upload(file("one-more.pdf", PDF));

    assertThat(bean.getAttachments()).hasSize((int) filesThatFit);
    assertThat(bean.getUploadNotices()).singleElement().asString()
        .contains("one-more.pdf")
        .contains("25 MB in total");

    bean.removeFile(bean.getAttachments().getFirst().getId());
    upload(file("one-more.pdf", PDF));

    assertThat(bean.getUploadNotices()).as("a removed file makes room").isEmpty();
    assertThat(bean.getAttachments()).hasSize((int) filesThatFit);
  }

  @Test
  void upload_moreFilesThanTheLimit_isRefusedWithNotice() {
    for (int i = 0; i <= ChatbotAttachments.MAX_FILES; i++) {
      upload(file("invoice-" + i + ".pdf", PDF));
    }

    assertThat(bean.getAttachments()).hasSize(ChatbotAttachments.MAX_FILES);
    assertThat(bean.getUploadNotices()).singleElement().asString()
        .contains("invoice-" + ChatbotAttachments.MAX_FILES + ".pdf");
  }

  @Test
  void uploadFiles_attachesChosenFiles_neverReadsOneItsNameOrSizeRulesOut() {
    var files = new UploadedFiles(List.of(
        new ChosenFile("invoice.pdf", PDF.length, PDF),
        new ChosenFile("large.pdf", ChatbotAttachments.MAX_FILE_SIZE + 1, null),
        new ChosenFile("notes.txt", ChatbotAttachments.MAX_FILE_SIZE, null)));
    upload(file("earlier.txt", TEXT));
    assertThat(bean.getUploadNotices()).hasSize(1);

    bean.uploadFiles(new FilesUploadEvent(new UIOutput(), files));

    assertThat(bean.getAttachments()).extracting(ChatbotFile::getName).containsExactly("invoice.pdf");
    assertThat(bean.getUploadNotices())
        .as("only the notices of this upload")
        .hasSize(2)
        .satisfiesExactly(
            tooLarge -> assertThat(tooLarge).contains("large.pdf").contains("5 MB"),
            unsupported -> assertThat(unsupported).contains("notes.txt"));
  }

  @Test
  void upload_fileNameWithPath_keepsOnlyTheName() {
    upload(file("C:\\fakepath\\invoice.pdf", PDF), file("/home/user/scan.png", PNG));

    assertThat(bean.getAttachments())
        .extracting(ChatbotFile::getName)
        .containsExactly("invoice.pdf", "scan.png");
  }

  @Test
  void removeFile_detachesOnlyThatFile() throws IOException {
    upload(file("invoice.pdf", PDF), file("scan.png", PNG), file("notes.txt", TEXT));

    String removedId = attachment("invoice.pdf").getId();
    bean.removeFile(removedId);

    assertThat(bean.getAttachments()).extracting(ChatbotFile::getName).containsExactly("scan.png");
    assertThat(bean.getUploadNotices()).isEmpty();
    assertThat(new ch.ivyteam.ivy.scripting.objects.File("chatbot/" + removedId, true).getJavaFile()).doesNotExist();
  }

  private void upload(UploadedFile... files) {
    bean.uploadFiles(new FilesUploadEvent(new UIOutput(), new UploadedFiles(List.of(files))));
  }

  private static ChosenFile file(String name, byte[] content) {
    return new ChosenFile(name, content.length, content);
  }

  private ChatbotFile attachment(String fileName) {
    return bean.getAttachments().stream()
        .filter(file -> file.getName().equals(fileName))
        .findFirst()
        .orElseThrow();
  }

  /** a file as the upload hands it over; one without content fails when it is read */
  private record ChosenFile(String name, long size, byte[] content) implements UploadedFile {

    @Override
    public String getFileName() {
      return name;
    }

    @Override
    public long getSize() {
      return size;
    }

    @Override
    public byte[] getContent() {
      if (content == null) {
        throw new IllegalStateException(name + " must not be read");
      }
      return content;
    }

    @Override
    public InputStream getInputStream() {
      return new ByteArrayInputStream(getContent());
    }

    @Override
    public String getContentType() {
      return "application/octet-stream";
    }

    @Override
    public String getWebkitRelativePath() {
      return null;
    }

    @Override
    public File write(String directoryPath) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void delete() {
      // nothing is stored
    }
  }
}
