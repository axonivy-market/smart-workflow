package com.axonivy.utils.smart.workflow.components.chatbot.upload;

import java.io.IOException;
import java.io.Serializable;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.UUID;
import java.util.stream.Collectors;

import org.apache.commons.io.FilenameUtils;

import ch.ivyteam.ivy.environment.Ivy;
import ch.ivyteam.ivy.scripting.objects.Binary;
import ch.ivyteam.ivy.scripting.objects.File;
import ch.ivyteam.ivy.workflow.ICase;
import ch.ivyteam.ivy.workflow.document.IDocumentService;
import ch.ivyteam.ivy.workflow.document.Path;

public final class ChatbotFile implements Serializable {
  private static final long serialVersionUID = 1L;

  private static final String CASE_FOLDER = "Chat Upload";

  private final String id = UUID.randomUUID().toString();
  private final String name;
  private final long size;
  private File tempFile;

  public ChatbotFile(String name, byte[] content) {
    this.name = name;
    this.size = content.length;
    this.tempFile = writeTempFile(content);
  }

  public String getId() {
    return id;
  }

  public String getName() {
    return name;
  }

  public long getSize() {
    return size;
  }

  public byte[] getContent() {
    if (tempFile == null) {
      return null;
    }
    try {
      return Files.readAllBytes(tempFile.getJavaFile().toPath());
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  public void storeInCase() {
    ICase currentCase = ICase.current();
    if (currentCase == null) {
      return;
    }
    var documents = currentCase.documents();
    documents.add(uniquePath(documents)).write().withContentFrom(tempFile);
  }

  public void release() {
    if (tempFile != null) {
      tempFile.delete();
      tempFile = null;
    }
  }

  private Path uniquePath(IDocumentService documents) {
    var taskFolder = Path.of(CASE_FOLDER, String.valueOf(Ivy.wfTask().getId()));
    var usedNames = documents.getAllDirectBelow(taskFolder).stream()
        .map(document -> document.getName().toLowerCase())
        .collect(Collectors.toSet());
    String uniqueName = name;
    for (int number = 1; usedNames.contains(uniqueName.toLowerCase()); number++) {
      uniqueName = "%s (%d).%s".formatted(FilenameUtils.getBaseName(name), number, FilenameUtils.getExtension(name));
    }
    return taskFolder.append(uniqueName);
  }

  private File writeTempFile(byte[] bytes) {
    try {
      var file = new File("chatbot/" + id, true);
      file.writeBinary(new Binary(bytes));
      return file;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
