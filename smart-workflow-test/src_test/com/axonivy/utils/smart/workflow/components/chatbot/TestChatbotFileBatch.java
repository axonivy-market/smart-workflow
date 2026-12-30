package com.axonivy.utils.smart.workflow.components.chatbot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.axonivy.utils.smart.workflow.components.chatbot.message.SmartWorkflowMessage;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFile;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFileBatch;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFileBatch.BatchFile;
import com.axonivy.utils.smart.workflow.components.chatbot.upload.ChatbotFileBatch.FileStatus;

import ch.ivyteam.ivy.environment.IvyTest;

@IvyTest
class TestChatbotFileBatch {

  @Test
  void new_readsFirstFileWhileOthersWait() {
    var batch = new ChatbotFileBatch(files("a.pdf", "b.pdf", "c.pdf"));

    assertThat(batch.isInProgress()).isTrue();
    assertThat(batch.currentFile()).map(ChatbotFile::getName).contains("a.pdf");
    assertThat(statuses(batch)).containsExactly(FileStatus.READING, FileStatus.WAITING, FileStatus.WAITING);
  }

  @Test
  void markRead_movesOnToNextFile() {
    var batch = new ChatbotFileBatch(files("a.pdf", "b.pdf"));

    batch.markRead("{}");

    assertThat(statuses(batch)).containsExactly(FileStatus.READ, FileStatus.READING);
    assertThat(batch.currentFile()).map(ChatbotFile::getName).contains("b.pdf");
  }

  @Test
  void allDone_reportsResultOfEachFile() {
    var batch = new ChatbotFileBatch(files("a.pdf", "b.pdf", "c.pdf"));

    batch.markRead("{\"number\":\"INV-1\"}");
    batch.markFailed("AI down");
    batch.markRead("{}");

    assertThat(batch.isInProgress()).isFalse();
    assertThat(batch.currentFile()).isEmpty();
    assertThat(statuses(batch)).containsExactly(FileStatus.READ, FileStatus.FAILED, FileStatus.READ);
    assertThat(batch.getReadFiles())
        .extracting(BatchFile::getName, BatchFile::getSize, BatchFile::isFailed, BatchFile::getExtractedData)
        .containsExactly(tuple("a.pdf", 1L, false, "{\"number\":\"INV-1\"}"), tuple("c.pdf", 1L, false, "{}"));
    assertThat(batch.getFailedFiles())
        .extracting(BatchFile::getName, BatchFile::isFailed, BatchFile::getReason)
        .containsExactly(tuple("b.pdf", true, "AI down"));
  }

  @Test
  void userFiles_namesTheFilesForTheAi() {
    var batch = new ChatbotFileBatch(files("a.pdf", "b.pdf"));

    var message = SmartWorkflowMessage.userFiles(batch);

    assertThat(message.isUser()).isTrue();
    assertThat(message.getBatch()).isSameAs(batch);
    assertThat(message.getContent()).isEqualTo("[uploaded documents: a.pdf, b.pdf]");
  }

  private static List<FileStatus> statuses(ChatbotFileBatch batch) {
    return batch.getFiles().stream().map(BatchFile::getStatus).toList();
  }

  private static List<ChatbotFile> files(String... names) {
    return List.of(names).stream()
        .map(name -> new ChatbotFile(name, new byte[] {1}))
        .toList();
  }
}
