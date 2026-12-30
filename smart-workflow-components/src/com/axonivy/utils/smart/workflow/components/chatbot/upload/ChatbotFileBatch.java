package com.axonivy.utils.smart.workflow.components.chatbot.upload;

import java.io.Serializable;
import java.net.URLConnection;
import java.util.List;
import java.util.Optional;

import org.apache.commons.io.FilenameUtils;

import ch.ivyteam.ivy.scripting.objects.File;

public final class ChatbotFileBatch implements Serializable {
  private static final long serialVersionUID = 1L;

  public enum FileStatus {
    WAITING,
    READING,
    READ,
    FAILED
  }

  public static final class BatchFile implements Serializable {
    private static final long serialVersionUID = 1L;

    private final ChatbotFile file;
    private FileStatus status = FileStatus.WAITING;
    private String reason = "";
    private boolean retryAllowed;
    private String extractedData = "";
    private File content;

    private BatchFile(ChatbotFile file) {
      this.file = file;
    }

    public String getId() {
      return file.getId();
    }

    public String getName() {
      return file.getName();
    }

    public String getMimeType() {
      return URLConnection.guessContentTypeFromName("." + FilenameUtils.getExtension(getName()));
    }

    public long getSize() {
      return file.getSize();
    }

    public FileStatus getStatus() {
      return status;
    }

    public boolean isFailed() {
      return status == FileStatus.FAILED;
    }

    public String getReason() {
      return reason;
    }

    public String getExtractedData() {
      return extractedData;
    }

    public boolean hasExtractedData() {
      return !extractedData.isBlank();
    }

    public byte[] getContent() {
      return ChatbotFile.read(content);
    }

    public boolean isDownloadable() {
      return content != null;
    }
  }

  private final List<BatchFile> files;

  public ChatbotFileBatch(List<ChatbotFile> files) {
    this.files = files.stream().map(BatchFile::new).toList();
    startNext();
  }

  public List<BatchFile> getFiles() {
    return files;
  }

  public boolean isInProgress() {
    return current().isPresent();
  }

  public Optional<ChatbotFile> currentFile() {
    return current().map(batchFile -> batchFile.file);
  }

  public void markRead(String extractedData) {
    current().ifPresent(batchFile -> {
      batchFile.extractedData = extractedData;
      finish(batchFile, FileStatus.READ);
    });
  }

  public void markFailed(String reason, boolean retryAllowed) {
    current().ifPresent(batchFile -> {
      batchFile.reason = reason;
      batchFile.retryAllowed = retryAllowed;
      finish(batchFile, FileStatus.FAILED);
    });
  }

  public List<BatchFile> getReadFiles() {
    return filesWithStatus(FileStatus.READ);
  }

  public List<BatchFile> getFailedFiles() {
    return filesWithStatus(FileStatus.FAILED);
  }

  public List<ChatbotFile> filesToRetry() {
    return files.stream().filter(batchFile -> batchFile.retryAllowed).map(batchFile -> batchFile.file).toList();
  }

  public List<String> names() {
    return files.stream().map(BatchFile::getName).toList();
  }

  private Optional<BatchFile> current() {
    return files.stream().filter(batchFile -> batchFile.status == FileStatus.READING).findFirst();
  }

  private void finish(BatchFile batchFile, FileStatus status) {
    batchFile.status = status;
    batchFile.content = batchFile.file.keepForDownload();
    startNext();
  }

  private void startNext() {
    files.stream()
        .filter(batchFile -> batchFile.status == FileStatus.WAITING)
        .findFirst()
        .ifPresent(next -> next.status = FileStatus.READING);
  }

  private List<BatchFile> filesWithStatus(FileStatus status) {
    return files.stream().filter(batchFile -> batchFile.status == status).toList();
  }
}
