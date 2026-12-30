package com.axonivy.utils.smart.workflow.components.chatbot.upload;

import java.io.Serializable;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import com.axonivy.utils.smart.workflow.components.chatbot.message.ReadFile;
import com.axonivy.utils.smart.workflow.components.constants.ChatbotConstant;
import com.axonivy.utils.smart.workflow.components.service.IvyDocumentService;

import ch.ivyteam.ivy.workflow.ICase;

/** A "read all": its files, read one after the other. */
public final class ChatbotReading implements Serializable {
  private static final long serialVersionUID = 1L;

  public enum State {
    WAITING("ReadingWaiting"),
    READING("ReadingInProgress"),
    READ("ReadingDone"),
    FAILED("ReadingFailed");

    private final String cmsKey;

    State(String cmsKey) {
      this.cmsKey = cmsKey;
    }
  }

  public static final class Item implements Serializable {
    private static final long serialVersionUID = 1L;

    private final ChatbotFile file;
    private State state = State.WAITING;
    private boolean kept;
    private ReadFile done;
    private int reads;
    private String instructionsAfter;

    private Item(ChatbotFile file) {
      this.file = file;
    }

    public String getName() {
      return file.getName();
    }

    public String getState() {
      return state.name().toLowerCase(Locale.ROOT);
    }

    public String getStatusCmsKey() {
      return state.cmsKey;
    }
  }

  private final List<Item> items;
  private Item lastRead;
  private boolean finished;

  public ChatbotReading(List<ChatbotFile> files) {
    items = files.stream().map(Item::new).toList();
    items.stream().findFirst().ifPresent(first -> first.state = State.READING);
  }

  public List<Item> getItems() {
    return Collections.unmodifiableList(items);
  }

  public boolean isInProgress() {
    return current().isPresent();
  }

  public boolean isFinished() {
    return finished;
  }

  public void noteInstructions(String instructions) {
    if (lastRead != null && lastRead.instructionsAfter == null) {
      lastRead.instructionsAfter = normalize(instructions);
    }
  }

  public boolean rereadChanged(String instructions) {
    noteInstructions(instructions);
    String current = normalize(instructions);
    boolean reread = false;
    for (Item item : items) {
      if (item.state == State.READ && item.reads == 1 && !current.equals(item.instructionsAfter)) {
        item.state = State.WAITING;
        reread = true;
      }
    }
    startNext();
    return reread;
  }

  public void finish() {
    finished = true;
    storeReadFilesInCase();
    items.stream().filter(item -> !item.kept).forEach(item -> item.file.release());
  }

  private void storeReadFilesInCase() {
    ICase currentCase = ICase.current();
    if (currentCase == null) {
      return;
    }
    items.stream().filter(item -> item.state == State.READ).map(item -> item.file).forEach(file ->
        IvyDocumentService.storeInCaseFolder(
            currentCase, ChatbotConstant.UPLOAD_FOLDER, file.getName(), file.getContent()));
  }

  public boolean isCurrentReadAgain() {
    return current().map(item -> item.reads > 0).orElse(false);
  }

  public Optional<ChatbotFile> currentFile() {
    return current().map(item -> item.file);
  }

  public void markRead(String extractedData) {
    finishCurrent(State.READ, "", extractedData, false);
  }

  /** a kept file goes back to the attachments when all are done */
  public void markFailed(String reason, boolean keep) {
    finishCurrent(State.FAILED, reason, "", keep);
  }

  public List<ReadFile> readFiles() {
    return files(State.READ);
  }

  public List<ReadFile> failedFiles() {
    return files(State.FAILED);
  }

  public List<ChatbotFile> keptFiles() {
    return items.stream().filter(item -> item.kept).map(item -> item.file).toList();
  }

  public List<String> names() {
    return items.stream().map(Item::getName).toList();
  }

  private Optional<Item> current() {
    return items.stream().filter(item -> item.state == State.READING).findFirst();
  }

  private void finishCurrent(State state, String reason, String extractedData, boolean keep) {
    current().ifPresent(item -> {
      item.state = state;
      item.kept = keep;
      item.reads++;
      item.instructionsAfter = null;
      item.done = state == State.READ
          ? ReadFile.read(item.file, extractedData)
          : ReadFile.failed(item.file, reason);
      lastRead = item;
      startNext();
    });
  }

  private void startNext() {
    if (current().isEmpty()) {
      items.stream()
          .filter(next -> next.state == State.WAITING)
          .findFirst()
          .ifPresent(next -> next.state = State.READING);
    }
  }

  private static String normalize(String instructions) {
    return instructions == null ? "" : instructions;
  }

  private List<ReadFile> files(State state) {
    return items.stream().filter(item -> item.state == state).map(item -> item.done).toList();
  }
}
