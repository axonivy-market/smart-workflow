package com.axonivy.utils.smart.workflow.webtest.utils;

import com.axonivy.ivy.webtest.engine.EngineUrl;

public final class EngineUrlGenerator {

  private static final String WORKFLOW_UI = "dev-workflow-ui";

  private EngineUrlGenerator() {}

  public static String createWorkflowUiUrl(String page) {
    return EngineUrl.create().app(WORKFLOW_UI).path("faces/" + page).toUrl();
  }
}
