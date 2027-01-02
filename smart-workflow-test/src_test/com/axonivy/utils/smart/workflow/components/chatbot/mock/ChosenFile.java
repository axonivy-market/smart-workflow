package com.axonivy.utils.smart.workflow.components.chatbot.mock;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;

import org.primefaces.model.file.UploadedFile;

/** a file as the upload hands it over; one without content fails when it is read */
public record ChosenFile(String name, long size, byte[] content) implements UploadedFile {

  @Override
  public String getFileName() {
    return name;
  }

  @Override
  public long getSize() {
    return size;
  }

  @Override
  public byte[] getContent() {
    if (content == null) {
      throw new IllegalStateException(name + " must not be read");
    }
    return content;
  }

  @Override
  public InputStream getInputStream() {
    return new ByteArrayInputStream(getContent());
  }

  @Override
  public String getContentType() {
    return "application/octet-stream";
  }

  @Override
  public String getWebkitRelativePath() {
    return null;
  }

  @Override
  public File write(String directoryPath) {
    throw new UnsupportedOperationException();
  }

  @Override
  public void delete() {
    // nothing is stored
  }
}
