package com.axonivy.utils.smart.workflow.components.chatbot.upload;

import java.io.IOException;
import java.io.Serializable;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.UUID;

import org.apache.commons.io.FileUtils;
import org.apache.commons.io.FilenameUtils;

import ch.ivyteam.ivy.scripting.objects.Binary;
import ch.ivyteam.ivy.scripting.objects.File;

public final class ChatbotFile implements Serializable {
  private static final long serialVersionUID = 1L;

  private final String id = UUID.randomUUID().toString();
  private final String name;
  private final long size;
  private final File content;

  public ChatbotFile(String name, byte[] content) {
    this.name = name;
    this.size = content.length;
    this.content = store(content);
  }

  public String getId() {
    return id;
  }

  public String getName() {
    return name;
  }

  public String getTypeLabel() {
    return FilenameUtils.getExtension(name).toUpperCase();
  }

  public long getSize() {
    return size;
  }

  public String getDisplaySize() {
    return FileUtils.byteCountToDisplaySize(size);
  }

  public byte[] getContent() {
    try {
      return Files.readAllBytes(content.getJavaFile().toPath());
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  public void release() {
    content.delete();
  }

  private File store(byte[] bytes) {
    try {
      var file = new File("chatbot/" + id, true);
      file.writeBinary(new Binary(bytes));
      return file;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
