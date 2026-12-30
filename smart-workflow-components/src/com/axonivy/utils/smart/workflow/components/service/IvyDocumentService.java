package com.axonivy.utils.smart.workflow.components.service;

import java.util.stream.Collectors;

import org.apache.commons.io.FilenameUtils;

import ch.ivyteam.ivy.environment.Ivy;
import ch.ivyteam.ivy.scripting.objects.Binary;
import ch.ivyteam.ivy.workflow.ICase;
import ch.ivyteam.ivy.workflow.document.IDocumentService;
import ch.ivyteam.ivy.workflow.document.Path;

public final class IvyDocumentService {

  private static final String NUMBERED_FILE_NAME = "%s (%d).%s";

  private IvyDocumentService() {
  }

  public static void storeInCaseFolder(String folder, String fileName, byte[] content) {
    ICase currentCase = ICase.current();
    if (currentCase == null) {
      return;
    }
    var documents = currentCase.documents();
    documents.add(uniquePath(documents, folder, fileName)).write().withContentFrom(new Binary(content));
  }

  private static Path uniquePath(IDocumentService documents, String folder, String fileName) {
    var taskFolder = Path.of(folder, String.valueOf(Ivy.wfTask().getId()));
    var usedNames = documents.getAllDirectBelow(taskFolder).stream()
        .map(document -> document.getName().toLowerCase())
        .collect(Collectors.toSet());
    String uniqueName = fileName;
    for (int number = 1; usedNames.contains(uniqueName.toLowerCase()); number++) {
      uniqueName = addNumber(fileName, number);
    }
    return taskFolder.append(uniqueName);
  }

  private static String addNumber(String fileName, int number) {
    return NUMBERED_FILE_NAME.formatted(
        FilenameUtils.getBaseName(fileName), number, FilenameUtils.getExtension(fileName));
  }
}
