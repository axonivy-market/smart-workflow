package com.axonivy.utils.smart.workflow.tools.java.mock;

import ch.ivyteam.test.resource.ResourceResponder;
import jakarta.ws.rs.core.Response;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;

public class ToolDemoChat {

  private final ResourceResponder responder = new ResourceResponder(ToolDemoChat.class);

  public Response respond(JsonNode request) {
    var input = (ArrayNode) request.get("input");
    if (input.size() <= 2) {
      return responder.send("response1.json");
    }
    return responder.send("response2.json");
  }
}
