package com.axonivy.utils.smart.workflow.components.chatbot;

import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.JPEG;
import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.PDF;
import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.PNG;
import static com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments.TEXT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.primefaces.event.FilesUploadEvent;
import org.primefaces.model.file.UploadedFile;
import org.primefaces.model.file.UploadedFiles;

import com.axonivy.utils.smart.workflow.components.chatbot.bean.ChatbotBean;
import com.axonivy.utils.smart.workflow.components.chatbot.mock.SampleDocuments;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotAttachments;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFile;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFileType;

import ch.ivyteam.ivy.environment.IvyTest;
import jakarta.faces.component.UIOutput;

@IvyTest
class TestChatbotUpload {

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

  @Test
  void upload_unsupportedFormat_isRefusedWithNotice() {
    upload(
        file("notes.txt", TEXT),
        file("invoice.docx", PDF));

    assertThat(bean.getAttachments()).isEmpty();
    assertThat(bean.getUploadNotices()).hasSize(2)
        .allSatisfy(notice -> assertThat(notice).contains("PDF, PNG, JPG, JPEG"));
    assertThat(bean.getUploadNotices().getFirst()).contains("notes.txt");
  }

  @Test
  void upload_contentNotMatchingName_isRefusedWithNotice() {
    upload(
        file("scan.pdf", PNG),
        file("renamed.pdf", TEXT),
        file("empty.png", new byte[0]));

    assertThat(bean.getAttachments()).isEmpty();
    assertThat(bean.getUploadNotices()).hasSize(3)
        .allSatisfy(notice -> assertThat(notice).contains("match its file type"));
    assertThat(bean.getUploadNotices().getFirst()).contains("scan.pdf");
  }

  @Test
  void upload_tooLarge_isRefusedWithNotice() {
    upload(
        file("large.pdf", SampleDocuments.ofSize(ChatbotFileType.PDF, ChatbotAttachments.MAX_FILE_SIZE + 1)),
        file("fits.pdf", SampleDocuments.ofSize(ChatbotFileType.PDF, ChatbotAttachments.MAX_FILE_SIZE)));

    assertThat(bean.getAttachments()).extracting(ChatbotFile::getName).containsExactly("fits.pdf");
    assertThat(bean.getUploadNotices()).singleElement().asString()
        .contains("large.pdf")
        .contains("5 MB");
  }

  @Test
  void upload_moreThanFitsInTotal_isRefusedWithNotice() {
    long filesThatFit = ChatbotAttachments.MAX_TOTAL_SIZE / ChatbotAttachments.MAX_FILE_SIZE;
    for (int i = 0; i < filesThatFit; i++) {
      upload(file("scan-" + i + ".pdf", SampleDocuments.ofSize(ChatbotFileType.PDF, ChatbotAttachments.MAX_FILE_SIZE)));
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
  void removeFile_detachesOnlyThatFile() {
    upload(file("invoice.pdf", PDF), file("scan.png", PNG), file("notes.txt", TEXT));

    bean.removeFile(attachment("invoice.pdf").getId());

    assertThat(bean.getAttachments()).extracting(ChatbotFile::getName).containsExactly("scan.png");
    assertThat(bean.getUploadNotices()).isEmpty();
  }

  @Test
  void newConversation_dropsFilesAndNotices() {
    upload(file("first.pdf", PDF), file("second.png", PNG), file("notes.txt", TEXT));

    bean.newConversation();

    assertThat(bean.getAttachments()).isEmpty();
    assertThat(bean.getUploadNotices()).isEmpty();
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
