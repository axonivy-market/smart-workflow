package com.axonivy.utils.smart.workflow.components.chatbot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.axonivy.utils.smart.workflow.components.chatbot.message.FileResult;
import com.axonivy.utils.smart.workflow.components.chatbot.message.SmartWorkflowMessage;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFile;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotReading;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotReading.Item;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotReading.State;

import ch.ivyteam.ivy.environment.IvyTest;

@IvyTest
class TestChatbotReading {

  @Test
  void new_readsFirstFileWhileOthersWait() {
    var reading = new ChatbotReading(files("a.pdf", "b.pdf", "c.pdf"));

    assertThat(reading.isInProgress()).isTrue();
    assertThat(reading.currentFile()).map(ChatbotFile::getName).contains("a.pdf");
    assertThat(states(reading)).containsExactly(State.READING, State.WAITING, State.WAITING);
  }

  @Test
  void markRead_movesOnToNextFile() {
    var reading = new ChatbotReading(files("a.pdf", "b.pdf"));

    reading.markRead("{}");

    assertThat(states(reading)).containsExactly(State.READ, State.READING);
    assertThat(reading.currentFile()).map(ChatbotFile::getName).contains("b.pdf");
  }

  @Test
  void allDone_reportsResultOfEachFile() {
    var files = files("a.pdf", "b.pdf", "c.pdf");
    var reading = new ChatbotReading(files);

    reading.markRead("{\"number\":\"INV-1\"}");
    reading.markFailed("AI down", true);
    reading.markFailed("setup", false);

    assertThat(reading.isInProgress()).isFalse();
    assertThat(reading.currentFile()).isEmpty();
    assertThat(states(reading)).containsExactly(State.READ, State.FAILED, State.FAILED);
    assertThat(reading.readFiles())
        .extracting(FileResult::getName, FileResult::getSize, FileResult::isFailed, FileResult::toLine)
        .containsExactly(tuple("a.pdf", 1L, false, "• a.pdf"));
    assertThat(reading.failedFiles())
        .extracting(FileResult::getName, FileResult::isFailed, FileResult::getReason, FileResult::toLine)
        .containsExactly(
            tuple("b.pdf", true, "AI down", "• b.pdf: AI down"),
            tuple("c.pdf", true, "setup", "• c.pdf: setup"));
    assertThat(reading.filesToRetry()).containsExactly(files.get(1));

    files.forEach(ChatbotFile::release);
    assertThat(List.of(reading.readFiles().getFirst(), reading.failedFiles().getFirst()))
        .extracting(FileResult::getId, FileResult::getContent, FileResult::isDownloadable, FileResult::getExtractedData)
        .as("downloadable after the upload is released")
        .containsExactly(
            tuple(files.get(0).getId(), new byte[] {1}, true, "{\"number\":\"INV-1\"}"),
            tuple(files.get(1).getId(), new byte[] {1}, true, ""));
  }

  @Test
  void userFiles_namesTheFilesForTheAi() {
    var reading = new ChatbotReading(files("a.pdf", "b.pdf"));

    var message = SmartWorkflowMessage.userFiles(reading);

    assertThat(message.isUser()).isTrue();
    assertThat(message.getReading()).isSameAs(reading);
    assertThat(message.getContent()).isEqualTo("[uploaded documents: a.pdf, b.pdf]");
  }

  private static List<State> states(ChatbotReading reading) {
    return reading.getItems().stream().map(Item::getState).toList();
  }

  private static List<ChatbotFile> files(String... names) {
    return List.of(names).stream()
        .map(name -> new ChatbotFile(name, new byte[] {1}))
        .toList();
  }
}
