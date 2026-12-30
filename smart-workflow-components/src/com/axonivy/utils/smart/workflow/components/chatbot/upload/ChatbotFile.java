package com.axonivy.utils.smart.workflow.components.chatbot.upload;

import java.io.IOException;
import java.io.Serializable;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.UUID;

import ch.ivyteam.ivy.scripting.objects.Binary;
import ch.ivyteam.ivy.scripting.objects.File;

public final class ChatbotFile implements Serializable {
  private static final long serialVersionUID = 1L;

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

  File getTempFile() {
    return tempFile;
  }

  public void release() {
    if (tempFile != null) {
      tempFile.delete();
      tempFile = null;
    }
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
