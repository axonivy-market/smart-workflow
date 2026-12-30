package com.axonivy.utils.smart.workflow.components.chatbot.upload;

import java.io.Serializable;
import java.util.List;
import java.util.Optional;

import com.axonivy.utils.smart.workflow.components.chatbot.message.FileResult;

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
    private FileResult result;
    private boolean retryAllowed;

    private BatchFile(ChatbotFile file) {
      this.file = file;
    }

    public String getName() {
      return file.getName();
    }

    public FileStatus getStatus() {
      return status;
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
    current().ifPresent(batchFile -> finish(batchFile, FileStatus.READ, FileResult.read(batchFile.file)));
  }

  public void markFailed(String reason, boolean retryAllowed) {
    current().ifPresent(batchFile -> {
      batchFile.retryAllowed = retryAllowed;
      finish(batchFile, FileStatus.FAILED, FileResult.failed(batchFile.file, reason));
    });
  }

  public List<FileResult> readFiles() {
    return results(FileStatus.READ);
  }

  public List<FileResult> failedFiles() {
    return results(FileStatus.FAILED);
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

  private void finish(BatchFile batchFile, FileStatus status, FileResult result) {
    batchFile.status = status;
    batchFile.result = result;
    startNext();
  }

  private void startNext() {
    files.stream()
        .filter(batchFile -> batchFile.status == FileStatus.WAITING)
        .findFirst()
        .ifPresent(next -> next.status = FileStatus.READING);
  }

  private List<FileResult> results(FileStatus status) {
    return files.stream().filter(batchFile -> batchFile.status == status).map(batchFile -> batchFile.result).toList();
  }
}
