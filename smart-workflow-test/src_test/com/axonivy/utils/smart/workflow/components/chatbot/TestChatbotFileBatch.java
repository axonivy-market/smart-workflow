package com.axonivy.utils.smart.workflow.components.chatbot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.axonivy.utils.smart.workflow.components.chatbot.message.FileResult;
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

    batch.markRead();

    assertThat(statuses(batch)).containsExactly(FileStatus.READ, FileStatus.READING);
    assertThat(batch.currentFile()).map(ChatbotFile::getName).contains("b.pdf");
  }

  @Test
  void allDone_reportsResultOfEachFile() {
    var files = files("a.pdf", "b.pdf", "c.pdf");
    var batch = new ChatbotFileBatch(files);

    batch.markRead();
    batch.markFailed("AI down", true);
    batch.markFailed("setup", false);

    assertThat(batch.isInProgress()).isFalse();
    assertThat(batch.currentFile()).isEmpty();
    assertThat(statuses(batch)).containsExactly(FileStatus.READ, FileStatus.FAILED, FileStatus.FAILED);
    assertThat(batch.readFiles())
        .extracting(FileResult::getName, FileResult::getSize, FileResult::isFailed, FileResult::toLine)
        .containsExactly(tuple("a.pdf", 1L, false, "• a.pdf"));
    assertThat(batch.failedFiles())
        .extracting(FileResult::getName, FileResult::isFailed, FileResult::getReason, FileResult::toLine)
        .containsExactly(
            tuple("b.pdf", true, "AI down", "• b.pdf: AI down"),
            tuple("c.pdf", true, "setup", "• c.pdf: setup"));
    assertThat(batch.filesToRetry()).containsExactly(files.get(1));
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
