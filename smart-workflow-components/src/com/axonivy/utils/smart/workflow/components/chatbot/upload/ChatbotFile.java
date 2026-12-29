package com.axonivy.utils.smart.workflow.components.chatbot.upload;

import java.io.IOException;
import java.io.Serializable;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.Locale;
import java.util.UUID;

import org.apache.commons.io.FileUtils;

import ch.ivyteam.ivy.scripting.objects.Binary;
import ch.ivyteam.ivy.scripting.objects.File;

public final class ChatbotFile implements Serializable {
  private static final long serialVersionUID = 1L;

  private final String id = UUID.randomUUID().toString();
  private final String name;
  private final ChatbotFileType type;
  private final long size;
  private File content;
  private boolean keptForDownload;

  public ChatbotFile(String name, ChatbotFileType type, byte[] content) {
    this.name = name;
    this.type = type;
    this.size = content.length;
    this.content = store(content);
  }

  public String getId() {
    return id;
  }

  public String getName() {
    return name;
  }

  public ChatbotFileType getType() {
    return type;
  }

  public String getTypeLabel() {
    return ChatbotFileType.extension(name).toUpperCase(Locale.ROOT);
  }

  public String getIcon() {
    return type.getIcon();
  }

  public long getSize() {
    return size;
  }

  public String getDisplaySize() {
    return FileUtils.byteCountToDisplaySize(size);
  }

  public byte[] getContent() {
    return read(content);
  }

  public static byte[] read(File content) {
    if (content == null) {
      return null;
    }
    try {
      return Files.readAllBytes(content.getJavaFile().toPath());
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  public File keepForDownload() {
    keptForDownload = true;
    return content;
  }

  public void release() {
    if (content != null && !keptForDownload) {
      content.delete();
    }
    content = null;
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
