package com.axonivy.utils.smart.workflow.components.chatbot.upload;

import java.io.Serializable;
import java.util.List;
import java.util.Optional;

import com.axonivy.utils.smart.workflow.components.chatbot.message.FileResult;

public final class ChatbotReading implements Serializable {
  private static final long serialVersionUID = 1L;

  public enum State {
    WAITING,
    READING,
    READ,
    FAILED
  }

  public static final class Item implements Serializable {
    private static final long serialVersionUID = 1L;

    private final ChatbotFile file;
    private State state = State.WAITING;
    private FileResult result;
    private boolean retryAllowed;

    private Item(ChatbotFile file) {
      this.file = file;
    }

    public String getName() {
      return file.getName();
    }

    public State getState() {
      return state;
    }
  }

  private final List<Item> items;

  public ChatbotReading(List<ChatbotFile> files) {
    items = files.stream().map(Item::new).toList();
    startNext();
  }

  public List<Item> getItems() {
    return items;
  }

  public boolean isInProgress() {
    return current().isPresent();
  }

  public Optional<ChatbotFile> currentFile() {
    return current().map(item -> item.file);
  }

  public void markRead(String extractedData) {
    current().ifPresent(item -> finish(item, State.READ, FileResult.read(item.file, extractedData)));
  }

  public void markFailed(String reason, boolean retryAllowed) {
    current().ifPresent(item -> {
      item.retryAllowed = retryAllowed;
      finish(item, State.FAILED, FileResult.failed(item.file, reason));
    });
  }

  public List<FileResult> readFiles() {
    return results(State.READ);
  }

  public List<FileResult> failedFiles() {
    return results(State.FAILED);
  }

  public List<ChatbotFile> filesToRetry() {
    return items.stream().filter(item -> item.retryAllowed).map(item -> item.file).toList();
  }

  public List<String> names() {
    return items.stream().map(Item::getName).toList();
  }

  private Optional<Item> current() {
    return items.stream().filter(item -> item.state == State.READING).findFirst();
  }

  private void finish(Item item, State state, FileResult result) {
    item.state = state;
    item.result = result;
    startNext();
  }

  private void startNext() {
    items.stream()
        .filter(item -> item.state == State.WAITING)
        .findFirst()
        .ifPresent(next -> next.state = State.READING);
  }

  private List<FileResult> results(State state) {
    return items.stream().filter(item -> item.state == state).map(item -> item.result).toList();
  }
}
