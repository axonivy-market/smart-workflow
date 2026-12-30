package com.axonivy.utils.smart.workflow.components.chatbot.upload;

import java.io.Serializable;
import java.util.List;
import java.util.Optional;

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

    private BatchFile(ChatbotFile file) {
      this.file = file;
    }

    public String getName() {
      return file.getName();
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

  public void markRead() {
    current().ifPresent(batchFile -> finish(batchFile, FileStatus.READ));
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
