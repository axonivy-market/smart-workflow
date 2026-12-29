package com.axonivy.utils.smart.workflow.components.chatbot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.axonivy.utils.smart.workflow.components.chatbot.message.ReadFile;
import com.axonivy.utils.smart.workflow.components.chatbot.message.SmartWorkflowMessage;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFile;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFileType;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotReading;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotReading.Item;

import ch.ivyteam.ivy.environment.IvyTest;

@IvyTest
class TestChatbotReading {

  @Test
  void new_readsFirstFileWhileOthersWait() {
    var reading = new ChatbotReading(files("a.pdf", "b.pdf", "c.pdf"));

    assertThat(reading.isInProgress()).isTrue();
    assertThat(reading.currentFile()).map(ChatbotFile::getName).contains("a.pdf");
    assertThat(states(reading)).containsExactly("reading", "waiting", "waiting");
    assertThat(reading.getItems()).extracting(Item::getIcon)
        .containsExactly("ti ti-loader-2", "ti ti-file-type-pdf", "ti ti-file-type-pdf");
  }

  @Test
  void markRead_movesOnToNextFile() {
    var files = files("a.pdf", "b.pdf");
    var reading = new ChatbotReading(files);

    reading.markRead("{\"number\":\"INV-1\"}");

    assertThat(states(reading)).containsExactly("read", "reading");
    assertThat(reading.currentFile()).map(ChatbotFile::getName).contains("b.pdf");
    assertThat(files.getFirst().getContent()).as("kept until the end, in case it is read again").isNotNull();
  }

  @Test
  void readFile_keepsContentForDownload() {
    var files = files("a.pdf", "b.pdf");
    var reading = new ChatbotReading(files);

    reading.markRead("{\"number\":\"INV-1\"}");
    reading.markFailed("AI down", false);
    reading.finish();

    var read = reading.readFiles().getFirst();
    assertThat(read.isRead()).isTrue();
    assertThat(read.getId()).isEqualTo(files.getFirst().getId());
    assertThat(read.getContent()).as("downloadable after the upload is released").containsExactly(1);
    assertThat(read.getMimeType()).isEqualTo("application/pdf");
    assertThat(read.getExtractedData()).isEqualTo("{\"number\":\"INV-1\"}");
    assertThat(read.hasReason()).isFalse();
    assertThat(read.toLine()).isEqualTo("• a.pdf");

    var failed = reading.failedFiles().getFirst();
    assertThat(failed.isRead()).isFalse();
    assertThat(failed.isDownloadable()).isTrue();
    assertThat(failed.getReason()).isEqualTo("AI down");
    assertThat(failed.hasExtractedData()).isFalse();
    assertThat(failed.toLine()).isEqualTo("• b.pdf: AI down");
  }

  @Test
  void allDone_isNoLongerInProgress() {
    var files = files("a.pdf", "b.pdf", "c.pdf");
    var reading = new ChatbotReading(files);

    reading.markRead("{}");
    reading.markFailed("AI down", true);
    reading.markFailed("setup", false);
    reading.finish();

    assertThat(reading.isInProgress()).isFalse();
    assertThat(reading.isFinished()).isTrue();
    assertThat(reading.currentFile()).isEmpty();
    assertThat(states(reading)).containsExactly("read", "failed", "failed");
    assertThat(reading.getItems().get(1).getIcon()).isEqualTo("ti ti-alert-circle");
    assertThat(reading.readFiles()).extracting(ReadFile::getName).containsExactly("a.pdf");
    assertThat(reading.failedFiles())
        .extracting(ReadFile::getName, ReadFile::getReason)
        .containsExactly(tuple("b.pdf", "AI down"), tuple("c.pdf", "setup"));
    assertThat(reading.keptFiles()).containsExactly(files.get(1));
    assertThat(files.get(1).getContent()).as("a kept file can be read again").isNotNull();
    assertThat(files.get(2).getContent()).isNull();
  }

  @Test
  void rereadChanged_readsAgainWhatLaterFilesChangedTheInstructionsFor() {
    var reading = new ChatbotReading(files("item.pdf", "invoice.pdf"));

    reading.noteInstructions("items: ");
    reading.markRead("{\"item\":\"?\"}");
    reading.noteInstructions("items: ");
    assertThat(reading.isCurrentReadAgain()).isFalse();
    reading.markRead("{\"invoice\":\"INV-1\"}");

    assertThat(reading.rereadChanged("items: Hosting; ")).isTrue();
    assertThat(states(reading)).containsExactly("reading", "read");
    assertThat(reading.isCurrentReadAgain()).isTrue();
    assertThat(reading.currentFile()).map(ChatbotFile::getName).contains("item.pdf");

    reading.markRead("{\"item\":\"Hosting\"}");
    assertThat(reading.rereadChanged("items: Hosting; ")).as("once is enough").isFalse();
    assertThat(reading.readFiles()).extracting(ReadFile::getExtractedData)
        .containsExactly("{\"item\":\"Hosting\"}", "{\"invoice\":\"INV-1\"}");
  }

  @Test
  void rereadChanged_inTheRightOrder_readsNothingAgain() {
    var reading = new ChatbotReading(files("invoice.pdf", "item.pdf"));

    reading.noteInstructions("items: ");
    reading.markRead("{}");
    reading.noteInstructions("items: Hosting; ");
    reading.markRead("{}");

    assertThat(reading.rereadChanged("items: Hosting; ")).isFalse();
    assertThat(reading.isInProgress()).isFalse();
  }

  @Test
  void rereadChanged_skipsFailedFiles() {
    var reading = new ChatbotReading(files("a.pdf", "b.pdf"));

    reading.noteInstructions("");
    reading.markFailed("AI down", true);
    reading.noteInstructions("");
    reading.markRead("{}");

    assertThat(reading.rereadChanged("changed")).isFalse();
  }

  @Test
  void finish_releasesAllButKeptFiles() {
    var files = files("a.pdf", "b.pdf");
    var reading = new ChatbotReading(files);
    reading.markFailed("AI down", true);
    reading.markRead("{}");

    reading.finish();

    assertThat(files.get(0).getContent()).isNotNull();
    assertThat(files.get(1).getContent()).isNull();
    assertThat(reading.readFiles().getFirst().getContent()).as("still downloadable").containsExactly(1);
  }

  @Test
  void userFiles_namesTheFilesForTheAi() {
    var reading = new ChatbotReading(files("a.pdf", "b.pdf"));

    var message = SmartWorkflowMessage.userFiles(reading);

    assertThat(message.isUser()).isTrue();
    assertThat(message.getReading()).isSameAs(reading);
    assertThat(message.getContent()).isEqualTo("[uploaded documents: a.pdf, b.pdf]");
  }

  private static List<String> states(ChatbotReading reading) {
    return reading.getItems().stream().map(Item::getState).toList();
  }

  private static List<ChatbotFile> files(String... names) {
    return List.of(names).stream()
        .map(name -> new ChatbotFile(name, ChatbotFileType.PDF, new byte[] {1}))
        .toList();
  }
}
