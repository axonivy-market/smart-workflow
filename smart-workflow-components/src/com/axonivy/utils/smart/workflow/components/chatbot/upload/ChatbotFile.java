package com.axonivy.utils.smart.workflow.components.chatbot.upload;

import java.io.Serializable;
import java.util.Locale;
import java.util.UUID;

import org.apache.commons.io.FileUtils;

public final class ChatbotFile implements Serializable {
  private static final long serialVersionUID = 1L;

  private final String id = UUID.randomUUID().toString();
  private final String name;
  private final ChatbotFileType type;
  private final long size;
  private byte[] content;

  public ChatbotFile(String name, ChatbotFileType type, byte[] content) {
    this.name = name;
    this.type = type;
    this.size = content.length;
    this.content = content;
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
    return content;
  }

  public void release() {
    content = null;
  }
}
